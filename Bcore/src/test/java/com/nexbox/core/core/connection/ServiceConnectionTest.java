package com.nexbox.core.core.connection;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class ServiceConnectionTest {
    @Test public void concurrentRequestsShareOneAcquisitionAndDeathRegistration() {
        Fixture fixture = new Fixture();
        CompletableFuture<Token> first = fixture.connection.request();
        CompletableFuture<Token> second = fixture.connection.request();
        assertSame(first, second);
        assertEquals(1, fixture.executor.tasks.size());
        fixture.executor.runAll();
        assertSame(fixture.endpoint.next, first.join());
        assertSame(first.join(), fixture.connection.await(0));
        assertSame(first.join(), fixture.connection.await(0));
        assertEquals(1, fixture.endpoint.connects);
        assertEquals(1, fixture.endpoint.deaths.size());
    }

    @Test public void failedConnectionDoesNotBecomeReadyOrRetryBeforeMonotonicBackoff() {
        Fixture fixture = new Fixture();
        fixture.endpoint.next = null;
        CompletableFuture<Token> first = fixture.connection.request();
        fixture.executor.runAll();
        assertNull(first.join());
        assertNull(fixture.connection.peek());
        assertNull(fixture.connection.request().join());
        assertEquals(1, fixture.endpoint.connects);
        fixture.now.set(TimeUnit.MILLISECONDS.toNanos(1_999));
        assertNull(fixture.connection.request().join());
        fixture.now.set(TimeUnit.MILLISECONDS.toNanos(2_000));
        fixture.endpoint.next = new Token();
        CompletableFuture<Token> retry = fixture.connection.request();
        fixture.executor.runAll();
        assertSame(fixture.endpoint.next, retry.join());
        assertEquals(2, fixture.endpoint.connects);
    }

    @Test public void staleDeathCallbackCannotClearReplacementOrUnlinkIt() {
        Fixture fixture = new Fixture();
        Token old = fixture.connect();
        Runnable oldDeath = fixture.endpoint.deaths.get(0);
        fixture.connection.invalidate(old);
        assertEquals(1, fixture.endpoint.unlinks.get());
        fixture.endpoint.next = new Token();
        Token replacement = fixture.connect();
        oldDeath.run();
        assertSame(replacement, fixture.connection.peek());
        assertEquals(1, fixture.endpoint.unlinks.get());
        assertEquals(1, fixture.invalidations.get());
    }

    @Test public void deathDuringRegistrationIsNeverPublishedAndRegistrationIsReleased() {
        Fixture fixture = new Fixture();
        fixture.endpoint.dieWhileRegistering = true;
        CompletableFuture<Token> request = fixture.connection.request();
        fixture.executor.runAll();
        assertNull(request.join());
        assertNull(fixture.connection.peek());
        assertEquals(1, fixture.endpoint.unlinks.get());
    }

    @Test public void deadEndpointWithoutNotificationIsInvalidatedByLocalAliveCheck() {
        Fixture fixture = new Fixture();
        Token old = fixture.connect();
        old.alive = false;
        assertNull(fixture.connection.peek());
        assertEquals(1, fixture.endpoint.unlinks.get());
        assertEquals(1, fixture.invalidations.get());
    }

    @Test public void explicitClearReleasesWatcherAndAllowsImmediateReconnect() {
        Fixture fixture = new Fixture();
        fixture.connect();
        fixture.connection.clear();
        assertEquals(1, fixture.endpoint.unlinks.get());
        assertNull(fixture.connection.peek());
        fixture.endpoint.next = new Token();
        assertSame(fixture.endpoint.next, fixture.connect());
    }

    @Test public void clearingQueuedAcquisitionDoesNotRunObsoleteConnector() {
        Fixture fixture = new Fixture();
        CompletableFuture<Token> obsolete = fixture.connection.request();
        fixture.connection.clear();
        CompletableFuture<Token> replacement = fixture.connection.request();
        fixture.executor.runAll();
        assertNull(obsolete.join());
        assertSame(fixture.endpoint.next, replacement.join());
        assertEquals(1, fixture.endpoint.connects);
    }

    @Test public void clearingRunningAcquisitionDiscardsItsLateResult() {
        Fixture fixture = new Fixture();
        fixture.endpoint.duringConnect = fixture.connection::clear;
        CompletableFuture<Token> obsolete = fixture.connection.request();
        fixture.executor.runAll();
        assertNull(obsolete.join());
        assertNull(fixture.connection.peek());
        assertEquals(1, fixture.endpoint.unlinks.get());
        fixture.endpoint.duringConnect = () -> {};
        fixture.endpoint.next = new Token();
        assertSame(fixture.endpoint.next, fixture.connect());
    }

    @Test public void deathRegistrationFailureDoesNotPublishService() {
        Fixture fixture = new Fixture();
        fixture.endpoint.failRegistration = true;
        CompletableFuture<Token> request = fixture.connection.request();
        fixture.executor.runAll();
        assertNull(request.join());
        assertNull(fixture.connection.peek());
    }

    @Test public void waiterTimeoutDoesNotCancelOtherWaitersConnection() {
        Fixture fixture = new Fixture();
        CompletableFuture<Token> shared = fixture.connection.request();
        assertNull(fixture.connection.await(0));
        assertFalse(shared.isDone());
        fixture.executor.runAll();
        assertSame(fixture.endpoint.next, shared.join());
    }

    @Test public void interruptingWaiterPreservesInterruptWithoutCancellingSharedWork() throws Exception {
        Fixture fixture = new Fixture();
        CompletableFuture<Token> shared = fixture.connection.request();
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            started.countDown();
            assertNull(fixture.connection.await(10_000));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        assertTrue(started.await(3, TimeUnit.SECONDS));
        waiter.interrupt();
        waiter.join(3_000);
        assertFalse(waiter.isAlive());
        assertTrue(interrupted.get());
        assertFalse(shared.isDone());
        fixture.executor.runAll();
        assertSame(fixture.endpoint.next, shared.join());
    }

    private static final class Fixture {
        final ManualExecutor executor = new ManualExecutor();
        final FakeEndpoint endpoint = new FakeEndpoint();
        final AtomicLong now = new AtomicLong();
        final AtomicInteger invalidations = new AtomicInteger();
        final ServiceConnection<Token> connection = new ServiceConnection<>(executor, endpoint,
                invalidations::incrementAndGet, now::get, 2_000);

        Token connect() {
            CompletableFuture<Token> result = connection.request();
            executor.runAll();
            return result.join();
        }
    }

    private static final class ManualExecutor implements Executor {
        final Queue<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        void runAll() { while (!tasks.isEmpty()) tasks.remove().run(); }
    }

    private static final class Token {
        boolean alive = true;
    }

    private static final class FakeEndpoint implements ServiceConnection.Endpoint<Token> {
        Token next = new Token();
        int connects;
        boolean dieWhileRegistering;
        boolean failRegistration;
        Runnable duringConnect = () -> {};
        final List<Runnable> deaths = new ArrayList<>();
        final AtomicInteger unlinks = new AtomicInteger();

        @Override public Token connect() {
            connects++;
            duringConnect.run();
            return next;
        }
        @Override public boolean isAlive(Token value) { return value.alive; }
        @Override public AutoCloseable observeDeath(Token value, Runnable onDeath) throws Exception {
            if (failRegistration) throw new Exception("Endpoint already dead");
            deaths.add(onDeath);
            if (dieWhileRegistering) onDeath.run();
            return unlinks::incrementAndGet;
        }
    }
}
