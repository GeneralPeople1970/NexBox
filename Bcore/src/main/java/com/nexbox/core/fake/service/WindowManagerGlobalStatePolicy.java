package com.nexbox.core.fake.service;

final class WindowManagerGlobalStatePolicy {
    private static final String WINDOW_MANAGER = "android.view.IWindowManager";

    enum Decision {
        ALLOW,
        REJECT_GLOBAL_MUTATION,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private WindowManagerGlobalStatePolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isGlobalMutation(methodName)) return Decision.ALLOW;
        if (!WINDOW_MANAGER.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        switch (methodName) {
            case "setDisplayImePolicy":
                return matches(returnType, parameterTypes, "void", "int", "int")
                        ? Decision.REJECT_GLOBAL_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setShouldShowWithInsecureKeyguard":
                return matches(returnType, parameterTypes, "void", "int", "boolean")
                        ? Decision.REJECT_GLOBAL_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isGlobalMutation(String methodName) {
        return "setDisplayImePolicy".equals(methodName)
                || "setShouldShowWithInsecureKeyguard".equals(methodName);
    }

    static boolean hasArguments(String methodName, Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null || parameterTypes.length != args.length
                || args.length != 2 || parameterTypes[0] != int.class
                || !(args[0] instanceof Integer)) {
            return false;
        }
        if ("setDisplayImePolicy".equals(methodName)) {
            return parameterTypes[1] == int.class && args[1] instanceof Integer;
        }
        return "setShouldShowWithInsecureKeyguard".equals(methodName)
                && parameterTypes[1] == boolean.class && args[1] instanceof Boolean;
    }

    private static boolean matches(String returnType, String[] actual,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
