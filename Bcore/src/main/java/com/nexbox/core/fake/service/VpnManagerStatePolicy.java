package com.nexbox.core.fake.service;

final class VpnManagerStatePolicy {
    private static final String SERVICE = "android.net.IVpnManager";

    enum Decision {
        ALLOW,
        EMPTY_STRINGS,
        NULL_VALUE,
        FALSE_VALUE,
        REJECT_MUTATION,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private VpnManagerStatePolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isSensitiveMethodName(methodName)) return Decision.ALLOW;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "getVpnConfig":
                return matches(returnType, parameterTypes, "com.android.internal.net.VpnConfig",
                        "int") ? Decision.NULL_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getLegacyVpnInfo":
                return matches(returnType, parameterTypes,
                        "com.android.internal.net.LegacyVpnInfo", "int")
                        ? Decision.NULL_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAlwaysOnVpnPackage":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Decision.NULL_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isVpnLockdownEnabled":
            case "isAlwaysOnVpnPackageSupported":
                return matches(returnType, parameterTypes, "boolean",
                        methodName.equals("isVpnLockdownEnabled")
                                ? new String[]{"int"}
                                : new String[]{"int", "java.lang.String"})
                        ? Decision.FALSE_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getVpnLockdownAllowlist":
                return matches(returnType, parameterTypes, "java.util.List", "int")
                        ? Decision.NULL_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAppExclusionList":
                return matches(returnType, parameterTypes, "java.util.List", "int",
                        "java.lang.String") ? Decision.NULL_VALUE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getFromVpnProfileStore":
                return matches(returnType, parameterTypes, "[B", "java.lang.String")
                        ? Decision.NULL_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "listFromVpnProfileStore":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;",
                        "java.lang.String") ? Decision.EMPTY_STRINGS
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "putIntoVpnProfileStore":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String", "[B")
                        ? Decision.FALSE_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeFromVpnProfileStore":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.FALSE_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setAlwaysOnVpnPackage":
                return matches(returnType, parameterTypes, "boolean", "int", "java.lang.String",
                        "boolean", "java.util.List") ? Decision.FALSE_VALUE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setAppExclusionList":
                return matches(returnType, parameterTypes, "boolean", "int",
                        "java.lang.String", "java.util.List")
                        ? Decision.FALSE_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startLegacyVpn":
                return matches(returnType, parameterTypes, "void",
                        "com.android.internal.net.VpnProfile")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "factoryReset":
                return matches(returnType, parameterTypes, "void")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "updateLockdownVpn":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.FALSE_VALUE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isSensitiveMethodName(String methodName) {
        switch (methodName) {
            case "getVpnConfig":
            case "getLegacyVpnInfo":
            case "getAlwaysOnVpnPackage":
            case "isVpnLockdownEnabled":
            case "isAlwaysOnVpnPackageSupported":
            case "getVpnLockdownAllowlist":
            case "getAppExclusionList":
            case "getFromVpnProfileStore":
            case "listFromVpnProfileStore":
            case "putIntoVpnProfileStore":
            case "removeFromVpnProfileStore":
            case "setAlwaysOnVpnPackage":
            case "setAppExclusionList":
            case "startLegacyVpn":
            case "factoryReset":
            case "updateLockdownVpn":
                return true;
            default:
                return false;
        }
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
