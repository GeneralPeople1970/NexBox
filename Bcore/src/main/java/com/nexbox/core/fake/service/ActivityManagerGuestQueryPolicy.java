package com.nexbox.core.fake.service;

final class ActivityManagerGuestQueryPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";

    private ActivityManagerGuestQueryPolicy() { }

    static boolean supportsMyMemoryStateSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return "android.app.IActivityManager".equals(declaringClass)
                && "getMyMemoryState".equals(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, "android.app.ActivityManager$RunningAppProcessInfo");
    }

    static boolean supportsBackgroundRestrictionSignature(String declaringClass,
            String methodName, String returnType, String... parameterTypes) {
        return "android.app.IActivityManager".equals(declaringClass)
                && "isBackgroundRestricted".equals(methodName)
                && "boolean".equals(returnType)
                && matches(parameterTypes, "java.lang.String");
    }

    static boolean supportsUidProcessStateSignature(String methodName, String returnType,
            String... parameterTypes) {
        return "getUidProcessState".equals(methodName)
                && "int".equals(returnType)
                && matches(parameterTypes, "int", "java.lang.String");
    }

    static boolean matchesUidProcessStateSubject(int requestedUid, String requestedPackage,
            int guestUid, String guestPackage) {
        return requestedUid == guestUid && guestPackage != null && guestPackage.equals(requestedPackage);
    }

    static boolean hasCurrentGuestGeneration(long expectedGeneration, long liveGeneration) {
        return expectedGeneration > 0L && expectedGeneration == liveGeneration;
    }

    static boolean supportsCurrentUserSignature(String methodName, String returnType,
            String... parameterTypes) {
        if (parameterTypes == null || parameterTypes.length != 0) return false;
        if ("getCurrentUserId".equals(methodName)) return "int".equals(returnType);
        return "getCurrentUser".equals(methodName)
                && "android.content.pm.UserInfo".equals(returnType);
    }

    static boolean supportsRunningAppProcessesSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "getRunningAppProcesses".equals(methodName)
                && "java.util.List".equals(returnType)
                && matches(parameterTypes);
    }

    static boolean supportsRunningServicesSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "getServices".equals(methodName)
                && "java.util.List".equals(returnType)
                && matches(parameterTypes, "int", "int");
    }

    static boolean hasRunningServicesArguments(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && args != null && parameterTypes.length == 2
                && args.length == 2 && parameterTypes[0] == int.class
                && parameterTypes[1] == int.class && args[0] instanceof Integer
                && args[1] instanceof Integer && ((Integer) args[1]) == 0;
    }

    static boolean supportsPeekServiceSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "peekService".equals(methodName)
                && "android.os.IBinder".equals(returnType)
                && matches(parameterTypes, "android.content.Intent", "java.lang.String",
                "java.lang.String");
    }

    static boolean hasPeekServiceArguments(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && args != null && parameterTypes.length == 3
                && args.length == 3
                && "android.content.Intent".equals(parameterTypes[0].getName())
                && "java.lang.String".equals(parameterTypes[1].getName())
                && "java.lang.String".equals(parameterTypes[2].getName())
                && args[0] instanceof android.content.Intent
                && (args[1] == null || args[1] instanceof String)
                && args[2] instanceof String
                && !((String) args[2]).isEmpty();
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
