package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import java.lang.reflect.Method;

final class WifiAsyncCallbackPolicy {
    static final String WIFI_MANAGER_DESCRIPTOR = "android.net.wifi.IWifiManager";

    private WifiAsyncCallbackPolicy() { }

    static boolean isRegistrationName(String methodName) {
        switch (methodName) {
            case "getWifiActivityEnergyInfoAsync":
            case "getChannelData":
            case "registerNetworkRequestMatchCallback":
            case "registerSubsystemRestartCallback":
            case "addWifiStateChangedListener":
            case "addWifiNetworkStateChangedListener":
            case "registerDriverCountryCodeChangedListener":
            case "addOnWifiUsabilityStatsListener":
            case "registerSuggestionConnectionStatusListener":
            case "addSuggestionUserApprovalStatusListener":
            case "registerCoexCallback":
            case "startLocalOnlyHotspot":
            case "registerLocalOnlyHotspotSoftApCallback":
            case "startWatchLocalOnlyHotspot":
            case "startTetheredHotspotRequest":
            case "registerSoftApCallback":
            case "addRestrictAutoJoinToSubIdCallback":
            case "addWifiLowLatencyLockListener":
            case "registerTrafficStateCallback":
            case "addWifiVerboseLoggingStatusChangedListener":
            case "addLocalOnlyDisconnectionStatusListener":
            case "addLocalOnlyConnectionStatusListener":
            case "setExternalPnoScanRequest":
            case "setWifiConnectedNetworkScorer":
                return true;
            default:
                return false;
        }
    }

    static boolean isCleanupName(String methodName) {
        switch (methodName) {
            case "unregisterSubsystemRestartCallback":
            case "removeWifiStateChangedListener":
            case "removeWifiNetworkStateChangedListener":
            case "unregisterDriverCountryCodeChangedListener":
            case "removeOnWifiUsabilityStatsListener":
            case "unregisterSuggestionConnectionStatusListener":
            case "removeSuggestionUserApprovalStatusListener":
            case "unregisterNetworkRequestMatchCallback":
            case "unregisterCoexCallback":
            case "unregisterSoftApCallback":
            case "removeRestrictAutoJoinToSubIdCallback":
            case "removeWifiLowLatencyLockListener":
            case "unregisterTrafficStateCallback":
            case "removeWifiVerboseLoggingStatusChangedListener":
            case "removeLocalOnlyDisconnectionStatusListener":
            case "removeLocalOnlyConnectionStatusListener":
            case "stopLocalOnlyHotspot":
            case "unregisterLocalOnlyHotspotSoftApCallback":
            case "stopWatchLocalOnlyHotspot":
            case "clearExternalPnoScanRequest":
            case "clearWifiConnectedNetworkScorer":
                return true;
            default:
                return false;
        }
    }

    static boolean shouldRejectGuestRegistration(String methodName, boolean guestProcess) {
        return guestProcess && isRegistrationName(methodName);
    }

    static boolean isKnownRegistrationSignature(Method method) {
        return method != null && isKnownRegistrationSignature(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames(method));
    }

    static boolean isKnownRegistrationSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)) return false;
        switch (methodName) {
            case "getWifiActivityEnergyInfoAsync":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IOnWifiActivityEnergyInfoListener");
            case "getChannelData":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IListListener", "java.lang.String", "android.os.Bundle");
            case "registerNetworkRequestMatchCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.INetworkRequestMatchCallback");
            case "registerSubsystemRestartCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISubsystemRestartCallback");
            case "addWifiStateChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiStateChangedListener");
            case "addWifiNetworkStateChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiNetworkStateChangedListener");
            case "registerDriverCountryCodeChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IOnWifiDriverCountryCodeChangedListener",
                        "java.lang.String", "java.lang.String");
            case "addOnWifiUsabilityStatsListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IOnWifiUsabilityStatsListener");
            case "registerSuggestionConnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISuggestionConnectionStatusListener",
                        "java.lang.String", "java.lang.String");
            case "addSuggestionUserApprovalStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISuggestionUserApprovalStatusListener",
                        "java.lang.String");
            case "registerCoexCallback":
                return matches(returnType, parameterTypes, "void", "android.net.wifi.ICoexCallback");
            case "startLocalOnlyHotspot":
                return matches(returnType, parameterTypes, "int",
                        "android.net.wifi.ILocalOnlyHotspotCallback", "java.lang.String",
                        "java.lang.String", "android.net.wifi.SoftApConfiguration",
                        "android.os.Bundle", "boolean");
            case "registerLocalOnlyHotspotSoftApCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISoftApCallback", "android.os.Bundle");
            case "startWatchLocalOnlyHotspot":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ILocalOnlyHotspotCallback");
            case "startTetheredHotspotRequest":
                return matches(returnType, parameterTypes, "void",
                        "android.net.TetheringRequest", "android.net.wifi.ISoftApCallback",
                        "java.lang.String");
            case "registerSoftApCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISoftApCallback");
            case "addRestrictAutoJoinToSubIdCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IRestrictAutoJoinToSubIdCallback");
            case "addWifiLowLatencyLockListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiLowLatencyLockListener");
            case "registerTrafficStateCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ITrafficStateCallback");
            case "addWifiVerboseLoggingStatusChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiVerboseLoggingStatusChangedListener");
            case "addLocalOnlyDisconnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ILocalOnlyDisconnectionStatusListener", "java.lang.String");
            case "addLocalOnlyConnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ILocalOnlyConnectionStatusListener", "java.lang.String",
                        "java.lang.String");
            case "setExternalPnoScanRequest":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "android.net.wifi.IPnoScanResultsCallback", "java.util.List", "[I",
                        "java.lang.String", "java.lang.String");
            case "setWifiConnectedNetworkScorer":
                return matches(returnType, parameterTypes, "boolean", "android.os.IBinder",
                        "android.net.wifi.IWifiConnectedNetworkScorer");
            default:
                return false;
        }
    }

    static boolean isKnownCleanupSignature(Method method) {
        return method != null && isKnownCleanupSignature(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames(method));
    }

    static boolean isKnownCleanupSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)) return false;
        switch (methodName) {
            case "unregisterSubsystemRestartCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISubsystemRestartCallback");
            case "removeWifiStateChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiStateChangedListener");
            case "removeWifiNetworkStateChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IWifiNetworkStateChangedListener");
            case "unregisterDriverCountryCodeChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IOnWifiDriverCountryCodeChangedListener");
            case "removeOnWifiUsabilityStatsListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.IOnWifiUsabilityStatsListener");
            case "unregisterSuggestionConnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISuggestionConnectionStatusListener", "java.lang.String");
            case "unregisterNetworkRequestMatchCallback":
            case "unregisterCoexCallback":
            case "unregisterSoftApCallback":
            case "removeRestrictAutoJoinToSubIdCallback":
            case "removeWifiLowLatencyLockListener":
            case "unregisterTrafficStateCallback":
            case "removeWifiVerboseLoggingStatusChangedListener":
                return matches(returnType, parameterTypes, "void",
                        cleanupCallbackDescriptor(methodName));
            case "removeLocalOnlyDisconnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ILocalOnlyDisconnectionStatusListener", "java.lang.String");
            case "removeLocalOnlyConnectionStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ILocalOnlyConnectionStatusListener", "java.lang.String");
            case "removeSuggestionUserApprovalStatusListener":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISuggestionUserApprovalStatusListener", "java.lang.String");
            case "stopLocalOnlyHotspot":
                return matches(returnType, parameterTypes, "void");
            case "stopWatchLocalOnlyHotspot":
            case "clearExternalPnoScanRequest":
            case "clearWifiConnectedNetworkScorer":
                return matches(returnType, parameterTypes, "void");
            case "unregisterLocalOnlyHotspotSoftApCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.net.wifi.ISoftApCallback", "android.os.Bundle");
            default:
                return false;
        }
    }

    static boolean isGuestLocalNoOpCleanup(Method method) {
        return method != null && isGuestLocalNoOpCleanup(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames(method));
    }

    static boolean isGuestLocalNoOpCleanup(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!isKnownCleanupSignature(declaringClass, methodName, returnType, parameterTypes)) {
            return false;
        }
        return "stopLocalOnlyHotspot".equals(methodName)
                || "stopWatchLocalOnlyHotspot".equals(methodName)
                || "clearExternalPnoScanRequest".equals(methodName)
                || "clearWifiConnectedNetworkScorer".equals(methodName);
    }

    static int cleanupCallbackIndex(String methodName) {
        return isKnownCleanupSignatureNameWithCallback(methodName) ? 0 : -1;
    }

    private static boolean isKnownCleanupSignatureNameWithCallback(String methodName) {
        switch (methodName) {
            case "unregisterSubsystemRestartCallback":
            case "removeWifiStateChangedListener":
            case "removeWifiNetworkStateChangedListener":
            case "unregisterDriverCountryCodeChangedListener":
            case "removeOnWifiUsabilityStatsListener":
            case "unregisterSuggestionConnectionStatusListener":
            case "removeSuggestionUserApprovalStatusListener":
            case "unregisterNetworkRequestMatchCallback":
            case "unregisterCoexCallback":
            case "unregisterSoftApCallback":
            case "removeRestrictAutoJoinToSubIdCallback":
            case "removeWifiLowLatencyLockListener":
            case "unregisterTrafficStateCallback":
            case "removeWifiVerboseLoggingStatusChangedListener":
            case "removeLocalOnlyDisconnectionStatusListener":
            case "removeLocalOnlyConnectionStatusListener":
            case "unregisterLocalOnlyHotspotSoftApCallback":
                return true;
            default:
                return false;
        }
    }

    private static String cleanupCallbackDescriptor(String methodName) {
        switch (methodName) {
            case "unregisterNetworkRequestMatchCallback":
                return "android.net.wifi.INetworkRequestMatchCallback";
            case "unregisterCoexCallback":
                return "android.net.wifi.ICoexCallback";
            case "unregisterSoftApCallback":
                return "android.net.wifi.ISoftApCallback";
            case "removeRestrictAutoJoinToSubIdCallback":
                return "android.net.wifi.IRestrictAutoJoinToSubIdCallback";
            case "removeWifiLowLatencyLockListener":
                return "android.net.wifi.IWifiLowLatencyLockListener";
            case "unregisterTrafficStateCallback":
                return "android.net.wifi.ITrafficStateCallback";
            case "removeWifiVerboseLoggingStatusChangedListener":
                return "android.net.wifi.IWifiVerboseLoggingStatusChangedListener";
            case "removeWifiNetworkStateChangedListener":
                return "android.net.wifi.IWifiNetworkStateChangedListener";
            default:
                return null;
        }
    }

    static boolean isLocalCleanupCallback(Method method, Object[] arguments) {
        if (method == null || arguments == null
                || arguments.length != method.getParameterTypes().length
                || !isKnownCleanupSignature(method)) {
            return false;
        }
        int callbackIndex = cleanupCallbackIndex(method.getName());
        if (callbackIndex < 0) return true;
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (callbackIndex >= arguments.length
                || !(arguments[callbackIndex] instanceof IInterface)) return false;
        IInterface callback = (IInterface) arguments[callbackIndex];
        String expectedDescriptor = parameterTypes[callbackIndex].getName();
        IBinder binder = callback.asBinder();
        try {
            return binder != null && binder.isBinderAlive()
                    && expectedDescriptor.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(expectedDescriptor) == callback;
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    static String[] parameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType)
                || actualParameterTypes == null
                || actualParameterTypes.length != parameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actualParameterTypes.length; index++) {
            if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
