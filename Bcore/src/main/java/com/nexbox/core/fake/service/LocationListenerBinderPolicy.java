package com.nexbox.core.fake.service;

import java.util.Arrays;

final class LocationListenerBinderPolicy {
    enum Decision {
        NOT_APPLICABLE,
        ALLOW,
        REJECT_REMOTE,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    static final String DESCRIPTOR = "android.location.ILocationListener";

    private static final String STRING = "java.lang.String";
    private static final String LOCATION_REQUEST = "android.location.LocationRequest";
    private static final String[] REGISTER_LOCATION_LISTENER = {
            STRING,
            LOCATION_REQUEST,
            DESCRIPTOR,
            STRING,
            STRING,
            STRING
    };
    private static final String[] UNREGISTER_LOCATION_LISTENER = {DESCRIPTOR};

    private LocationListenerBinderPolicy() { }

    static Decision evaluate(String method, String[] parameterTypes, Object[] args,
            boolean listenerIsLocal) {
        int listenerIndex = listenerIndex(method, parameterTypes);
        if (listenerIndex >= 0) {
            if (args == null || args.length != parameterTypes.length) {
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
            }
            if (args[listenerIndex] == null || listenerIsLocal) return Decision.ALLOW;
            return Decision.REJECT_REMOTE;
        }
        if (isListenerMethod(method) && hasLocationListenerParameter(parameterTypes)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return Decision.NOT_APPLICABLE;
    }

    static int listenerIndex(String method, String[] parameterTypes) {
        if ("registerLocationListener".equals(method)
                && Arrays.equals(parameterTypes, REGISTER_LOCATION_LISTENER)) return 2;
        if ("unregisterLocationListener".equals(method)
                && Arrays.equals(parameterTypes, UNREGISTER_LOCATION_LISTENER)) return 0;
        return -1;
    }

    static boolean hasLocationListenerParameter(String[] parameterTypes) {
        if (parameterTypes == null) return false;
        for (String parameterType : parameterTypes) {
            if (DESCRIPTOR.equals(parameterType)) return true;
        }
        return false;
    }

    private static boolean isListenerMethod(String method) {
        return "registerLocationListener".equals(method)
                || "unregisterLocationListener".equals(method)
                || "requestLocationUpdates".equals(method)
                || "removeUpdates".equals(method);
    }
}
