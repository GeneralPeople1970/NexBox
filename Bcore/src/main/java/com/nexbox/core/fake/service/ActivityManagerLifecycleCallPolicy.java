package com.nexbox.core.fake.service;

final class ActivityManagerLifecycleCallPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String ACTIVITY_TASK_MANAGER = "android.app.IActivityTaskManager";
    private static final String ACTIVITY_CLIENT_CONTROLLER =
            "android.app.IActivityClientController";
    private static final String IBINDER = "android.os.IBinder";
    private static final String INTENT = "android.content.Intent";

    private ActivityManagerLifecycleCallPolicy() {
    }

    static boolean supportsActivityResumedSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!"activityResumed".equals(methodName) || !"void".equals(returnType)) return false;
        if (isLegacyActivityManagerInterface(declaringClass)) {
            return matches(parameterTypes, IBINDER);
        }
        return ACTIVITY_CLIENT_CONTROLLER.equals(declaringClass)
                && matches(parameterTypes, IBINDER, "boolean");
    }

    static boolean supportsActivityDestroyedSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return (isLegacyActivityManagerInterface(declaringClass)
                || ACTIVITY_CLIENT_CONTROLLER.equals(declaringClass))
                && "activityDestroyed".equals(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, IBINDER);
    }

    static boolean supportsFinishActivitySignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return (isLegacyActivityManagerInterface(declaringClass)
                || ACTIVITY_CLIENT_CONTROLLER.equals(declaringClass))
                && "finishActivity".equals(methodName)
                && "boolean".equals(returnType)
                && matches(parameterTypes, IBINDER, "int", INTENT, "int");
    }

    private static boolean isLegacyActivityManagerInterface(String declaringClass) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                || ACTIVITY_TASK_MANAGER.equals(declaringClass);
    }

    static boolean hasActivityResumedArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null) return false;
        if (parameterTypes.length == 1) {
            return matchesArgumentSlots(parameterTypes, args, false);
        }
        return parameterTypes.length == 2 && parameterTypes[1] == boolean.class
                && matchesArgumentSlots(parameterTypes, args, false, false);
    }

    static boolean hasActivityDestroyedArguments(Class<?>[] parameterTypes, Object[] args) {
        return matchesArgumentSlots(parameterTypes, args, false);
    }

    static boolean hasFinishActivityArguments(Class<?>[] parameterTypes, Object[] args) {
        return matchesArgumentSlots(parameterTypes, args, false, false, true, false);
    }

    static boolean supportsStopServiceSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "stopService".equals(methodName)
                && "int".equals(returnType)
                && matches(parameterTypes, "android.app.IApplicationThread",
                "android.content.Intent", "java.lang.String", "int");
    }

    static boolean supportsStopServiceTokenSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "stopServiceToken".equals(methodName)
                && "boolean".equals(returnType)
                && matches(parameterTypes, "android.content.ComponentName", "android.os.IBinder",
                "int");
    }

    static boolean supportsFinishReceiverSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "finishReceiver".equals(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, "android.os.IBinder", "int", "java.lang.String",
                "android.os.Bundle", "boolean", "int");
    }

    static boolean hasStopServiceArguments(Class<?>[] parameterTypes, Object[] args) {
        return matchesArgumentSlots(parameterTypes, args, false, false, true, false);
    }

    static boolean hasStopServiceTokenArguments(Class<?>[] parameterTypes, Object[] args) {
        return matchesArgumentSlots(parameterTypes, args, false, false, false);
    }

    static boolean hasFinishReceiverArguments(Class<?>[] parameterTypes, Object[] args) {
        return matchesArgumentSlots(parameterTypes, args, false, false, true, true, false, false);
    }

    static boolean rejectUnownedGuestFinishReceiver(boolean guestProcess, boolean ownedToken) {
        return guestProcess && !ownedToken;
    }

    private static boolean matchesArgumentSlots(Class<?>[] parameterTypes, Object[] args,
            boolean... nullableSlots) {
        if (parameterTypes == null || args == null || parameterTypes.length != nullableSlots.length
                || args.length != nullableSlots.length) {
            return false;
        }
        for (int index = 0; index < nullableSlots.length; index++) {
            Class<?> parameterType = parameterTypes[index];
            Object argument = args[index];
            if (argument == null) {
                if (!nullableSlots[index] || parameterType.isPrimitive()) return false;
            } else if (parameterType == int.class) {
                if (!(argument instanceof Integer)) return false;
            } else if (parameterType == boolean.class) {
                if (!(argument instanceof Boolean)) return false;
            } else if (!parameterType.isInstance(argument)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
