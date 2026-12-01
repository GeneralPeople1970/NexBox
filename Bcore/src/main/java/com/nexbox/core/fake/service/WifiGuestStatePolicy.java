package com.nexbox.core.fake.service;

import android.net.wifi.WifiManager;

import com.nexbox.core.utils.compat.ParceledListSliceCompat;

import java.lang.reflect.Method;
import java.util.Collections;

final class WifiGuestStatePolicy {
    enum Decision {
        ALLOW,
        LOCAL_DEFAULT,
        LOCAL_EMPTY,
        REJECT,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private WifiGuestStatePolicy() { }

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

    static Object localResult(Method method) {
        if (method == null) throw new IllegalArgumentException("method is required");
        String methodName = method.getName();
        if (isEmptyListMethod(methodName)) {
            return ParceledListSliceCompat.create(method, Collections.emptyList());
        }
        if (isEmptyMapMethod(methodName)) return Collections.emptyMap();
        if ("getWifiEnabledState".equals(methodName)) {
            return WifiManager.WIFI_STATE_DISABLED;
        }
        if ("isScanAlwaysAvailable".equals(methodName)) return false;
        if ("getPrivilegedConnectedNetwork".equals(methodName)) return null;
        throw new IllegalArgumentException("No local Wi-Fi state result for " + methodName);
    }

    static String reason(String methodName, Decision decision) {
        if (decision == Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            return "unsupported_wifi_configuration_signature";
        }
        if (isNetworkMutationName(methodName)) {
            return "guest_wifi_network_configuration_backend_unavailable";
        }
        if (isCredentialReadName(methodName)) {
            return "guest_wifi_network_configuration_backend_unavailable";
        }
        if ("getWifiEnabledState".equals(methodName)) {
            return "guest_wifi_radio_state_not_virtualized";
        }
        if ("isScanAlwaysAvailable".equals(methodName)) {
            return "guest_wifi_scan_availability_not_virtualized";
        }
        return "guest_wifi_state_backend_unavailable";
    }

    private static boolean isSensitiveMethodName(String methodName) {
        switch (methodName) {
            case "addOrUpdateNetwork":
            case "addOrUpdateNetworkPrivileged":
            case "getConfiguredNetworks":
            case "getPrivilegedConfiguredNetworks":
            case "getPrivilegedConnectedNetwork":
            case "getNetworkSuggestions":
            case "addNetworkSuggestions":
            case "removeNetworkSuggestions":
            case "addOrUpdatePasspointConfiguration":
            case "removePasspointConfiguration":
            case "getPasspointConfigurations":
            case "getAllMatchingPasspointProfilesForScanResults":
            case "getWifiConfigsForPasspointProfiles":
            case "getWifiConfigForMatchedNetworkSuggestionsSharedWithUser":
            case "getMatchingPasspointConfigsForOsuProviders":
            case "removeNetwork":
            case "removeNonCallerConfiguredNetworks":
            case "enableNetwork":
            case "disableNetwork":
            case "disconnect":
            case "reconnect":
            case "reassociate":
            case "matchProviderWithCurrentNetwork":
            case "getWifiEnabledState":
            case "isScanAlwaysAvailable":
                return true;
            default:
                return false;
        }
    }

    private static Decision classifyKnownSignature(String methodName, String returnType,
            String... parameterTypes) {
        switch (methodName) {
            case "addOrUpdateNetwork":
                return matches(returnType, parameterTypes, "int",
                        "android.net.wifi.WifiConfiguration", "java.lang.String",
                        "android.os.Bundle") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "addOrUpdateNetworkPrivileged":
                return matches(returnType, parameterTypes,
                        "android.net.wifi.WifiManager$AddNetworkResult",
                        "android.net.wifi.WifiConfiguration", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getConfiguredNetworks":
                return matches(returnType, parameterTypes,
                        "android.content.pm.ParceledListSlice", "java.lang.String",
                        "java.lang.String", "boolean") ? Decision.LOCAL_EMPTY
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getPrivilegedConfiguredNetworks":
                return matches(returnType, parameterTypes,
                        "android.content.pm.ParceledListSlice", "java.lang.String",
                        "java.lang.String", "android.os.Bundle") ? Decision.LOCAL_EMPTY
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getPrivilegedConnectedNetwork":
                return matches(returnType, parameterTypes, "android.net.wifi.WifiConfiguration",
                        "java.lang.String", "java.lang.String", "android.os.Bundle")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getNetworkSuggestions":
            case "getPasspointConfigurations":
                return matches(returnType, parameterTypes,
                        "android.content.pm.ParceledListSlice", "java.lang.String")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "addNetworkSuggestions":
                return matches(returnType, parameterTypes, "int", "java.util.List",
                        "java.lang.String", "java.lang.String") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeNetworkSuggestions":
                return matches(returnType, parameterTypes, "int", "java.util.List",
                        "java.lang.String", "int") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "addOrUpdatePasspointConfiguration":
                return matches(returnType, parameterTypes, "boolean",
                        "android.net.wifi.hotspot2.PasspointConfiguration",
                        "java.lang.String") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removePasspointConfiguration":
                return matches(returnType, parameterTypes, "boolean",
                        "java.lang.String", "java.lang.String") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAllMatchingPasspointProfilesForScanResults":
                return matches(returnType, parameterTypes, "java.util.Map", "java.util.List")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getWifiConfigsForPasspointProfiles":
            case "getWifiConfigForMatchedNetworkSuggestionsSharedWithUser":
                return matches(returnType, parameterTypes,
                        "android.content.pm.ParceledListSlice", "java.util.List")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMatchingPasspointConfigsForOsuProviders":
                return matches(returnType, parameterTypes, "java.util.Map", "java.util.List")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeNetwork":
                return matches(returnType, parameterTypes, "boolean", "int",
                        "java.lang.String") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeNonCallerConfiguredNetworks":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "enableNetwork":
                return matches(returnType, parameterTypes, "boolean", "int", "boolean",
                        "java.lang.String") ? Decision.REJECT
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "disableNetwork":
                return matches(returnType, parameterTypes, "boolean", "int", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "disconnect":
            case "reconnect":
            case "reassociate":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "matchProviderWithCurrentNetwork":
                return matches(returnType, parameterTypes, "int", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getWifiEnabledState":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isScanAlwaysAvailable":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    private static boolean isEmptyListMethod(String methodName) {
        return "getConfiguredNetworks".equals(methodName)
                || "getPrivilegedConfiguredNetworks".equals(methodName)
                || "getNetworkSuggestions".equals(methodName)
                || "getPasspointConfigurations".equals(methodName)
                || "getWifiConfigsForPasspointProfiles".equals(methodName)
                || "getWifiConfigForMatchedNetworkSuggestionsSharedWithUser".equals(methodName);
    }

    private static boolean isEmptyMapMethod(String methodName) {
        return "getAllMatchingPasspointProfilesForScanResults".equals(methodName)
                || "getMatchingPasspointConfigsForOsuProviders".equals(methodName);
    }

    private static boolean isNetworkMutationName(String methodName) {
        switch (methodName) {
            case "addOrUpdateNetwork":
            case "addOrUpdateNetworkPrivileged":
            case "addNetworkSuggestions":
            case "removeNetworkSuggestions":
            case "addOrUpdatePasspointConfiguration":
            case "removePasspointConfiguration":
            case "removeNetwork":
            case "removeNonCallerConfiguredNetworks":
            case "enableNetwork":
            case "disableNetwork":
            case "disconnect":
            case "reconnect":
            case "reassociate":
                return true;
            default:
                return false;
        }
    }

    private static boolean isCredentialReadName(String methodName) {
        return "getConfiguredNetworks".equals(methodName)
                || "getPrivilegedConfiguredNetworks".equals(methodName)
                || "getPrivilegedConnectedNetwork".equals(methodName)
                || "getNetworkSuggestions".equals(methodName)
                || "getPasspointConfigurations".equals(methodName)
                || "getAllMatchingPasspointProfilesForScanResults".equals(methodName)
                || "getWifiConfigsForPasspointProfiles".equals(methodName)
                || "getWifiConfigForMatchedNetworkSuggestionsSharedWithUser".equals(methodName)
                || "getMatchingPasspointConfigsForOsuProviders".equals(methodName);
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
