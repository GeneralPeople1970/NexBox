package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class ForegroundServiceCallPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String APPLICATION_THREAD = "android.app.IApplicationThread";
    private static final String INTENT = "android.content.Intent";
    private static final String COMPONENT_NAME = "android.content.ComponentName";
    private static final String STRING = "java.lang.String";

    private ForegroundServiceCallPolicy() { }

    static int requireForegroundStartServiceIndex(Method method) {
        if (method == null) return -1;
        Class<?>[] parameters = method.getParameterTypes();
        String[] parameterNames = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            parameterNames[index] = parameters[index].getName();
        }
        Layout layout = resolveStartServiceLayout(method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(), parameterNames);
        return layout == null ? -1 : layout.foregroundIndex();
    }

    static int requireForegroundStartServiceIndex(String methodName, String returnType,
            String... parameterTypes) {
        Layout layout = resolveStartServiceLayout(ACTIVITY_MANAGER, methodName, returnType,
                parameterTypes);
        return layout == null ? -1 : layout.foregroundIndex();
    }

    static Layout resolveStartServiceLayout(Method method) {
        if (method == null) return null;
        Class<?>[] parameters = method.getParameterTypes();
        String[] parameterNames = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            parameterNames[index] = parameters[index].getName();
        }
        return resolveStartServiceLayout(method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(), parameterNames);
    }

    static Layout resolveStartServiceLayout(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!ACTIVITY_MANAGER.equals(declaringClass) || !"startService".equals(methodName)
                || !COMPONENT_NAME.equals(returnType)) {
            return null;
        }
        if (matches(parameterTypes, APPLICATION_THREAD, INTENT, STRING, "boolean", STRING, "int")) {
            return new Layout(parameterTypes.length, 3, 4, 5);
        }
        if (matches(parameterTypes, APPLICATION_THREAD, INTENT, STRING, "boolean", STRING,
                STRING, "int")) {
            return new Layout(parameterTypes.length, 3, 4, 6);
        }
        return null;
    }

    static boolean matchesGuestPackage(String callingPackage, String guestPackage) {
        return callingPackage != null && guestPackage != null
                && guestPackage.equals(callingPackage);
    }

    static boolean supportsSetForeground(String declaringClass, String methodName, String returnType,
            String... parameters) {
        return ACTIVITY_MANAGER.equals(declaringClass) && "setServiceForeground".equals(methodName)
                && "void".equals(returnType) && matches(parameters, COMPONENT_NAME, "android.os.IBinder",
                        "int", "android.app.Notification", "int", "int");
    }

    static boolean matchesGuestUser(int requested, int guestUser, int hostUser) {
        return requested == guestUser || requested == hostUser || requested == -2;
    }

    static boolean supportsGetForegroundType(String declaringClass, String methodName, String returnType,
            String... parameters) {
        return ACTIVITY_MANAGER.equals(declaringClass) && "getForegroundServiceType".equals(methodName)
                && "int".equals(returnType) && matches(parameters, COMPONENT_NAME, "android.os.IBinder");
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null) return false;
        if (actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }

    static final class Layout {
        private final int parameterCount;
        private final int foregroundIndex;
        private final int callingPackageIndex;
        private final int userIdIndex;

        private Layout(int parameterCount, int foregroundIndex, int callingPackageIndex,
                int userIdIndex) {
            this.parameterCount = parameterCount;
            this.foregroundIndex = foregroundIndex;
            this.callingPackageIndex = callingPackageIndex;
            this.userIdIndex = userIdIndex;
        }

        int foregroundIndex() {
            return foregroundIndex;
        }

        int callingPackageIndex() {
            return callingPackageIndex;
        }

        int userIdIndex() {
            return userIdIndex;
        }

        boolean hasArguments(Class<?>[] parameterTypes, Object[] args) {
            if (parameterTypes == null || args == null || parameterTypes.length != parameterCount
                    || args.length != parameterCount) {
                return false;
            }
            for (int index = 0; index < parameterCount; index++) {
                Class<?> parameterType = parameterTypes[index];
                Object argument = args[index];
                if (argument == null) {
                    if (parameterType.isPrimitive() || !nullable(index)) return false;
                } else if (parameterType == boolean.class) {
                    if (!(argument instanceof Boolean)) return false;
                } else if (parameterType == int.class) {
                    if (!(argument instanceof Integer)) return false;
                } else if (!parameterType.isInstance(argument)) {
                    return false;
                }
            }
            return true;
        }

        private boolean nullable(int index) {
            return index == 2 || parameterCount == 7 && index == 5;
        }
    }
}
