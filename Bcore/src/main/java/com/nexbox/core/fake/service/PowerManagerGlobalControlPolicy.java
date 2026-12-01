package com.nexbox.core.fake.service;

final class PowerManagerGlobalControlPolicy {
    private static final String POWER_MANAGER = "android.os.IPowerManager";

    enum Decision {
        ALLOW,
        REJECT_GLOBAL_CONTROL,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private PowerManagerGlobalControlPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isGlobalControlMethod(methodName)) return Decision.ALLOW;
        if (!POWER_MANAGER.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        switch (methodName) {
            case "userActivity":
                return matches(returnType, parameterTypes, "void", "int", "long", "int", "int")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "goToSleep":
                return matches(returnType, parameterTypes, "void", "long", "int", "int")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "goToSleepWithDisplayId":
                return matches(returnType, parameterTypes, "void",
                        "int", "long", "int", "int")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "wakeUp":
                return matches(returnType, parameterTypes, "void", "long", "int",
                        "java.lang.String", "java.lang.String")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "wakeUpWithDisplayId":
                return matches(returnType, parameterTypes, "void", "long", "int",
                        "java.lang.String", "java.lang.String", "int")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "nap":
                return matches(returnType, parameterTypes, "void", "long")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "reboot":
                return matches(returnType, parameterTypes, "void",
                        "boolean", "java.lang.String", "boolean")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "rebootSafeMode":
                return matches(returnType, parameterTypes, "void", "boolean", "boolean")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "shutdown":
                return matches(returnType, parameterTypes, "void",
                        "boolean", "java.lang.String", "boolean")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "boostScreenBrightness":
                return matches(returnType, parameterTypes, "void", "long")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setPowerSaveModeEnabled":
                return matches(returnType, parameterTypes, "boolean", "boolean")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "forceSuspend":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.REJECT_GLOBAL_CONTROL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isGlobalControlMethod(String methodName) {
        switch (methodName) {
            case "userActivity":
            case "goToSleep":
            case "goToSleepWithDisplayId":
            case "wakeUp":
            case "wakeUpWithDisplayId":
            case "nap":
            case "reboot":
            case "rebootSafeMode":
            case "shutdown":
            case "boostScreenBrightness":
            case "setPowerSaveModeEnabled":
            case "forceSuspend":
                return true;
            default:
                return false;
        }
    }

    static boolean hasArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null || parameterTypes.length != args.length) {
            return false;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            Class<?> type = parameterTypes[index];
            Object value = args[index];
            if (type == boolean.class && !(value instanceof Boolean)
                    || type == int.class && !(value instanceof Integer)
                    || type == long.class && !(value instanceof Long)
                    || type == String.class && value != null && !(value instanceof String)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(actualReturnType) || actualParameterTypes == null
                || actualParameterTypes.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < expectedParameterTypes.length; index++) {
            if (!expectedParameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
