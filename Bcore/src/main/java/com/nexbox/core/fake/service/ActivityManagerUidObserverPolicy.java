package com.nexbox.core.fake.service;

import java.util.Arrays;

final class ActivityManagerUidObserverPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String UID_OBSERVER = "android.app.IUidObserver";
    private static final String IBINDER = "android.os.IBinder";
    private static final String STRING = "java.lang.String";

    private ActivityManagerUidObserverPolicy() {
    }

    static boolean isUidObserverMethod(String methodName) {
        return "registerUidObserver".equals(methodName)
                || "registerUidObserverForUids".equals(methodName)
                || "addUidToObserver".equals(methodName)
                || "removeUidFromObserver".equals(methodName)
                || "isUidActive".equals(methodName)
                || "unregisterUidObserver".equals(methodName);
    }

    static boolean supportsGuestCall(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!ACTIVITY_MANAGER.equals(declaringClass) || parameterTypes == null) return false;
        switch (methodName) {
            case "registerUidObserver":
                return "void".equals(returnType)
                        && matches(parameterTypes, UID_OBSERVER, "int", "int", STRING);
            case "registerUidObserverForUids":
                return IBINDER.equals(returnType)
                        && matches(parameterTypes, UID_OBSERVER, "int", "int", STRING, "[I");
            case "addUidToObserver":
            case "removeUidFromObserver":
                return "void".equals(returnType)
                        && matches(parameterTypes, IBINDER, STRING, "int");
            case "isUidActive":
                return "boolean".equals(returnType)
                        && matches(parameterTypes, "int", STRING);
            case "unregisterUidObserver":
                return "void".equals(returnType) && matches(parameterTypes, UID_OBSERVER);
            default:
                return false;
        }
    }

    private static boolean matches(String[] actual, String... expected) {
        return Arrays.equals(actual, expected);
    }
}
