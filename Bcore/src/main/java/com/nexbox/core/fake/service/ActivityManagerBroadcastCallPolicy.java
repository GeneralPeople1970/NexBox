package com.nexbox.core.fake.service;

final class ActivityManagerBroadcastCallPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String APPLICATION_THREAD = "android.app.IApplicationThread";
    private static final String INTENT = "android.content.Intent";
    private static final String INTENT_RECEIVER = "android.content.IIntentReceiver";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String STRING_ARRAY = "[Ljava.lang.String;";

    private static final Descriptor BROADCAST_INTENT = new Descriptor(
            13, 0, -1, 1, 2, 3, 7, -1, -1, 8, 9, 10, 11, 12,
            false, false);
    private static final Descriptor BROADCAST_INTENT_WITH_FEATURE_API_31 = new Descriptor(
            15, 0, 1, 2, 3, 4, 8, 9, -1, 10, 11, 12, 13, 14,
            true, false);
    private static final Descriptor BROADCAST_INTENT_WITH_FEATURE_API_32_PLUS = new Descriptor(
            16, 0, 1, 2, 3, 4, 8, 9, 10, 11, 12, 13, 14, 15,
            true, true);

    private ActivityManagerBroadcastCallPolicy() {
    }

    static Descriptor resolve(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!ACTIVITY_MANAGER.equals(declaringClass) || !"int".equals(returnType)) return null;
        if ("broadcastIntent".equals(methodName)
                && matches(parameterTypes, APPLICATION_THREAD, INTENT, "java.lang.String",
                INTENT_RECEIVER, "int", "java.lang.String", BUNDLE, STRING_ARRAY, "int",
                BUNDLE, "boolean", "boolean", "int")) {
            return BROADCAST_INTENT;
        }
        if (!"broadcastIntentWithFeature".equals(methodName)) return null;
        if (matches(parameterTypes, APPLICATION_THREAD, "java.lang.String", INTENT,
                "java.lang.String", INTENT_RECEIVER, "int", "java.lang.String", BUNDLE,
                STRING_ARRAY, STRING_ARRAY, "int", BUNDLE, "boolean", "boolean", "int")) {
            return BROADCAST_INTENT_WITH_FEATURE_API_31;
        }
        if (matches(parameterTypes, APPLICATION_THREAD, "java.lang.String", INTENT,
                "java.lang.String", INTENT_RECEIVER, "int", "java.lang.String", BUNDLE,
                STRING_ARRAY, STRING_ARRAY, STRING_ARRAY, "int", BUNDLE, "boolean",
                "boolean", "int")) {
            return BROADCAST_INTENT_WITH_FEATURE_API_32_PLUS;
        }
        return null;
    }

    static boolean hasArguments(Descriptor descriptor, Class<?>[] parameterTypes, Object[] args) {
        if (descriptor == null || parameterTypes == null || args == null
                || parameterTypes.length != descriptor.parameterCount
                || args.length != descriptor.parameterCount) {
            return false;
        }
        for (int index = 0; index < descriptor.parameterCount; index++) {
            Class<?> parameterType = parameterTypes[index];
            Object argument = args[index];
            if (argument == null) {
                if (parameterType.isPrimitive()
                        || !descriptor.nullable(index)) {
                    return false;
                }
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

    static final class Descriptor {
        private final int parameterCount;
        private final int callerIndex;
        private final int callingFeatureIdIndex;
        private final int intentIndex;
        private final int resolvedTypeIndex;
        private final int resultReceiverIndex;
        private final int requiredPermissionsIndex;
        private final int excludedPermissionsIndex;
        private final int excludedPackagesIndex;
        private final int appOpIndex;
        private final int optionsIndex;
        private final int serializedIndex;
        private final int stickyIndex;
        private final int userIdIndex;
        private final boolean featureIdNullable;
        private final boolean excludedPackagesNullable;

        private Descriptor(int parameterCount, int callerIndex, int callingFeatureIdIndex,
                int intentIndex, int resolvedTypeIndex, int resultReceiverIndex,
                int requiredPermissionsIndex, int excludedPermissionsIndex,
                int excludedPackagesIndex, int appOpIndex, int optionsIndex,
                int serializedIndex, int stickyIndex, int userIdIndex,
                boolean featureIdNullable, boolean excludedPackagesNullable) {
            this.parameterCount = parameterCount;
            this.callerIndex = callerIndex;
            this.callingFeatureIdIndex = callingFeatureIdIndex;
            this.intentIndex = intentIndex;
            this.resolvedTypeIndex = resolvedTypeIndex;
            this.resultReceiverIndex = resultReceiverIndex;
            this.requiredPermissionsIndex = requiredPermissionsIndex;
            this.excludedPermissionsIndex = excludedPermissionsIndex;
            this.excludedPackagesIndex = excludedPackagesIndex;
            this.appOpIndex = appOpIndex;
            this.optionsIndex = optionsIndex;
            this.serializedIndex = serializedIndex;
            this.stickyIndex = stickyIndex;
            this.userIdIndex = userIdIndex;
            this.featureIdNullable = featureIdNullable;
            this.excludedPackagesNullable = excludedPackagesNullable;
        }

        int callerIndex() {
            return callerIndex;
        }

        int callingFeatureIdIndex() {
            return callingFeatureIdIndex;
        }

        int intentIndex() {
            return intentIndex;
        }

        int resolvedTypeIndex() {
            return resolvedTypeIndex;
        }

        int resultReceiverIndex() {
            return resultReceiverIndex;
        }

        int resultCodeIndex() { return resultReceiverIndex + 1; }

        int resultDataIndex() { return resultReceiverIndex + 2; }

        int resultExtrasIndex() { return resultReceiverIndex + 3; }

        int requiredPermissionsIndex() {
            return requiredPermissionsIndex;
        }

        int excludedPermissionsIndex() {
            return excludedPermissionsIndex;
        }

        int excludedPackagesIndex() {
            return excludedPackagesIndex;
        }

        int appOpIndex() {
            return appOpIndex;
        }

        int optionsIndex() {
            return optionsIndex;
        }

        int serializedIndex() {
            return serializedIndex;
        }

        int stickyIndex() {
            return stickyIndex;
        }

        int userIdIndex() {
            return userIdIndex;
        }

        private boolean nullable(int index) {
            if (index == callerIndex || index == intentIndex
                    || index == appOpIndex || index == serializedIndex
                    || index == stickyIndex || index == userIdIndex) {
                return false;
            }
            if (index == callingFeatureIdIndex) return featureIdNullable;
            if (index == excludedPackagesIndex) return excludedPackagesNullable;
            return true;
        }
    }
}
