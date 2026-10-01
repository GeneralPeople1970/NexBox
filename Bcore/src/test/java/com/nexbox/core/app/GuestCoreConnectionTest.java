package com.nexbox.core.app;

import android.os.IBinder;
import android.os.RemoteException;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class GuestCoreConnectionTest {
    @Test public void theCoreTokenIsMonitoredAndDisconnectRunsOnce() {
        FakeCore core = new FakeCore();
        AtomicInteger exits = new AtomicInteger();
        GuestCoreConnection connection = new GuestCoreConnection(exits::incrementAndGet);
        connection.bind(core.token);
        connection.bind(core.token);
        assertEquals(1, core.recipients.size());
        assertEquals(0, exits.get());
        core.die();
        core.die();
        assertEquals(1, exits.get());
    }

    @Test public void aDeadCoreCannotPublishAGuestConnection() {
        FakeCore core = new FakeCore();
        core.alive = false;
        AtomicInteger exits = new AtomicInteger();
        GuestCoreConnection connection = new GuestCoreConnection(exits::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> connection.bind(core.token));
        assertEquals(1, exits.get());
    }

    @Test public void deathDuringRegistrationIsNotReportedAsConnected() {
        FakeCore core = new FakeCore();
        core.dieDuringLink = true;
        AtomicInteger exits = new AtomicInteger();
        GuestCoreConnection connection = new GuestCoreConnection(exits::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> connection.bind(core.token));
        assertEquals(1, exits.get());
    }

    @Test public void aDifferentCoreCannotAdoptTheOldRuntime() {
        FakeCore original = new FakeCore();
        FakeCore replacement = new FakeCore();
        AtomicInteger exits = new AtomicInteger();
        GuestCoreConnection connection = new GuestCoreConnection(exits::incrementAndGet);
        connection.bind(original.token);
        assertThrows(IllegalStateException.class, () -> connection.bind(replacement.token));
        assertEquals(0, replacement.recipients.size());
        assertEquals(0, exits.get());
        original.die();
        assertThrows(IllegalStateException.class, () -> connection.bind(replacement.token));
        assertEquals(1, exits.get());
    }

    @Test public void aMissingTokenIsRejectedBeforeRegistration() {
        AtomicInteger exits = new AtomicInteger();
        GuestCoreConnection connection = new GuestCoreConnection(exits::incrementAndGet);
        assertThrows(NullPointerException.class, () -> connection.bind(null));
        assertEquals(0, exits.get());
    }

    private static final class FakeCore {
        final List<IBinder.DeathRecipient> recipients = new ArrayList<>();
        boolean alive = true;
        boolean dieDuringLink;
        final IBinder token = (IBinder) Proxy.newProxyInstance(
                GuestCoreConnectionTest.class.getClassLoader(), new Class<?>[]{IBinder.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "linkToDeath":
                            if (!alive) throw new RemoteException("Core is dead");
                            recipients.add((IBinder.DeathRecipient) args[0]);
                            if (dieDuringLink) die();
                            return null;
                        case "isBinderAlive":
                            return alive;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "FakeCore";
                        default:
                            throw new AssertionError("Unexpected Binder operation: " + method.getName());
                    }
                });

        void die() {
            alive = false;
            for (IBinder.DeathRecipient recipient : new ArrayList<>(recipients)) recipient.binderDied();
        }
    }
}
