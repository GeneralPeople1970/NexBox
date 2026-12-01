package com.nexbox.core.app;

import android.os.IBinder;
import android.os.RemoteException;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** A guest runtime belongs to exactly one core Binder lifetime; it cannot be rebound. */
final class GuestCoreConnection {
    private final Consumer<String> onDisconnected;
    private final AtomicBoolean disconnected = new AtomicBoolean();
    private IBinder coreToken;

    GuestCoreConnection(Runnable onDisconnected) {
        Objects.requireNonNull(onDisconnected);
        this.onDisconnected = reason -> onDisconnected.run();
    }

    GuestCoreConnection(Consumer<String> onDisconnected) {
        this.onDisconnected = Objects.requireNonNull(onDisconnected);
    }

    synchronized void bind(IBinder token) {
        Objects.requireNonNull(token, "Core process token is required");
        if (disconnected.get()) throw new IllegalStateException("The guest's core process has exited");
        if (coreToken != null && !coreToken.equals(token)) {
            throw new IllegalStateException("Cannot attach an existing guest to a different core process");
        }
        if (coreToken == null) {
            coreToken = token;
            try {
                token.linkToDeath(() -> disconnect("core_binder_died"), 0);
            } catch (RemoteException failure) {
                disconnect("core_death_registration_failed");
                throw new IllegalStateException("The core process exited during guest attachment", failure);
            }
        }
        if (!token.isBinderAlive() || disconnected.get()) {
            disconnect("core_binder_not_alive");
            throw new IllegalStateException("The core process exited during guest attachment");
        }
    }

    private void disconnect(String reason) {
        if (disconnected.compareAndSet(false, true)) onDisconnected.accept(reason);
    }
}
