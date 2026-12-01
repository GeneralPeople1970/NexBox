package com.nexbox.core.fake.service;

import android.os.IBinder;

import java.util.Arrays;

final class ActivityManagerServiceConnectionCallPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String SERVICE_CONNECTION = "android.app.IServiceConnection";
    private static final String BINDER = "android.os.IBinder";
    private static final String INTENT = "android.content.Intent";

    private ActivityManagerServiceConnectionCallPolicy() {
    }

    static boolean supportsUnbind(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "unbindService".equals(methodName)
                && "boolean".equals(returnType)
                && matches(parameterTypes, SERVICE_CONNECTION);
    }

    static boolean supportsUpdateServiceGroup(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "updateServiceGroup".equals(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, SERVICE_CONNECTION, "int", "int");
    }

    static boolean supportsPublishService(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "publishService".equals(methodName)
                && "void".equals(returnType)
                && (matches(parameterTypes, BINDER, INTENT, BINDER)
                        || matches(parameterTypes, BINDER, BINDER, BINDER));
    }

    static boolean hasServiceConnectionArgument(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && args != null && parameterTypes.length == 1
                && args.length == 1 && SERVICE_CONNECTION.equals(parameterTypes[0].getName())
                && args[0] != null && parameterTypes[0].isInstance(args[0]);
    }

    static boolean hasUpdateServiceGroupArguments(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && args != null && parameterTypes.length == 3
                && args.length == 3 && SERVICE_CONNECTION.equals(parameterTypes[0].getName())
                && parameterTypes[1] == int.class && parameterTypes[2] == int.class
                && args[0] != null && parameterTypes[0].isInstance(args[0])
                && args[1] instanceof Integer && args[2] instanceof Integer;
    }

    static boolean isLocalConnection(IBinder binder, Object connection) {
        return binder != null && connection != null
                && binder.queryLocalInterface(SERVICE_CONNECTION) == connection;
    }

    private static boolean matches(String[] actual, String... expected) {
        return Arrays.equals(actual, expected);
    }
}
