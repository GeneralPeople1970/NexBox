package com.nexbox.core.fake.service;

final class ActivityManagerReceiverCallPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String APPLICATION_THREAD = "android.app.IApplicationThread";
    private static final String INTENT_RECEIVER = "android.content.IIntentReceiver";
    private static final String INTENT_FILTER = "android.content.IntentFilter";
    private static final String STRING = "java.lang.String";

    private static final RegistrationLayout REGISTER_RECEIVER = new RegistrationLayout(
            1, -1, -1, 2, 3, 4, 5, 6);
    private static final RegistrationLayout REGISTER_RECEIVER_WITH_FEATURE =
            new RegistrationLayout(1, 2, 3, 4, 5, 6, 7, 8);

    private ActivityManagerReceiverCallPolicy() {
    }

    static RegistrationLayout resolveRegistration(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!ACTIVITY_MANAGER.equals(declaringClass)
                || !"android.content.Intent".equals(returnType)) {
            return null;
        }
        if ("registerReceiver".equals(methodName)
                && matches(parameterTypes, APPLICATION_THREAD, STRING, INTENT_RECEIVER,
                INTENT_FILTER, STRING, "int", "int")) {
            return REGISTER_RECEIVER;
        }
        if ("registerReceiverWithFeature".equals(methodName)
                && matches(parameterTypes, APPLICATION_THREAD, STRING, STRING, STRING,
                INTENT_RECEIVER, INTENT_FILTER, STRING, "int", "int")) {
            return REGISTER_RECEIVER_WITH_FEATURE;
        }
        return null;
    }

    static boolean supportsUnregisterReceiver(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                && "unregisterReceiver".equals(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, INTENT_RECEIVER);
    }

    static boolean hasRegistrationArguments(RegistrationLayout layout,
            Class<?>[] parameterTypes, Object[] args) {
        if (layout == null || parameterTypes == null || args == null
                || parameterTypes.length != layout.parameterCount()
                || args.length != layout.parameterCount()) {
            return false;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            Class<?> parameterType = parameterTypes[index];
            Object argument = args[index];
            if (argument == null) {
                if (parameterType.isPrimitive() || !layout.isNullable(index)) return false;
            } else if (parameterType == int.class) {
                if (!(argument instanceof Integer)) return false;
            } else if (!parameterType.isInstance(argument)) {
                return false;
            }
        }
        return true;
    }

    static boolean hasUnregisterArguments(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && args != null && parameterTypes.length == 1
                && args.length == 1 && !parameterTypes[0].isPrimitive()
                && INTENT_RECEIVER.equals(parameterTypes[0].getName())
                && parameterTypes[0].isInstance(args[0]);
    }

    static boolean matchesGuestPackage(String callerPackage, String guestPackage) {
        return callerPackage != null && guestPackage != null
                && guestPackage.equals(callerPackage);
    }

    static boolean matchesGuestUser(int requestedUser, int guestUser, int hostUser) {
        return requestedUser == guestUser || requestedUser == hostUser;
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }

    static final class RegistrationLayout {
        private final int callerPackage;
        private final int callingFeatureId;
        private final int receiverId;
        private final int receiver;
        private final int filter;
        private final int permission;
        private final int userId;
        private final int flags;

        private RegistrationLayout(int callerPackage, int callingFeatureId, int receiverId,
                int receiver, int filter, int permission, int userId, int flags) {
            this.callerPackage = callerPackage;
            this.callingFeatureId = callingFeatureId;
            this.receiverId = receiverId;
            this.receiver = receiver;
            this.filter = filter;
            this.permission = permission;
            this.userId = userId;
            this.flags = flags;
        }

        int callerPackageIndex() {
            return callerPackage;
        }

        int receiverIndex() {
            return receiver;
        }

        int filterIndex() {
            return filter;
        }

        int permissionIndex() {
            return permission;
        }

        int userIdIndex() {
            return userId;
        }

        int flagsIndex() {
            return flags;
        }

        int parameterCount() {
            return flags + 1;
        }

        private boolean isNullable(int index) {
            return index == callingFeatureId || index == receiverId || index == receiver || index == permission;
        }
    }
}
