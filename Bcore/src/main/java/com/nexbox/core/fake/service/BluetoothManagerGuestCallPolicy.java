package com.nexbox.core.fake.service;

final class BluetoothManagerGuestCallPolicy {
    static final String DESCRIPTOR = "android.bluetooth.IBluetoothManager";
    private static final String ATTRIBUTION_SOURCE = "android.content.AttributionSource";
    private static final String BINDER = "android.os.IBinder";
    private static final String MANAGER_CALLBACK =
            "android.bluetooth.IBluetoothManagerCallback";

    enum Decision {
        FORWARD_LOCAL_CALLBACK,
        FORWARD_INTERFACE_METADATA,
        LOCAL_FALSE,
        LOCAL_OFF,
        LOCAL_DISABLED,
        LOCAL_NULL,
        REJECT_MUTATION,
        REJECT_UNSUPPORTED
    }

    private BluetoothManagerGuestCallPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!DESCRIPTOR.equals(declaringClass) || methodName == null) {
            return Decision.REJECT_UNSUPPORTED;
        }
        switch (methodName) {
            case "asBinder":
                return matches(returnType, parameterTypes, BINDER)
                        ? Decision.FORWARD_INTERFACE_METADATA
                        : Decision.REJECT_UNSUPPORTED;
            case "getInterfaceVersion":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.FORWARD_INTERFACE_METADATA
                        : Decision.REJECT_UNSUPPORTED;
            case "getInterfaceHash":
                return matches(returnType, parameterTypes, "java.lang.String")
                        ? Decision.FORWARD_INTERFACE_METADATA
                        : Decision.REJECT_UNSUPPORTED;
            case "registerAdapter":
                return matches(returnType, parameterTypes, BINDER, MANAGER_CALLBACK)
                        ? Decision.FORWARD_LOCAL_CALLBACK
                        : Decision.REJECT_UNSUPPORTED;
            case "unregisterAdapter":
                return matches(returnType, parameterTypes, "void", MANAGER_CALLBACK)
                        ? Decision.FORWARD_LOCAL_CALLBACK
                        : Decision.REJECT_UNSUPPORTED;
            case "getState":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.LOCAL_OFF : Decision.REJECT_UNSUPPORTED;
            case "isBleScanAvailable":
            case "isAutoOnSupported":
            case "isAutoOnEnabled":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED;
            case "getBtHciSnoopLogMode":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.LOCAL_DISABLED : Decision.REJECT_UNSUPPORTED;
            case "getAddress":
            case "getName":
                return matches(returnType, parameterTypes, "java.lang.String",
                        ATTRIBUTION_SOURCE)
                        ? Decision.LOCAL_NULL : Decision.REJECT_UNSUPPORTED;
            case "enable":
            case "enableNoAutoConnect":
            case "enableBle":
                return matchesEnable(methodName, returnType, parameterTypes)
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED;
            case "disable":
                return matches(returnType, parameterTypes, "boolean", ATTRIBUTION_SOURCE,
                        "boolean")
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED;
            case "disableBle":
                return matches(returnType, parameterTypes, "boolean", ATTRIBUTION_SOURCE, BINDER)
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED;
            case "factoryReset":
                return matches(returnType, parameterTypes, "boolean", ATTRIBUTION_SOURCE)
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED;
            case "setName":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        ATTRIBUTION_SOURCE)
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED;
            case "setBtHciSnoopLogMode":
                return matches(returnType, parameterTypes, "void", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED;
            case "setAutoOnEnabled":
                return matches(returnType, parameterTypes, "void", "boolean")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED;
            default:
                return Decision.REJECT_UNSUPPORTED;
        }
    }

    static boolean isKnownHighRiskMethodName(String methodName) {
        if (methodName == null) return false;
        switch (methodName) {
            case "enable":
            case "disable":
            case "enableBle":
            case "disableBle":
            case "enableNoAutoConnect":
            case "getState":
            case "isBleScanAvailable":
            case "getAddress":
            case "getName":
            case "setName":
            case "factoryReset":
            case "getBtHciSnoopLogMode":
            case "setBtHciSnoopLogMode":
            case "isAutoOnSupported":
            case "isAutoOnEnabled":
            case "setAutoOnEnabled":
                return true;
            default:
                return methodName.toLowerCase(java.util.Locale.ROOT).contains("bluetooth")
                        || methodName.toLowerCase(java.util.Locale.ROOT).contains("adapter")
                        || methodName.toLowerCase(java.util.Locale.ROOT).contains("snoop")
                        || methodName.toLowerCase(java.util.Locale.ROOT).contains("auto");
        }
    }

    private static boolean matchesEnable(String methodName, String returnType,
            String... parameterTypes) {
        if (!"boolean".equals(returnType)) return false;
        switch (methodName) {
            case "enable":
            case "enableNoAutoConnect":
                return matches(parameterTypes, ATTRIBUTION_SOURCE);
            case "enableBle":
                return matches(parameterTypes, ATTRIBUTION_SOURCE, BINDER);
            default:
                return false;
        }
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
            String expectedReturnType, String... expectedParameters) {
        return expectedReturnType.equals(actualReturnType)
                && matches(actualParameters, expectedParameters);
    }

    private static boolean matches(String[] actualParameters, String... expectedParameters) {
        if (actualParameters == null || actualParameters.length != expectedParameters.length) {
            return false;
        }
        for (int index = 0; index < expectedParameters.length; index++) {
            if (!expectedParameters[index].equals(actualParameters[index])) return false;
        }
        return true;
    }
}
