package com.nexbox.core.fake.service;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.utils.Slog;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

final class ClipboardListenerRelay {
    private static final String DESCRIPTOR = "android.content.IOnPrimaryClipChangedListener";
    private static final int MAX_LISTENERS = 256;
    private static final boolean VIRTUAL_CLIPBOARD_BACKEND_AVAILABLE = false;
    private static final Map<IBinder, RelayRecord> RELAYS = new HashMap<>();
    private static volatile int callbackTransaction = -1;
    private static volatile Method callbackMethod;
    private static volatile Method asInterfaceMethod;

    private ClipboardListenerRelay() { }

    static IInterface wrap(IInterface listener) throws Exception {
        if (listener == null || listener.asBinder() == null) {
            throw new IllegalArgumentException("Missing clipboard listener");
        }
        IBinder original = listener.asBinder();
        if (original.queryLocalInterface(DESCRIPTOR) == null) {
            ServiceContractDiagnostics.record("Clipboard", "addPrimaryClipChangedListener", "rejected",
                    "remote_listener_unsupported");
            throw new SecurityException("Guest clipboard listeners must belong to the current process");
        }
        synchronized (RELAYS) {
            RelayRecord existing = RELAYS.get(original);
            if (existing != null) {
                existing.beginAdd();
                return existing.interfaceProxy;
            }
            if (RELAYS.size() >= MAX_LISTENERS) {
                ServiceContractDiagnostics.record("Clipboard", "addPrimaryClipChangedListener", "rejected",
                        "listener_capacity_reached");
                throw new IllegalStateException("Guest clipboard listener capacity reached");
            }
            AppConfig owner = BActivityThread.getAppConfig();
            if (owner == null || owner.packageName == null || owner.packageName.isEmpty()
                    || owner.userId < 0 || owner.userGeneration <= 0 || owner.buid <= 0) {
                ServiceContractDiagnostics.record("Clipboard", "addPrimaryClipChangedListener", "rejected",
                        "owner_identity_unavailable");
                throw new SecurityException("Clipboard listener owner identity is unavailable");
            }
            Relay relay = new Relay(listener, owner.packageName, owner.userId,
                    owner.userGeneration, owner.buid);
            IInterface wrapped = asInterface(relay);
            RelayRecord record = new RelayRecord(wrapped, owner.packageName, owner.userId,
                    owner.userGeneration, owner.buid);
            record.beginAdd();
            RELAYS.put(original, record);
            return wrapped;
        }
    }

    static void registrationSucceeded(IInterface listener) {
        if (listener == null || listener.asBinder() == null) return;
        synchronized (RELAYS) {
            RelayRecord record = RELAYS.get(listener.asBinder());
            if (record != null) record.addSucceeded();
        }
    }

    static IInterface forRemoval(IInterface listener) {
        if (listener == null || listener.asBinder() == null) return listener;
        synchronized (RELAYS) {
            RelayRecord relay = RELAYS.get(listener.asBinder());
            return relay == null ? listener : relay.interfaceProxy;
        }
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
            RelayRecord relay = RELAYS.get(listener.asBinder());
            return relay != null && relay.isRetained()
                    && relay.belongsTo(current.packageName, current.userId,
                    current.userGeneration, current.buid);
        }
    }

    static void registrationFailed(IInterface listener) {
        if (listener == null || listener.asBinder() == null) return;
        synchronized (RELAYS) {
            RelayRecord relay = RELAYS.get(listener.asBinder());
            if (relay != null && relay.addFailed()) RELAYS.remove(listener.asBinder());
        }
    }

    static void registrationRemoved(IInterface listener) {
        if (listener == null || listener.asBinder() == null) return;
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

        RelayRecord(IInterface interfaceProxy, String packageName, int userId,
                long userGeneration, int virtualAppId) {
            this.interfaceProxy = interfaceProxy;
            this.packageName = packageName;
            this.userId = userId;
            this.userGeneration = userGeneration;
            this.virtualAppId = virtualAppId;
        }

        void beginAdd() {
            pendingAdds++;
        }

        void addSucceeded() {
            if (pendingAdds > 0) pendingAdds--;
            registered = true;
        }

        boolean addFailed() {
            if (pendingAdds > 0) pendingAdds--;
            return !registered && pendingAdds == 0;
        }

        boolean removeSucceeded() {
            registered = false;
            return pendingAdds == 0;
        }

        boolean isRetained() {
            return registered || pendingAdds > 0;
        }

        boolean belongsTo(String callerPackage, int callerUserId, long callerGeneration,
                int callerVirtualAppId) {
            return packageName.equals(callerPackage) && userId == callerUserId
                    && userGeneration == callerGeneration && virtualAppId == callerVirtualAppId;
        }
    }

    private static IInterface asInterface(IBinder binder) throws Exception {
        Method method = asInterfaceMethod;
        if (method == null) {
            Class<?> stub = Class.forName(DESCRIPTOR + "$Stub", false, IBinder.class.getClassLoader());
            try {
                method = stub.getDeclaredMethod("asInterface", IBinder.class);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                method = HiddenApiBypass.getDeclaredMethod(stub, "asInterface", IBinder.class);
            }
            if (!Modifier.isStatic(method.getModifiers())
                    || method.getReturnType() != Class.forName(DESCRIPTOR, false, IBinder.class.getClassLoader())) {
                throw new IllegalStateException("Unexpected clipboard listener interface contract");
            }
            method.setAccessible(true);
            asInterfaceMethod = method;
        }
        Object result;
        try {
            result = method.invoke(null, binder);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw failure;
        }
        if (!(result instanceof IInterface) || ((IInterface) result).asBinder() != binder) {
            throw new IllegalStateException("Clipboard listener relay interface did not retain its Binder");
        }
        return (IInterface) result;
    }

    private static Method callbackMethod() throws Exception {
        Method method = callbackMethod;
        if (method != null) return method;
        Class<?> listenerType = Class.forName(DESCRIPTOR, false, IBinder.class.getClassLoader());
        try {
            method = listenerType.getDeclaredMethod("dispatchPrimaryClipChanged");
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            method = HiddenApiBypass.getDeclaredMethod(listenerType, "dispatchPrimaryClipChanged");
        }
        if (method.getReturnType() != void.class || method.getParameterTypes().length != 0) {
            throw new IllegalStateException("Unexpected clipboard listener callback signature");
        }
        method.setAccessible(true);
        callbackMethod = method;
        return method;
    }

    private static int callbackTransaction() throws Exception {
        int cached = callbackTransaction;
        if (cached > 0) return cached;
        Class<?> stub = Class.forName(DESCRIPTOR + "$Stub", false, IBinder.class.getClassLoader());
        Field field;
        try {
            field = stub.getDeclaredField("TRANSACTION_dispatchPrimaryClipChanged");
        } catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            field = null;
            for (Field candidate : HiddenApiBypass.getStaticFields(stub)) {
                if ("TRANSACTION_dispatchPrimaryClipChanged".equals(candidate.getName())) {
                    field = candidate;
                    break;
                }
            }
            if (field == null) throw new NoSuchFieldException("Clipboard callback transaction");
        }
        if (field.getType() != int.class || !Modifier.isStatic(field.getModifiers())) {
            throw new IllegalStateException("Unexpected clipboard callback transaction field");
        }
        field.setAccessible(true);
        cached = field.getInt(null);
        if (cached <= 0) throw new IllegalStateException("Invalid clipboard callback transaction");
        callbackTransaction = cached;
        return cached;
    }

    private static final class Relay extends Binder {
        private final IInterface listener;
        private final String packageName;
        private final int userId;
        private final long userGeneration;
        private final int virtualAppId;
        private final Method callback;
        private final int transaction;

        Relay(IInterface listener, String packageName, int userId, long userGeneration,
                int virtualAppId) throws Exception {
            this.listener = listener;
            this.packageName = packageName;
            this.userId = userId;
            this.userGeneration = userGeneration;
            this.virtualAppId = virtualAppId;
            callback = callbackMethod();
            transaction = callbackTransaction();
            attachInterface(null, DESCRIPTOR);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(DESCRIPTOR);
                return true;
            }
            if (code != transaction) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            if (data.dataAvail() != 0) throw new IllegalArgumentException("Unexpected clipboard callback payload");
            boolean systemCaller = Binder.getCallingUid() == Process.SYSTEM_UID;
            if (!systemCaller) {
                ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged", "rejected",
                        "unexpected_callback_caller");
                return true;
            }
            AppConfig current = BActivityThread.getAppConfig();
            boolean ownerLifetimeMatches = current != null && packageName.equals(current.packageName)
                    && current.userId == userId && current.userGeneration == userGeneration
                    && current.buid == virtualAppId;
            if (!ownerLifetimeMatches) {
                return true;
            }
            long identity = Binder.clearCallingIdentity();
            try {
                try {
                    VirtualUserQueries.current();
                } catch (Exception failure) {
                    ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged",
                            "suppressed", "guest_generation_unavailable");
                    return true;
                }
                boolean guestHasTopResumedActivity =
                        BActivityManager.get().hasCurrentGuestTopResumedActivity();
                if (!ClipboardCallPolicy.mayDeliverClipboardChange(
                        VIRTUAL_CLIPBOARD_BACKEND_AVAILABLE, systemCaller,
                        ownerLifetimeMatches, guestHasTopResumedActivity)) return true;
                callback.invoke(listener);
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof RemoteException) throw (RemoteException) cause;
                if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                RemoteException remoteFailure =
                        new RemoteException("Guest clipboard listener callback failed");
                remoteFailure.initCause(cause);
                throw remoteFailure;
            } catch (ReflectiveOperationException failure) {
                RemoteException remoteFailure =
                        new RemoteException("Guest clipboard listener callback unavailable");
                remoteFailure.initCause(failure);
                throw remoteFailure;
            } catch (RuntimeException failure) {
                ServiceContractDiagnostics.record("Clipboard", "dispatchPrimaryClipChanged", "suppressed",
                        failure.getClass().getSimpleName());
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
            return true;
        }
    }
}
