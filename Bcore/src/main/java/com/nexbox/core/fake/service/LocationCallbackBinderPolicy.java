package com.nexbox.core.fake.service;

import java.util.Arrays;

final class LocationCallbackBinderPolicy {
    enum Decision {
        NOT_APPLICABLE,
        ALLOW,
        REJECT_REMOTE,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    static final String DESCRIPTOR = "android.location.ILocationCallback";

    private static final String[] GET_CURRENT_LOCATION = {
            "java.lang.String",
            "android.location.LocationRequest",
            DESCRIPTOR,
            "java.lang.String",
            "java.lang.String",
            "java.lang.String"
    };

    private LocationCallbackBinderPolicy() { }

    static Decision evaluate(String method, String[] parameterTypes, Object[] args,
            boolean callbackIsLocal) {
        int callbackIndex = callbackIndex(method, parameterTypes);
        if (callbackIndex >= 0) {
            if (args == null || args.length != parameterTypes.length) {
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
            }
            if (args[callbackIndex] == null || callbackIsLocal) return Decision.ALLOW;
            return Decision.REJECT_REMOTE;
        }
        if ("getCurrentLocation".equals(method)
                && containsLocationCallbackParameter(parameterTypes)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return Decision.NOT_APPLICABLE;
    }

    static int callbackIndex(String method, String[] parameterTypes) {
        if ("getCurrentLocation".equals(method)
                && Arrays.equals(parameterTypes, GET_CURRENT_LOCATION)) return 2;
        return -1;
    }

    private static boolean containsLocationCallbackParameter(String[] parameterTypes) {
        if (parameterTypes == null) return false;
        for (String parameterType : parameterTypes) {
            if (DESCRIPTOR.equals(parameterType)) return true;
        }
        return false;
    }
}
