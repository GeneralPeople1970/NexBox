package com.nexbox.core.core.connection;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.*;

public class ServiceReadinessTest {
    @Test public void allCallersJoinTheSameInitializationAttempt() {
        ManualScheduler scheduler = new ManualScheduler();
        CompletableFuture<Boolean> connection = new CompletableFuture<>();
        AtomicInteger calls = new AtomicInteger();
        ServiceReadiness readiness = create(scheduler, () -> {
            calls.incrementAndGet();
            return connection;
        });
        CompletableFuture<Boolean> first = readiness.request();
        assertSame(first, readiness.request());
        assertEquals(1, calls.get());
        assertEquals(ServiceReadiness.State.CONNECTING, readiness.getState());
        connection.complete(true);
        assertTrue(first.join());
        assertEquals(ServiceReadiness.State.READY, readiness.getState());
        assertTrue(readiness.request().join());
        assertEquals(1, calls.get());
        assertEquals(0, scheduler.pending());
    }

    @Test public void missingServicesNeverMarkSuccessAndStopRetryingAtDeadline() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicInteger calls = new AtomicInteger();
        ServiceReadiness readiness = create(scheduler, () -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(false);
        });
        CompletableFuture<Boolean> result = readiness.request();
        scheduler.advanceTo(9_999);
        assertFalse(result.isDone());
        scheduler.advanceTo(10_000);
        assertFalse(result.join());
        assertEquals(ServiceReadiness.State.FAILED, readiness.getState());
        assertEquals(5, calls.get());
        scheduler.advanceTo(60_000);
        assertEquals(5, calls.get());
        assertEquals(0, scheduler.pending());
    }

    @Test public void successfulRetryCancelsRemainingTimeoutAndRetryTasks() {
        ManualScheduler scheduler = new ManualScheduler();
        Queue<Boolean> results = new ArrayDeque<>();
        results.add(false);
        results.add(true);
        ServiceReadiness readiness = create(scheduler,
                () -> CompletableFuture.completedFuture(results.remove()));
        CompletableFuture<Boolean> result = readiness.request();
        scheduler.advanceTo(1_999);
        assertFalse(result.isDone());
        scheduler.advanceTo(2_000);
        assertTrue(result.join());
        assertEquals(ServiceReadiness.State.READY, readiness.getState());
        assertEquals(0, scheduler.pending());
        scheduler.advanceTo(60_000);
        assertTrue(result.join());
    }

    @Test public void hungProviderTimesOutAndLateCompletionCannotReviveFailedAttempt() {
        ManualScheduler scheduler = new ManualScheduler();
        CompletableFuture<Boolean> connection = new CompletableFuture<>();
        ServiceReadiness readiness = create(scheduler, () -> connection);
        CompletableFuture<Boolean> result = readiness.request();
        scheduler.advanceTo(10_000);
        assertFalse(result.join());
        connection.complete(true);
        assertEquals(ServiceReadiness.State.FAILED, readiness.getState());
        assertFalse(result.join());
        assertEquals(0, scheduler.pending());
    }

    @Test public void binderDeathDuringAttemptRequiresAnotherValidatedAttempt() {
        ManualScheduler scheduler = new ManualScheduler();
        CompletableFuture<Boolean> firstConnection = new CompletableFuture<>();
        AtomicInteger calls = new AtomicInteger();
        ServiceReadiness readiness = create(scheduler, () -> calls.getAndIncrement() == 0
                ? firstConnection : CompletableFuture.completedFuture(true));
        CompletableFuture<Boolean> result = readiness.request();
        readiness.invalidate();
        firstConnection.complete(true);
        assertFalse(result.isDone());
        assertEquals(ServiceReadiness.State.CONNECTING, readiness.getState());
        scheduler.advanceTo(2_000);
        assertTrue(result.join());
        assertEquals(2, calls.get());
    }

    @Test public void binderDeathClearsReadyStateWithoutBackgroundReconnectLoop() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicInteger calls = new AtomicInteger();
        ServiceReadiness readiness = create(scheduler, () -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(true);
        });
        assertTrue(readiness.request().join());
        readiness.invalidate();
        assertEquals(ServiceReadiness.State.IDLE, readiness.getState());
        scheduler.advanceTo(60_000);
        assertEquals(1, calls.get());
        assertEquals(0, scheduler.pending());
        assertTrue(readiness.request().join());
        assertEquals(2, calls.get());
    }

    @Test public void failuresUseCooldownBeforeStartingANewFlight() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicInteger calls = new AtomicInteger();
        ServiceReadiness readiness = create(scheduler, () -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(false);
        });
        readiness.request();
        scheduler.advanceTo(10_000);
        assertFalse(readiness.request().join());
        assertEquals(5, calls.get());
        scheduler.advanceTo(12_000);
        assertFalse(readiness.request().isDone());
        assertEquals(6, calls.get());
    }

    @Test public void zeroTimeoutWaiterDoesNotCancelSharedInitialization() {
        ManualScheduler scheduler = new ManualScheduler();
        CompletableFuture<Boolean> connection = new CompletableFuture<>();
        ServiceReadiness readiness = create(scheduler, () -> connection);
        CompletableFuture<Boolean> result = readiness.request();
        assertFalse(readiness.await(0));
        assertFalse(result.isDone());
        connection.complete(true);
        assertTrue(result.join());
    }

    @Test public void connectorExceptionRemainsBoundedFailureInsteadOfFakeSuccess() {
        ManualScheduler scheduler = new ManualScheduler();
        ServiceReadiness readiness = create(scheduler, () -> { throw new IllegalStateException("no provider"); });
        CompletableFuture<Boolean> result = readiness.request();
        scheduler.advanceTo(10_000);
        assertFalse(result.join());
        assertEquals(ServiceReadiness.State.FAILED, readiness.getState());
        assertEquals(0, scheduler.pending());
    }

    private static ServiceReadiness create(ManualScheduler scheduler,
                                            Supplier<CompletableFuture<Boolean>> connect) {
        return new ServiceReadiness(scheduler, connect,
                () -> TimeUnit.MILLISECONDS.toNanos(scheduler.now), 10_000, 2_000);
    }

    private static final class ManualScheduler implements ServiceReadiness.Scheduler {
        long now;
        long sequence;
        final PriorityQueue<ScheduledTask> tasks = new PriorityQueue<>(
                Comparator.comparingLong((ScheduledTask task) -> task.at)
                        .thenComparingLong(task -> task.sequence));

        @Override public Runnable schedule(Runnable runnable, long delayMs) {
            ScheduledTask task = new ScheduledTask(now + delayMs, sequence++, runnable);
            tasks.add(task);
            return () -> task.cancelled = true;
        }

        void advanceTo(long target) {
            while (!tasks.isEmpty() && tasks.peek().at <= target) {
                ScheduledTask task = tasks.remove();
                now = task.at;
                if (!task.cancelled) task.runnable.run();
            }
            now = target;
        }

        int pending() {
            return (int) tasks.stream().filter(task -> !task.cancelled).count();
        }
    }

    private static final class ScheduledTask {
        final long at;
        final long sequence;
        final Runnable runnable;
        boolean cancelled;

        ScheduledTask(long at, long sequence, Runnable runnable) {
            this.at = at;
            this.sequence = sequence;
            this.runnable = runnable;
        }
    }
}
