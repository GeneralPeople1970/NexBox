package com.nexbox.core.fake.service;

final class SensorPrivacyCallPolicy {
    private static final String SENSOR_PRIVACY_MANAGER =
            "android.hardware.ISensorPrivacyManager";

    enum Decision {
        ALLOW,
        REJECT_GLOBAL_MUTATION,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private SensorPrivacyCallPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!"setSensorPrivacy".equals(methodName)) return Decision.ALLOW;
        if (!SENSOR_PRIVACY_MANAGER.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if ("void".equals(returnType) && parameterTypes != null
                && parameterTypes.length == 1 && "boolean".equals(parameterTypes[0])) {
            return Decision.REJECT_GLOBAL_MUTATION;
        }
        return Decision.REJECT_UNSUPPORTED_SIGNATURE;
    }
}
