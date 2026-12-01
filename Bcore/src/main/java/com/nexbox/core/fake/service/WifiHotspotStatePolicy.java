package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class WifiHotspotStatePolicy {
    private static final int WIFI_AP_STATE_DISABLED = 11;

    enum Decision {
        ALLOW,
        REJECT,
        REJECT_UNSUPPORTED_SIGNATURE,
        LOCAL_DEFAULT
    }

    private WifiHotspotStatePolicy() { }

    static Decision classify(Method method) {
        if (method == null) return Decision.ALLOW;
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(),
                WifiAsyncCallbackPolicy.parameterTypeNames(method));
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isSensitiveMethodName(methodName)) return Decision.ALLOW;
        if (!WifiAsyncCallbackPolicy.WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return classifyKnownSignature(methodName, returnType, parameterTypes);
    }

    private static boolean isSensitiveMethodName(String methodName) {
        switch (methodName) {
            case "startSoftAp":
            case "startTetheredHotspot":
            case "stopSoftAp":
            case "setWifiApConfiguration":
            case "setSoftApConfiguration":
            case "getWifiApEnabledState":
            case "getWifiApConfiguration":
            case "getSoftApConfiguration":
            case "getNetworkSelectionConfig":
            case "queryPrivilegedConfiguredNetworks":
            case "getBssidBlocklist":
            case "getPerSsidRoamingModes":
            case "queryAutojoinGlobal":
            case "queryWepAllowed":
            case "querySendDhcpHostnameRestriction":
            case "queryD2dAllowedWhenInfraStaDisabled":
            case "getAutojoinDisallowedSecurityTypes":
            case "isOpenNetworkNotifierEnabled":
            case "isAutoWakeupEnabled":
            case "isScanThrottleEnabled":
            case "isWifiPasspointEnabled":
            case "isCarrierNetworkOffloadEnabled":
            case "getCountryCode":
            case "getSupportedInterfaceNames":
            case "getLastCallerInfoForApi":
            case "storeCapturedData":
            case "startSubscriptionProvisioning":
            case "queryPasspointIcon":
            case "setMloMode":
            case "getMloMode":
            case "getMaxMloAssociationLinkCount":
            case "getMaxMloStrLinkCount":
            case "getSupportedSimultaneousBandCombinations":
            case "getTwtCapabilities":
            case "setupTwtSession":
            case "getStatsTwtSession":
            case "enableTdls":
            case "enableTdlsWithMacAddress":
            case "enableTdlsWithRemoteIpAddress":
            case "enableTdlsWithRemoteMacAddress":
            case "isTdlsOperationCurrentlyAvailable":
            case "getMaxSupportedConcurrentTdlsSessions":
            case "getNumberOfEnabledTdlsSessions":
            case "reportCreateInterfaceImpact":
            case "queryLastConfiguredTetheredApPassphraseSinceBoot":
            case "retrieveBackupData":
            case "restoreBackupData":
            case "restoreWifiBackupData":
            case "retrieveSoftApBackupData":
            case "retrieveWifiBackupData":
            case "startDppAsConfiguratorInitiator":
            case "startDppAsEnrolleeInitiator":
            case "startDppAsEnrolleeResponder":
            case "addQosPolicies":
            case "removeQosPolicies":
            case "removeAllQosPolicies":
            case "connect":
            case "save":
            case "forget":
                return true;
            default:
                return false;
        }
    }

    private static Decision classifyKnownSignature(String methodName, String returnType,
            String... parameterTypes) {
        switch (methodName) {
            case "startSoftAp":
                return matches(returnType, parameterTypes, "boolean",
                        "android.net.wifi.WifiConfiguration", "java.lang.String")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startTetheredHotspot":
                return matches(returnType, parameterTypes, "boolean",
                        "android.net.wifi.SoftApConfiguration", "java.lang.String")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "stopSoftAp":
            case "setWifiApConfiguration":
                return matches(returnType, parameterTypes, "boolean",
                        methodName.equals("stopSoftAp") ? new String[0]
                                : new String[]{"android.net.wifi.WifiConfiguration",
                                        "java.lang.String"})
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setSoftApConfiguration":
                return matches(returnType, parameterTypes, "boolean",
                        "android.net.wifi.SoftApConfiguration", "java.lang.String")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getWifiApEnabledState":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getWifiApConfiguration":
                return matches(returnType, parameterTypes, "android.net.wifi.WifiConfiguration")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSoftApConfiguration":
                return matches(returnType, parameterTypes, "android.net.wifi.SoftApConfiguration")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getNetworkSelectionConfig":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiNetworkSelectionConfigListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "queryPrivilegedConfiguredNetworks":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IPrivilegedConfiguredNetworksListener",
                        "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getBssidBlocklist":
                return matches(returnType, parameterTypes, "void", "java.util.List",
                        "android.net.wifi.IMacAddressListListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getPerSsidRoamingModes":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "android.net.wifi.IMapListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "queryAutojoinGlobal":
            case "queryWepAllowed":
            case "queryD2dAllowedWhenInfraStaDisabled":
            case "isOpenNetworkNotifierEnabled":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IBooleanListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isAutoWakeupEnabled":
            case "isScanThrottleEnabled":
            case "isWifiPasspointEnabled":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isCarrierNetworkOffloadEnabled":
                return matches(returnType, parameterTypes, "boolean", "int", "boolean")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getCountryCode":
                return matches(returnType, parameterTypes, "java.lang.String",
                        "java.lang.String", "java.lang.String")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "querySendDhcpHostnameRestriction":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "android.net.wifi.IIntegerListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAutojoinDisallowedSecurityTypes":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IIntegerListener", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSupportedInterfaceNames":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IListListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getLastCallerInfoForApi":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.net.wifi.ILastCallerListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "storeCapturedData":
                return matches(returnType, parameterTypes, "void", "int", "boolean", "long",
                        "long", "android.net.wifi.IIntegerListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startSubscriptionProvisioning":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.hotspot2.OsuProvider",
                        "android.net.wifi.hotspot2.IProvisioningCallback")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "queryPasspointIcon":
                return matches(returnType, parameterTypes, "void", "long", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setMloMode":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.net.wifi.IBooleanListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMloMode":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IIntegerListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMaxMloAssociationLinkCount":
            case "getMaxMloStrLinkCount":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IIntegerListener", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSupportedSimultaneousBandCombinations":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiBandsListener", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getTwtCapabilities":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ITwtCapabilitiesListener", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setupTwtSession":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.TwtRequest", "android.net.wifi.ITwtCallback",
                        "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getStatsTwtSession":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.net.wifi.ITwtStatsListener", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "enableTdls":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "boolean")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "enableTdlsWithMacAddress":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "boolean")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "enableTdlsWithRemoteIpAddress":
            case "enableTdlsWithRemoteMacAddress":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "boolean", "android.net.wifi.IBooleanListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isTdlsOperationCurrentlyAvailable":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IBooleanListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMaxSupportedConcurrentTdlsSessions":
            case "getNumberOfEnabledTdlsSessions":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IIntegerListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "reportCreateInterfaceImpact":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "boolean",
                        "android.net.wifi.IInterfaceCreationInfoCallback")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "connect":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.WifiConfiguration", "int",
                        "android.net.wifi.IActionListener", "java.lang.String", "android.os.Bundle")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "save":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.WifiConfiguration", "android.net.wifi.IActionListener",
                        "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "forget":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.net.wifi.IActionListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "queryLastConfiguredTetheredApPassphraseSinceBoot":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IStringListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "retrieveBackupData":
                return matches(returnType, parameterTypes, "byte[]")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "restoreBackupData":
            case "restoreWifiBackupData":
                return matches(returnType, parameterTypes, "void", "byte[]")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "retrieveSoftApBackupData":
                return matches(returnType, parameterTypes, "byte[]")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "retrieveWifiBackupData":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IByteArrayListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startDppAsConfiguratorInitiator":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "java.lang.String", "java.lang.String", "int", "int",
                        "android.net.wifi.IDppCallback")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startDppAsEnrolleeInitiator":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "java.lang.String", "android.net.wifi.IDppCallback")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startDppAsEnrolleeResponder":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "java.lang.String", "int", "android.net.wifi.IDppCallback")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "addQosPolicies":
                return matches(returnType, parameterTypes, "void", "java.util.List",
                        "android.os.IBinder", "java.lang.String", "android.net.wifi.IListListener")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeQosPolicies":
                return matches(returnType, parameterTypes, "void", "[I", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeAllQosPolicies":
                return matches(returnType, parameterTypes, "void", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.ALLOW;
        }
    }

    static boolean isDppCredentialSharingName(String methodName) {
        return "startDppAsConfiguratorInitiator".equals(methodName)
                || "startDppAsEnrolleeInitiator".equals(methodName)
                || "startDppAsEnrolleeResponder".equals(methodName);
    }

    static boolean isSensitiveNetworkDataName(String methodName) {
        return "queryPrivilegedConfiguredNetworks".equals(methodName)
                || "getBssidBlocklist".equals(methodName)
                || "getPerSsidRoamingModes".equals(methodName)
                || isMloTwtMethod(methodName);
    }

    static boolean isPasspointIconQueryName(String methodName) {
        return "queryPasspointIcon".equals(methodName);
    }

    static boolean isSubscriptionProvisioningName(String methodName) {
        return "startSubscriptionProvisioning".equals(methodName);
    }

    static boolean isGlobalPolicyStateName(String methodName) {
        return "queryAutojoinGlobal".equals(methodName)
                || "queryWepAllowed".equals(methodName)
                || "querySendDhcpHostnameRestriction".equals(methodName)
                || "queryD2dAllowedWhenInfraStaDisabled".equals(methodName)
                || "getAutojoinDisallowedSecurityTypes".equals(methodName)
                || "isOpenNetworkNotifierEnabled".equals(methodName)
                || "isAutoWakeupEnabled".equals(methodName)
                || "isScanThrottleEnabled".equals(methodName)
                || "isWifiPasspointEnabled".equals(methodName)
                || "isCarrierNetworkOffloadEnabled".equals(methodName)
                || "getCountryCode".equals(methodName)
                || "getSupportedInterfaceNames".equals(methodName);
    }

    static boolean isGlobalCallerHistoryName(String methodName) {
        return "getLastCallerInfoForApi".equals(methodName);
    }

    static boolean isDiagnosticCaptureName(String methodName) {
        return "storeCapturedData".equals(methodName);
    }

    static boolean isMloTwtMethod(String methodName) {
        return "setMloMode".equals(methodName) || "getMloMode".equals(methodName)
                || "getMaxMloAssociationLinkCount".equals(methodName)
                || "getMaxMloStrLinkCount".equals(methodName)
                || "getSupportedSimultaneousBandCombinations".equals(methodName)
                || "getTwtCapabilities".equals(methodName)
                || "setupTwtSession".equals(methodName)
                || "getStatsTwtSession".equals(methodName);
    }

    static boolean isTdlsMethod(String methodName) {
        return "enableTdls".equals(methodName)
                || "enableTdlsWithMacAddress".equals(methodName)
                || "enableTdlsWithRemoteIpAddress".equals(methodName)
                || "enableTdlsWithRemoteMacAddress".equals(methodName)
                || "isTdlsOperationCurrentlyAvailable".equals(methodName)
                || "getMaxSupportedConcurrentTdlsSessions".equals(methodName)
                || "getNumberOfEnabledTdlsSessions".equals(methodName);
    }

    static boolean isInterfaceImpactMethod(String methodName) {
        return "reportCreateInterfaceImpact".equals(methodName);
    }

    static boolean isQosPolicyMutationName(String methodName) {
        return "addQosPolicies".equals(methodName)
                || "removeQosPolicies".equals(methodName)
                || "removeAllQosPolicies".equals(methodName);
    }

    static boolean isNetworkMutationName(String methodName) {
        return "connect".equals(methodName) || "save".equals(methodName)
                || "forget".equals(methodName);
    }

    static Object localDefault(Method method) {
        if (method == null) throw new IllegalArgumentException("method is required");
        return localDefault(method.getName(), method.getReturnType().getName());
    }

    static Object localDefault(String methodName, String returnType) {
        if ("getWifiApEnabledState".equals(methodName) && "int".equals(returnType)) {
            return WIFI_AP_STATE_DISABLED;
        }
        if ("getCountryCode".equals(methodName)
                && "java.lang.String".equals(returnType)) return null;
        if ("boolean".equals(returnType)) return Boolean.FALSE;
        throw new IllegalArgumentException("No Wi-Fi hotspot state default for " + methodName);
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType) || actualParameterTypes == null
                || actualParameterTypes.length != parameterTypes.length) return false;
        for (int index = 0; index < actualParameterTypes.length; index++) {
            if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
