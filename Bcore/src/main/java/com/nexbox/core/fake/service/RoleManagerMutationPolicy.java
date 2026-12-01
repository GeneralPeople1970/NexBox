package com.nexbox.core.fake.service;

final class RoleManagerMutationPolicy {
    private static final String ROLE_MANAGER = "android.app.role.IRoleManager";
    private static final String REMOTE_CALLBACK = "android.os.RemoteCallback";

    enum Decision {
        ALLOW,
        LOCAL_NULL,
        REJECT_MUTATION,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private RoleManagerMutationPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (isHostRoleHolderReadName(methodName)) {
            if (!ROLE_MANAGER.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
            return matches(returnType, parameterTypes, "java.lang.String", "int")
                    ? Decision.LOCAL_NULL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (!isRoleMutationName(methodName)) return Decision.ALLOW;
        if (!ROLE_MANAGER.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "addRoleHolderAsUser":
            case "removeRoleHolderAsUser":
            case "setDefaultApplicationAsUser":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "java.lang.String", "int", "int", REMOTE_CALLBACK)
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "clearRoleHoldersAsUser":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "int", REMOTE_CALLBACK)
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isRoleMutationName(String methodName) {
        return "addRoleHolderAsUser".equals(methodName)
                || "removeRoleHolderAsUser".equals(methodName)
                || "clearRoleHoldersAsUser".equals(methodName)
                || "setDefaultApplicationAsUser".equals(methodName);
    }

    static boolean isHostRoleHolderReadName(String methodName) {
        return "getBrowserRoleHolder".equals(methodName)
                || "getSmsRoleHolder".equals(methodName);
    }

    static boolean hasArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null || parameterTypes.length != args.length) {
            return false;
        }
        if (args.length == 5) {
            return parameterTypes[0] == String.class && args[0] instanceof String
                    && !((String) args[0]).isEmpty()
                    && parameterTypes[1] == String.class
                    && (args[1] == null || args[1] instanceof String)
                    && parameterTypes[2] == int.class && args[2] instanceof Integer
                    && parameterTypes[3] == int.class && args[3] instanceof Integer
                    && REMOTE_CALLBACK.equals(parameterTypes[4].getName())
                    && args[4] != null;
        }
        return args.length == 4 && parameterTypes[0] == String.class
                && args[0] instanceof String && !((String) args[0]).isEmpty()
                && parameterTypes[1] == int.class && args[1] instanceof Integer
                && parameterTypes[2] == int.class && args[2] instanceof Integer
                && REMOTE_CALLBACK.equals(parameterTypes[3].getName())
                && args[3] != null;
    }

    private static boolean matches(String returnType, String[] actual,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < expectedParameterTypes.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
