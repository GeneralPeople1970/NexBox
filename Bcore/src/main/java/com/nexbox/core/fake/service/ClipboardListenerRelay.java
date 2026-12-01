package com.nexbox.core.fake.service;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Handler;
import android.os.Looper;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.am.IBClipboardListener;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** The guest holds Android listeners locally; only the attaching core may signal changes. */
final class ClipboardListenerRelay {
    private static final String DESCRIPTOR = "android.content.IOnPrimaryClipChangedListener";
    private static final Map<IBinder, RelayRecord> RELAYS = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Method callbackMethod;

    private ClipboardListenerRelay() { }

    static IInterface wrap(IInterface listener) throws Exception {
        if (!isLocalListener(listener)) throw new SecurityException("Clipboard listener must be local");
        synchronized (RELAYS) {
            RelayRecord existing = RELAYS.get(listener.asBinder());
            if (existing != null) { existing.beginAdd(); return existing.interfaceProxy; }
            if (RELAYS.size() >= 64) throw new IllegalStateException("Clipboard listener capacity reached");
            AppConfig owner = BActivityThread.getAppConfig();
            if (owner == null || owner.token == null || owner.userGeneration <= 0) {
                throw new SecurityException("Clipboard listener owner is unavailable");
            }
            Relay relay = new Relay(listener, owner);
            RelayRecord record = new RelayRecord(relay, owner.packageName, owner.userId,
                    owner.userGeneration, owner.buid);
            record.beginAdd();
            RELAYS.put(listener.asBinder(), record);
            return relay;
        }
    }

    static void registrationSucceeded(IInterface listener, long registrationId) {
        IInterface relay = null;
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            if (record != null) {
                record.registrationId = registrationId;
                record.addSucceeded();
                relay = record.interfaceProxy;
            }
        }
        if (relay instanceof Relay) ((Relay) relay).schedulePending();
    }

    static IInterface forRemoval(IInterface listener) {
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            return record == null ? null : record.interfaceProxy;
        }
    }

    static void prepareRegistration(IInterface relay, Bundle request) {
        if (!(relay instanceof Relay)) throw new SecurityException("Clipboard relay is not local");
        request.putBinder("callbackToken", ((Relay) relay).callbackToken);
    }

    static boolean isLocalListener(IInterface listener) {
        return listener != null && listener.asBinder() != null
                && listener.asBinder().queryLocalInterface(DESCRIPTOR) == listener;
    }

    static boolean hasOwnerRegistration(IInterface listener) {
        if (listener == null || listener.asBinder() == null) return false;
        AppConfig current = BActivityThread.getAppConfig();
        if (current == null) return false;
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            return record != null && record.isRetained() && record.belongsTo(current.packageName,
                    current.userId, current.userGeneration, current.buid);
        }
    }

    static void registrationFailed(IInterface listener) {
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            if (record != null && record.addFailed()) RELAYS.remove(listener.asBinder());
        }
    }

    static void registrationRemoved(IInterface listener) {
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            if (record != null && record.removeSucceeded()) RELAYS.remove(listener.asBinder());
        }
    }

    static final class RelayRecord {
        final IInterface interfaceProxy;
        private final String packageName;
        private final int userId;
        private final long userGeneration;
        private final int virtualAppId;
        private boolean registered;
        private int pendingAdds;
        private long registrationId;

        RelayRecord(IInterface interfaceProxy, String packageName, int userId,
                long userGeneration, int virtualAppId) {
            this.interfaceProxy = interfaceProxy;
            this.packageName = packageName;
            this.userId = userId;
            this.userGeneration = userGeneration;
            this.virtualAppId = virtualAppId;
        }
        void beginAdd() { pendingAdds++; }
        void addSucceeded() { if (pendingAdds > 0) pendingAdds--; registered = true; }
        boolean addFailed() { if (pendingAdds > 0) pendingAdds--; return !registered && pendingAdds == 0; }
        boolean removeSucceeded() { registered = false; return pendingAdds == 0; }
        boolean isRetained() { return registered || pendingAdds > 0; }
        boolean belongsTo(String pkg, int user, long generation, int appId) {
            return packageName.equals(pkg) && userId == user && userGeneration == generation && virtualAppId == appId;
        }
    }

    private static Method callbackMethod() throws ReflectiveOperationException {
        Method method = callbackMethod;
        if (method != null) return method;
        Class<?> type = Class.forName(DESCRIPTOR, false, IBinder.class.getClassLoader());
        try { method = type.getDeclaredMethod("dispatchPrimaryClipChanged"); }
        catch (NoSuchMethodException | SecurityException failure) {
            method = HiddenApiBypass.getDeclaredMethod(type, "dispatchPrimaryClipChanged");
        }
        if (method.getReturnType() != void.class || method.getParameterTypes().length != 0) {
            throw new NoSuchMethodException("Unsupported clipboard callback contract");
        }
        method.setAccessible(true);
        callbackMethod = method;
        return method;
    }

    private static final class Relay extends IBClipboardListener.Stub {
        final IInterface listener;
        final AppConfig owner;
        final Method callback;
        final IBinder callbackToken = new Binder();
        private boolean dispatchQueued;
        private boolean pendingChange;
        private long pendingRegistrationId;

        Relay(IInterface listener, AppConfig owner) throws ReflectiveOperationException {
            this.listener = listener;
            this.owner = owner;
            callback = callbackMethod();
        }

        private void requireCore(IBinder proof) {
            // Oneway Binder delivers callingPid=0. Only the core received this private
            // per-relay token in the authenticated registration; shared UID alone is insufficient.
            if (Binder.getCallingUid() != NexBoxCore.getHostUid() || proof != callbackToken
                    || owner.token == null || !owner.token.isBinderAlive()) {
                throw new SecurityException("Clipboard callback caller is not the owning core");
            }
        }

        @Override public void verifyOwner(long challenge, IBinder proof) {
            requireCore(proof);
            long identity = Binder.clearCallingIdentity();
            try {
                Bundle request = VirtualClipboardClient.request(owner);
                request.putBinder("listener", this);
                request.putLong("challenge", challenge);
                VirtualClipboardClient.call("confirmListener", request);
            } catch (RuntimeException failure) {
                ServiceContractDiagnostics.record("Clipboard", "verifyOwner", "rejected",
                        "listener_owner_confirmation_failed");
            } finally { Binder.restoreCallingIdentity(identity); }
        }

        @Override public void onPrimaryClipChanged(long registrationId, IBinder proof) {
            requireCore(proof);
            synchronized (this) {
                pendingChange = true;
                pendingRegistrationId = registrationId;
            }
            schedulePending();
        }

        private void schedulePending() {
            synchronized (this) {
                if (!pendingChange || dispatchQueued) return;
                dispatchQueued = true;
            }
            if (!MAIN.post(() -> {
                long registrationId;
                synchronized (this) {
                    dispatchQueued = false;
                    if (!pendingChange) return;
                    registrationId = pendingRegistrationId;
                }
                // A background add can receive a change before its registration receipt.
                // Keep one pending signal until registrationSucceeded publishes that ID.
                if (!isRegistered(registrationId)) return;
                synchronized (this) {
                    if (pendingRegistrationId == registrationId) pendingChange = false;
                }
                dispatch(registrationId);
            })) {
                synchronized (this) { dispatchQueued = false; }
                ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged", "suppressed",
                        "listener_main_queue_unavailable");
            }
        }

        private void dispatch(long registrationId) {
            AppConfig current = BActivityThread.getAppConfig();
            if (current == null || current.token != owner.token || current.userGeneration != owner.userGeneration) return;
            long identity = Binder.clearCallingIdentity();
            try {
                if (!isRegistered(registrationId)) return;
                Bundle request = VirtualClipboardClient.request(owner);
                request.putBinder("listener", this);
                request.putLong("registrationId", registrationId);
                if (!VirtualClipboardClient.call("validateListener", request).getBoolean("valid")
                        || !BActivityManager.get().hasCurrentGuestTopResumedActivity()
                        || !isRegistered(registrationId)) return;
                // Framework dispatch itself posts to the manager's Handler. Application
                // callbacks and Binder calls must never run under a relay/listener monitor.
                callback.invoke(listener);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof Error) throw (Error) failure.getCause();
                // Android listener dispatch posts to its Handler; never log application payloads.
                ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged", "failed",
                        "listener_callback_failed");
            } catch (ReflectiveOperationException | RuntimeException failure) {
                ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged", "suppressed",
                        failure.getClass().getSimpleName());
            } finally { Binder.restoreCallingIdentity(identity); }
        }

        private boolean isRegistered(long registrationId) {
            synchronized (RELAYS) {
                RelayRecord record = RELAYS.get(listener.asBinder());
                return record != null && record.interfaceProxy == this && record.registered
                        && record.registrationId == registrationId;
            }
        }
    }
}
