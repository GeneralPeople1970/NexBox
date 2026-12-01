package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

import black.android.net.BRIConnectivityManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.utils.Slog;

/** Preserve real networks, callback registrations and permission failures at the system boundary. */
@ScanClass(VpnCommonProxy.class)
public class IConnectivityManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IConnectivityManagerProxy";

    public IConnectivityManagerProxy() {
        super(BRServiceManager.get().getService(Context.CONNECTIVITY_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIConnectivityManagerStub.get().asInterface(
                BRServiceManager.get().getService(Context.CONNECTIVITY_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.CONNECTIVITY_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && ConnectivityRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        String name = method.getName();
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] types = new String[parameterTypes.length];
        for (int i = 0; i < types.length; i++) types[i] = parameterTypes[i].getName();
        ConnectivityMessengerRelay.Registration messengerRegistration = null;
        ConnectivityMessengerRelay.Release messengerRelease = null;
        try {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            if (ConnectivityCallPolicy.shouldRejectGuestDiagnosticsRegistration(name, guestProcess)) {
                ServiceContractDiagnostics.record("ConnectivityDiagnostics", name,
                        "rejected", "virtual_callback_backend_unavailable");
                ConnectivityDiagnosticsCachePolicy.CleanupResult cleanup =
                        ConnectivityDiagnosticsCallbackCache.removeRejectedRegistration(method, args);
                if (cleanup == ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED) {
                    ServiceContractDiagnostics.record("ConnectivityDiagnostics", name,
                            "callbackCacheCleanup", "cleanupUnconfirmed");
                }
                throw new SecurityException(
                        "Guest Connectivity diagnostics requires a virtual callback relay");
            }
            if (ConnectivityCallPolicy.shouldRejectGuestCallbackRegistration(
                    name, guestProcess)) {
                ServiceContractDiagnostics.record("Connectivity", name,
                        "rejected", name.startsWith("releasePendingNetworkRequest")
                                ? "pending_network_request_owner_unavailable"
                                : "virtual_callback_backend_unavailable");
                throw new UnsupportedOperationException(
                        name.startsWith("releasePendingNetworkRequest")
                                ? "Guest pending network request cleanup requires a virtual owner registry"
                                : "Guest Connectivity callback registration requires a virtual relay");
            }
            if (guestProcess) {
                enforceGuestPermission(ConnectivityCallPolicy.permissionRequirement(name, types));
                enforcePendingIntentOwner(name, types, args);
                if ("registerNetworkActivityListener".equals(name)
                        || "unregisterNetworkActivityListener".equals(name)) {
                    if (!ConnectivityCallbackPolicy.isNetworkActivityListenerLocal(
                            name, types, method.getReturnType().getName(), args)) {
                        ServiceContractDiagnostics.record("Connectivity", name, "rejected",
                                "callback_not_local");
                        throw new SecurityException(
                                "Network activity listener must belong to the current guest process");
                    }
                    if ("registerNetworkActivityListener".equals(name)) {
                        try {
                            VirtualUserQueries.current();
                        } catch (Exception failure) {
                            ServiceContractDiagnostics.record("Connectivity", name, "rejected",
                                    "guest_generation_unavailable");
                            throw new SecurityException(
                                    "Connectivity guest generation is unavailable");
                        }
                    }
                }
            }
            Object[] mapped = ConnectivityCallPolicy.rewrite(name, types, args,
                    BActivityThread.getAppPackageName(), BActivityThread.getBUid(), BActivityThread.getUserId(),
                    NexBoxCore.getHostPkg(), NexBoxCore.getHostUid(), NexBoxCore.getHostUserId());
            Object service = getBase();
            if (guestProcess) {
                messengerRegistration = ConnectivityMessengerRelay.prepare(
                        method, types, mapped, service,
                        ConnectivityCallPolicy.permissionRequirement(name, types));
                messengerRelease = ConnectivityMessengerRelay.beginRelease(method, types, mapped);
            }
            // Keep the existing, narrowly named VPN adapters. Network queries and callback
            // registration call the actual Binder once; they never fabricate Network(1),
            // validated/Wi-Fi capabilities, DNS servers, or a successful null request.
            Object result = isVpnAdapter(name) ? super.invoke(proxy, method, mapped)
                    : method.invoke(service, mapped);
            if (messengerRegistration != null) {
                ConnectivityMessengerRelay.commit(messengerRegistration, result);
                messengerRegistration = null;
            }
            if (messengerRelease != null) {
                ConnectivityMessengerRelay.finishRelease(messengerRelease, true);
                messengerRelease = null;
            }
            if (ConnectivityCallPolicy.isRegistration(name)) {
                logRegistrationResult(name, method.getReturnType() == void.class || result != null);
            }
            if ("getActiveNetwork".equals(name) || "getActiveNetworkForUid".equals(name)) {
                logNetworkSelection(name, result);
            }
            return result;
        } catch (InvocationTargetException failure) {
            if (messengerRegistration != null) ConnectivityMessengerRelay.abort(messengerRegistration);
            if (messengerRelease != null) ConnectivityMessengerRelay.finishRelease(messengerRelease, false);
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            logFailure(name, types, cause);
            throw cause;
        } catch (RuntimeException failure) {
            if (messengerRegistration != null) ConnectivityMessengerRelay.abort(messengerRegistration);
            if (messengerRelease != null) ConnectivityMessengerRelay.finishRelease(messengerRelease, false);
            logFailure(name, types, failure);
            throw failure;
        } catch (Throwable failure) {
            if (messengerRegistration != null) ConnectivityMessengerRelay.abort(messengerRegistration);
            if (messengerRelease != null) ConnectivityMessengerRelay.finishRelease(messengerRelease, false);
            throw failure;
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (ConnectivityRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Connectivity", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Connectivity transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    static void enforceGuestPermission(ConnectivityCallPolicy.PermissionRequirement requirement) {
        switch (requirement) {
            case UNSUPPORTED:
                throw new UnsupportedOperationException("Unsupported guest Connectivity signature");
            case ACCESS_NETWORK_STATE:
                GuestPermissionAccess.enforceCurrent(
                        "android.permission.ACCESS_NETWORK_STATE", Process.myPid());
                return;
            case CHANGE_NETWORK_STATE_OR_WRITE_SETTINGS:
                try {
                    GuestPermissionAccess.enforceCurrent(
                            "android.permission.CHANGE_NETWORK_STATE", Process.myPid());
                    return;
                } catch (SecurityException ignored) { }
                try {
                    GuestPermissionAccess.enforceCurrent(
                            "android.permission.WRITE_SETTINGS", Process.myPid());
                    return;
                } catch (SecurityException denied) {
                    throw new SecurityException(
                            "Guest requires CHANGE_NETWORK_STATE or granted WRITE_SETTINGS access",
                            denied);
                }
            case NONE:
            default:
                return;
        }
    }

    private static void enforcePendingIntentOwner(String method, String[] parameterTypes, Object[] args)
            throws RemoteException {
        int pendingIntentIndex = ConnectivityCallPolicy.pendingIntentIndex(method, parameterTypes);
        if (pendingIntentIndex < 0 || args == null || pendingIntentIndex >= args.length
                || !(args[pendingIntentIndex] instanceof android.app.PendingIntent)) {
            return;
        }
        android.os.Bundle request = new android.os.Bundle();
        request.putParcelable("pending", (android.app.PendingIntent) args[pendingIntentIndex]);
        android.os.Bundle response;
        try {
            response = NexBoxCore.getBActivityManager().getService()
                    .pendingIntentOperation("validate", request);
        } catch (SecurityException rejected) {
            ServiceContractDiagnostics.record("Connectivity", method, "rejected",
                    "pending_intent_not_owned_by_current_guest");
            throw rejected;
        }
        if (response == null) {
            throw new IllegalStateException("PendingIntent ownership validation returned no result");
        }
        if (!response.getBoolean("valid")) {
            ServiceContractDiagnostics.record("Connectivity", method, "rejected",
                    "pending_intent_not_owned_by_current_guest");
            throw new SecurityException("PendingIntent does not belong to the active guest");
        }
    }

    private static boolean isVpnAdapter(String name) {
        return "setVpnPackageAuthorization".equals(name) || "prepareVpn".equals(name)
                || "establishVpn".equals(name);
    }

    private static void logNetworkSelection(String method, Object result) {
        try {
            android.net.ConnectivityManager connectivity = NexBoxCore.getContext()
                    .getSystemService(android.net.ConnectivityManager.class);
            android.net.Network bound = connectivity.getBoundNetworkForProcess();
            Slog.d(TAG, "action=" + method + " selectedNetwork=" + result + " boundNetwork=" + bound
                    + " guest=" + BActivityThread.getAppPackageName()
                    + " virtualUser=" + BActivityThread.getUserId()
                    + " transportUid=" + NexBoxCore.getHostUid());
        } catch (Throwable ignored) {
            // Network diagnostics must not alter the query result.
        }
    }

    private static void logRegistrationResult(String method, boolean accepted) {
        try {
            if (accepted) Slog.d(TAG, "action=" + method + " requestAccepted=true");
            else Slog.w(TAG, "action=" + method + " requestAccepted=false reason=null_system_result");
        } catch (Throwable ignored) {
            // Diagnostics must never replace a real registration result.
        }
    }

    private static void logFailure(String method, String[] parameterTypes, Throwable failure) {
        // No URLs, SSIDs, IP addresses, callback payloads or request contents in diagnostics.
        try {
            Slog.w(TAG, "action=" + method + " signature=" + Arrays.toString(parameterTypes)
                    + " guest=" + BActivityThread.getAppPackageName()
                    + " virtualUser=" + BActivityThread.getUserId()
                    + " transportCaller=" + NexBoxCore.getHostPkg()
                    + " transportUid=" + NexBoxCore.getHostUid()
                    + " failed=" + failure.getClass().getSimpleName());
        } catch (Throwable ignored) {
            // Preserve the original Binder/permission exception even if logging is unavailable.
        }
    }
}
