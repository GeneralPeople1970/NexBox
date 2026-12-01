package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import java.util.Map;
import java.util.WeakHashMap;

/** Process-local registrations for the fixed UiMode query state; never subscribes to host changes. */
final class UiModeLocalCallbacks {
    private static final String DESCRIPTOR = "android.app.IUiModeManagerCallback";
    private static final int MAX_CALLBACKS = 64;
    private final Map<IBinder, Boolean> callbacks = new WeakHashMap<>();

    synchronized void register(IInterface callback) {
        IBinder binder = requireLocal(callback);
        if (!callbacks.containsKey(binder) && callbacks.size() >= MAX_CALLBACKS) {
            throw new IllegalStateException("Guest UiMode callback capacity reached");
        }
        callbacks.put(binder, Boolean.TRUE);
    }

    synchronized boolean unregister(IInterface callback) {
        return callbacks.remove(requireLocal(callback)) != null;
    }

    static IBinder requireLocal(IInterface callback) {
        if (callback == null) throw new SecurityException("Missing UiMode callback");
        IBinder binder = callback.asBinder();
        try {
            if (binder != null && binder.isBinderAlive()
                    && DESCRIPTOR.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(DESCRIPTOR) == callback) return binder;
        } catch (RemoteException failure) {
            throw new SecurityException("UiMode callback descriptor is unavailable", failure);
        }
        throw new SecurityException("UiMode callback must belong to the current guest process");
    }
}
