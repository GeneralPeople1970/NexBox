package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class NetworkManagementCallPolicy {
    private NetworkManagementCallPolicy() { }

    static boolean isLocalCleartextReset(Method method, Object[] args, int appId, int virtualUid,
            int hostUid) {
        return method != null && "android.os.INetworkManagementService".equals(
                method.getDeclaringClass().getName())
                && "setUidCleartextNetworkPolicy".equals(method.getName())
                && isSupportedUidPolicyMutation(method) && args != null && args.length == 2
                && args[0] instanceof Integer && args[1] instanceof Integer
                && permitsLocalCleartextReset((Integer) args[0], (Integer) args[1], appId,
                        virtualUid, hostUid);
    }

    static boolean permitsLocalCleartextReset(int requestedUid, int policy, int appId,
            int virtualUid, int hostUid) {
        // StrictMode clears this kernel detector while loading WebView. Guest defaults
        // have no kernel policy; do not reset the shared host UID's real policy.
        return policy == 0 && appId > 0 && virtualUid > 0 && hostUid > 0
                && (requestedUid == appId || requestedUid == virtualUid || requestedUid == hostUid);
    }

    static boolean isUidPolicyMutationName(String methodName) {
        return "setUidCleartextNetworkPolicy".equals(methodName)
                || "setUidMeteredNetworkBlacklist".equals(methodName)
                || "setUidMeteredNetworkWhitelist".equals(methodName)
                || "setUidOnMeteredNetworkDenylist".equals(methodName)
                || "setUidOnMeteredNetworkAllowlist".equals(methodName);
    }

    static boolean shouldRejectGuestUidPolicyMutation(Method method, boolean guestProcess) {
        return guestProcess && method != null && isUidPolicyMutationName(method.getName());
    }

    static boolean shouldRejectGuestUidPolicyQuery(Method method, boolean guestProcess) {
        return guestProcess && method != null && "isNetworkRestricted".equals(method.getName());
    }

    static boolean isSupportedUidPolicyMutation(Method method) {
        if (method == null || method.getReturnType() != Void.TYPE) return false;
        Class<?>[] parameters = method.getParameterTypes();
        switch (method.getName()) {
            case "setUidCleartextNetworkPolicy":
                return parameters.length == 2
                        && parameters[0] == Integer.TYPE
                        && parameters[1] == Integer.TYPE;
            case "setUidMeteredNetworkBlacklist":
            case "setUidMeteredNetworkWhitelist":
            case "setUidOnMeteredNetworkDenylist":
            case "setUidOnMeteredNetworkAllowlist":
                return parameters.length == 2
                        && parameters[0] == Integer.TYPE
                        && parameters[1] == Boolean.TYPE;
            default:
                return false;
        }
    }

    static boolean isSupportedUidPolicyQuery(Method method) {
        return method != null
                && "isNetworkRestricted".equals(method.getName())
                && method.getReturnType() == Boolean.TYPE
                && method.getParameterTypes().length == 1
                && method.getParameterTypes()[0] == Integer.TYPE;
    }
}
