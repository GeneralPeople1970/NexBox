package com.nexbox.core.fake.service;

import android.os.IInterface;
import android.os.RemoteException;

import java.lang.reflect.Method;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;

final class MediaRouterCallPolicy {
    private static final String ROUTER_CLIENT = "android.media.IMediaRouterClient";
    private static final String ROUTER2 = "android.media.IMediaRouter2";

    private MediaRouterCallPolicy() { }

    static void rewriteRegistrationCaller(Method method, Object[] arguments) {
        if (method == null || method.getReturnType() != void.class) {
            reject(method, "unsupported_registration_signature");
        }
        Class<?>[] types = method.getParameterTypes();
        int packageIndex;
        String callbackType;
        if ("registerClientAsUser".equals(method.getName())
                && types.length == 3 && ROUTER_CLIENT.equals(types[0].getName())
                && types[1] == String.class && types[2] == int.class) {
            packageIndex = 1;
            callbackType = ROUTER_CLIENT;
        } else if ("registerRouter2".equals(method.getName())
                && types.length == 2 && ROUTER2.equals(types[0].getName())
                && types[1] == String.class) {
            packageIndex = 1;
            callbackType = ROUTER2;
        } else {
            reject(method, "unsupported_registration_signature");
            return;
        }
        if (arguments == null || arguments.length != types.length
                || packageIndex >= arguments.length
                || !(arguments[packageIndex] instanceof String)
                || !(arguments[0] instanceof IInterface)) {
            reject(method, "invalid_registration_arguments");
        }
        if ("registerClientAsUser".equals(method.getName())) {
            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId < 0) {
                reject(method, "host_user_unavailable");
            }
            if (!(arguments[2] instanceof Integer)
                    || (Integer) arguments[2] != hostUserId) {
                reject(method, "user_not_owned_by_host_process");
            }
        }
        IInterface callback = (IInterface) arguments[0];
        if (!callbackType.equals(types[0].getName())
                || !isLocalCallback(callback, callbackType)) {
            reject(method, "callback_not_local");
        }
        String guestPackage = BActivityThread.getAppPackageName();
        String requestedPackage = (String) arguments[packageIndex];
        String hostPackage = NexBoxCore.getHostPkg();
        if (guestPackage == null || guestPackage.isEmpty()
                || !guestPackage.equals(requestedPackage)) {
            reject(method, "package_not_owned_by_current_guest");
        }
        if (hostPackage == null || hostPackage.isEmpty()) {
            reject(method, "host_identity_unavailable");
        }
        arguments[packageIndex] = hostPackage;
    }

    static void validateCallbackRemoval(Method method, Object[] arguments) {
        if (method == null || method.getReturnType() != void.class || arguments == null
                || arguments.length != 1 || method.getParameterTypes().length != 1
                || !(arguments[0] instanceof IInterface)) {
            reject(method, "unsupported_removal_signature");
        }
        String callbackType;
        if ("unregisterClient".equals(method.getName())
                && ROUTER_CLIENT.equals(method.getParameterTypes()[0].getName())) {
            callbackType = ROUTER_CLIENT;
        } else if ("unregisterRouter2".equals(method.getName())
                && ROUTER2.equals(method.getParameterTypes()[0].getName())) {
            callbackType = ROUTER2;
        } else {
            reject(method, "unsupported_removal_signature");
            return;
        }
        IInterface callback = (IInterface) arguments[0];
        if (!isLocalCallback(callback, callbackType)) {
            reject(method, "callback_not_local");
        }
    }

    private static boolean isLocalCallback(IInterface callback, String descriptor) {
        try {
            android.os.IBinder binder = callback.asBinder();
            return binder != null && binder.isBinderAlive()
                    && descriptor.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(descriptor) == callback;
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    private static void reject(Method method, String reason) {
        ServiceContractDiagnostics.record(
                "MediaRouter", method == null ? "registration" : method.getName(),
                "rejected", reason);
        throw new SecurityException("Unsupported guest MediaRouter registration");
    }
}
