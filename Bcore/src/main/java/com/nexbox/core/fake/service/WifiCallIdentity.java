package com.nexbox.core.fake.service;

import android.Manifest;
import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiInfo;
import android.os.Process;

import androidx.core.content.PermissionChecker;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.utils.compat.ParcelCompat;
import com.nexbox.core.utils.SystemCallIdentity;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

final class WifiCallIdentity {
    static final String ACCESS_WIFI_STATE = Manifest.permission.ACCESS_WIFI_STATE;
    static final String CHANGE_WIFI_STATE = Manifest.permission.CHANGE_WIFI_STATE;
    static final String ACCESS_FINE_LOCATION = Manifest.permission.ACCESS_FINE_LOCATION;
    static final String ACCESS_COARSE_LOCATION = Manifest.permission.ACCESS_COARSE_LOCATION;

    private WifiCallIdentity() { }

    static void requirePackageTagSignature(Method method) {
        Class<?>[] parameters = method.getParameterTypes();
        if (parameters.length != 2 || parameters[0] != String.class || parameters[1] != String.class) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported", "unknown_caller_signature");
            throw new UnsupportedOperationException("Unsupported Wi-Fi caller identity signature: "
                    + method.getName());
        }
    }

    static void requireWifiInfoSignature(Method method) {
        requirePackageTagSignature(method);
        if (method.getReturnType() != WifiInfo.class) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported", "unknown_return_type");
            throw new UnsupportedOperationException("Unsupported Wi-Fi info return type");
        }
    }

    static void requireScanResultsSignature(Method method) {
        requirePackageTagSignature(method);
        if (!"android.content.pm.ParceledListSlice".equals(method.getReturnType().getName())) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported", "unknown_return_type");
            throw new UnsupportedOperationException("Unsupported Wi-Fi scan-result return type");
        }
    }

    static void requireStartScanSignature(Method method) {
        requirePackageTagSignature(method);
        if (method.getReturnType() != boolean.class) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported", "unknown_return_type");
            throw new UnsupportedOperationException("Unsupported Wi-Fi scan-start return type");
        }
    }

    static void requireSetWifiEnabledSignature(Method method) {
        if (!WifiCallPolicy.isSetWifiEnabledSignature(method.getReturnType(), method.getParameterTypes())) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported",
                    "unknown_set_wifi_enabled_signature");
            throw new UnsupportedOperationException("Unsupported Wi-Fi state signature");
        }
    }

    static void requireGuestSetWifiEnabledSignature(Method method) {
        if (method == null || !WifiCallPolicy.isGuestSetWifiEnabledSignature(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), WifiAsyncCallbackPolicy.parameterTypeNames(method))) {
            ServiceContractDiagnostics.record("Wifi", method == null ? "setWifiEnabled" : method.getName(),
                    "unsupported", "unknown_set_wifi_enabled_signature");
            throw new UnsupportedOperationException("Unsupported guest Wi-Fi state signature");
        }
    }

    static void requireSetWifiEnabledArguments(Method method, Object[] args) {
        if (!WifiCallPolicy.hasSetWifiEnabledArguments(
                WifiAsyncCallbackPolicy.parameterTypeNames(method), args)) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "malformed_set_wifi_enabled_arguments");
            throw new IllegalArgumentException("Invalid guest Wi-Fi state request");
        }
    }

    static Object[] setWifiEnabledArguments(Method method, Object[] args) {
        Class<?>[] parameters = method.getParameterTypes();
        if (parameters.length == 1) return args;
        requireSetWifiEnabledCaller(method, args);
        return SystemCallIdentity.packageArguments(args, 0, -1, "wifi.setWifiEnabled");
    }

    static void requireSetWifiEnabledCaller(Method method, Object[] args) {
        if (method.getParameterTypes().length == 1) return;
        String guestPackage = BActivityThread.getAppPackageName();
        String hostPackage = NexBoxCore.getHostPkg();
        if (args == null || args.length != 2 || !(args[0] instanceof String)
                || guestPackage == null || guestPackage.isEmpty()
                || hostPackage == null || hostPackage.isEmpty()
                || (!guestPackage.equals(args[0]) && !hostPackage.equals(args[0]))) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "caller_package_mismatch");
            throw new SecurityException("Wi-Fi caller package does not match the current guest");
        }
    }

    static boolean guestMayToggleWifi() throws Throwable {
        return !isGuest() || WifiCallPolicy.guestMayToggleWifi();
    }

    static void requireDhcpInfoSignature(Method method) {
        if (!WifiCallPolicy.isDhcpInfoSignature(method.getReturnType(), method.getParameterTypes())) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported", "unknown_dhcp_signature");
            throw new UnsupportedOperationException("Unsupported Wi-Fi DHCP info signature");
        }
    }

    static void requireGuestHostObservationCall(Method method, Object[] args) {
        if (method == null || !WifiCallPolicy.isGuestHostObservationSignature(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), WifiAsyncCallbackPolicy.parameterTypeNames(method))) {
            ServiceContractDiagnostics.record("Wifi", method == null ? "unknown" : method.getName(),
                    "unsupported", "unsupported_guest_host_observation_signature");
            throw new UnsupportedOperationException("Unsupported guest Wi-Fi observation signature");
        }
        if (!WifiCallPolicy.hasGuestHostObservationArgumentShape(method.getName(), args)) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "malformed_guest_host_observation_arguments");
            throw new IllegalArgumentException("Invalid guest Wi-Fi observation request");
        }
        if (WifiCallPolicy.requiresGuestPackageArgument(method.getName())
                && !WifiCallPolicy.hasGuestPackageArgument(
                        args, BActivityThread.getAppPackageName(), NexBoxCore.getHostPkg())) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "guest_wifi_caller_package_mismatch");
            throw new SecurityException("Wi-Fi caller package does not match the current guest");
        }
    }

    static void requireHostPermission(String permission) throws Throwable {
        if (!isGuest()) return;
        requireGuestDeclaration(permission);
        if (checkHostPermission(permission) != PermissionChecker.PERMISSION_GRANTED) {
            ServiceContractDiagnostics.record("Wifi", permission, "rejected", "host_permission_or_appop_denied");
            throw new SecurityException("Host Wi-Fi permission or AppOps denied");
        }
    }

    static void requireLocationAccess() throws Throwable {
        if (!isGuest()) return;
        if (!hasLocationAccess()) {
            ServiceContractDiagnostics.record("Wifi", "location", "rejected",
                    "guest_location_declaration_or_host_permission_denied");
            throw new SecurityException("Wi-Fi scan location permission or AppOps denied");
        }
    }

    static boolean hasLocationAccess() throws Throwable {
        if (!isGuest()) return true;
        AppConfig configuration = BActivityThread.getAppConfig();
        if (configuration == null) throw new SecurityException("A bound guest Wi-Fi caller is required");
        VirtualUserQueries.current();
        int targetSdk = GuestPermissionChecks.guestTargetSdk();
        boolean fineDeclared = GuestPermissionChecks.isDeclared(ACCESS_FINE_LOCATION);
        boolean coarseDeclared = targetSdk < 29 && GuestPermissionChecks.isDeclared(ACCESS_COARSE_LOCATION);
        return WifiCallPolicy.canAccessLocation(targetSdk, fineDeclared, coarseDeclared,
                checkHostPermission(ACCESS_FINE_LOCATION) == PermissionChecker.PERMISSION_GRANTED);
    }

    static WifiInfo redactedCopy(WifiInfo source) throws Throwable {
        if (source == null) return null;
        WifiInfo copy;
        if (WifiCallPolicy.redactionContract(android.os.Build.VERSION.SDK_INT)
                == WifiCallPolicy.RedactionContract.BOOLEAN) {
            Method makeCopy = frameworkMethod("makeCopy", boolean.class);
            if (makeCopy.getReturnType() != WifiInfo.class
                    || makeCopy.getParameterTypes().length != 1
                    || makeCopy.getParameterTypes()[0] != boolean.class) {
                throw new IllegalStateException("Unexpected legacy WifiInfo copy contract");
            }
            copy = (WifiInfo) invoke(makeCopy, source, false);
        } else {
            Method applicable = frameworkMethod("getApplicableRedactions");
            if (applicable.getReturnType() != long.class || applicable.getParameterTypes().length != 0) {
                throw new IllegalStateException("Unexpected WifiInfo redaction contract");
            }
            long redactions = (Long) invoke(applicable, source);
            Method makeCopy = frameworkMethod("makeCopy", long.class);
            if (makeCopy.getReturnType() != WifiInfo.class
                    || makeCopy.getParameterTypes().length != 1
                    || makeCopy.getParameterTypes()[0] != long.class) {
                throw new IllegalStateException("Unexpected WifiInfo copy contract");
            }
            copy = (WifiInfo) invoke(makeCopy, source, redactions);
        }
        if (copy == null || copy == source) throw new IllegalStateException("WifiInfo redacted copy unavailable");
        black.android.net.wifi.BRWifiInfo.get(copy)._set_mIpAddress(null);
        return copy;
    }

    static WifiInfo spoofSafeCopy(WifiInfo source) {
        if (source == null) return null;
        android.os.Parcel parcel = android.os.Parcel.obtain();
        try {
            parcel.writeParcelable(source, 0);
            parcel.setDataPosition(0);
            WifiInfo copy = ParcelCompat.readParcelable(parcel, WifiInfo.class.getClassLoader(), WifiInfo.class);
            if (copy == null || copy == source) throw new IllegalStateException("WifiInfo copy unavailable");
            black.android.net.wifi.BRWifiInfo.get(copy)._set_mIpAddress(null);
            return copy;
        } finally {
            parcel.recycle();
        }
    }

    private static void requireGuestDeclaration(String permission) throws Throwable {
        VirtualUserQueries.current();
        GuestPermissionChecks.requireDeclaredAny(permission);
    }

    private static int checkHostPermission(String permission) {
        Context context = NexBoxCore.getContext();
        String packageName = NexBoxCore.getHostPkg();
        int uid = NexBoxCore.getHostUid();
        if (context == null || packageName == null || packageName.isEmpty()
                || !packageName.equals(context.getPackageName()) || uid <= 0) {
            throw new IllegalStateException("Host Wi-Fi permission context is unavailable");
        }
        return GuestPermissionAccess.checkHostPermission(context, permission, Process.myPid(), uid, packageName);
    }

    private static boolean isGuest() {
        if (!NexBoxCore.get().isGuestProcess()) return false;
        if (BActivityThread.getAppConfig() == null) {
            throw new SecurityException("A bound guest Wi-Fi caller is required");
        }
        return true;
    }

    private static Method frameworkMethod(String name, Class<?>... parameters) throws ReflectiveOperationException {
        Method method;
        try {
            method = WifiInfo.class.getDeclaredMethod(name, parameters);
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            method = org.lsposed.hiddenapibypass.HiddenApiBypass.getDeclaredMethod(
                    WifiInfo.class, name, parameters);
        }
        if (method.getDeclaringClass() != WifiInfo.class) {
            throw new IllegalStateException("Unexpected WifiInfo method owner: " + name);
        }
        method.setAccessible(true);
        return method;
    }

    private static Object invoke(Method method, Object receiver, Object... arguments) throws Throwable {
        try {
            return method.invoke(receiver, arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }
}

final class WifiCallPolicy {
    private WifiCallPolicy() { }

    enum RedactionContract { BOOLEAN, FLAGS }

    static RedactionContract redactionContract(int sdk) {
        return sdk >= 31 ? RedactionContract.FLAGS : RedactionContract.BOOLEAN;
    }

    static boolean isDhcpInfoSignature(Class<?> returnType, Class<?>... parameterTypes) {
        return returnType == DhcpInfo.class && parameterTypes.length == 1
                && parameterTypes[0] == String.class;
    }

    static boolean isGuestHostObservationSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!WifiAsyncCallbackPolicy.WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)
                || parameterTypes == null) return false;
        switch (methodName) {
            case "startScan":
                return matches(returnType, parameterTypes, "boolean",
                        "java.lang.String", "java.lang.String");
            case "getScanResults":
                return matches(returnType, parameterTypes,
                        "android.content.pm.ParceledListSlice",
                        "java.lang.String", "java.lang.String");
            case "getConnectionInfo":
                return matches(returnType, parameterTypes, "android.net.wifi.WifiInfo",
                        "java.lang.String", "java.lang.String");
            case "getDhcpInfo":
                return matches(returnType, parameterTypes, "android.net.DhcpInfo",
                        "java.lang.String");
            case "getFactoryMacAddresses":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;");
            default:
                return false;
        }
    }

    static boolean hasGuestHostObservationArgumentShape(String methodName, Object[] args) {
        if (args == null) return false;
        if ("getFactoryMacAddresses".equals(methodName)) return args.length == 0;
        if ("getDhcpInfo".equals(methodName)) {
            return args.length == 1 && args[0] instanceof String;
        }
        return ("startScan".equals(methodName)
                || "getScanResults".equals(methodName)
                || "getConnectionInfo".equals(methodName))
                && args.length == 2 && args[0] instanceof String
                && (args[1] == null || args[1] instanceof String);
    }

    static boolean requiresGuestPackageArgument(String methodName) {
        return !"getFactoryMacAddresses".equals(methodName);
    }

    static boolean hasGuestPackageArgument(Object[] args, String guestPackage, String hostPackage) {
        if (args == null || args.length == 0 || !(args[0] instanceof String)) return false;
        String callerPackage = (String) args[0];
        return (guestPackage != null && !guestPackage.isEmpty()
                && guestPackage.equals(callerPackage))
                || (hostPackage != null && !hostPackage.isEmpty()
                && hostPackage.equals(callerPackage));
    }

    static boolean shouldReturnLocalConnectionInfo(boolean deviceSpoofEnabled,
            boolean guestLocationAccess) {
        return deviceSpoofEnabled && guestLocationAccess;
    }

    static boolean isSetWifiEnabledSignature(Class<?> returnType, Class<?>... parameterTypes) {
        if (returnType != boolean.class) return false;
        return (parameterTypes.length == 1 && parameterTypes[0] == boolean.class)
                || (parameterTypes.length == 2 && parameterTypes[0] == String.class
                && parameterTypes[1] == boolean.class);
    }

    static boolean isGuestSetWifiEnabledSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!WifiAsyncCallbackPolicy.WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)
                || !"setWifiEnabled".equals(methodName)
                || !"boolean".equals(returnType)
                || parameterTypes == null) {
            return false;
        }
        return (parameterTypes.length == 1 && "boolean".equals(parameterTypes[0]))
                || (parameterTypes.length == 2
                && "java.lang.String".equals(parameterTypes[0])
                && "boolean".equals(parameterTypes[1]));
    }

    static boolean hasSetWifiEnabledArguments(String[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null || args.length != parameterTypes.length) {
            return false;
        }
        if (parameterTypes.length == 1) {
            return "boolean".equals(parameterTypes[0]) && args[0] instanceof Boolean;
        }
        return parameterTypes.length == 2
                && "java.lang.String".equals(parameterTypes[0])
                && "boolean".equals(parameterTypes[1])
                && args[0] instanceof String
                && args[1] instanceof Boolean;
    }

    static boolean isScanResultsCallbackSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypeNames) {
        if (!WifiAsyncCallbackPolicy.WIFI_MANAGER_DESCRIPTOR.equals(declaringClass)
                || !"void".equals(returnType) || parameterTypeNames.length != 1
                || !"android.net.wifi.IScanResultsCallback".equals(parameterTypeNames[0])) return false;
        return "registerScanResultsCallback".equals(methodName)
                || "unregisterScanResultsCallback".equals(methodName);
    }

    static boolean shouldRejectGuestScanResultsRegistration(String methodName,
            boolean guestProcess) {
        return guestProcess && "registerScanResultsCallback".equals(methodName);
    }

    static boolean hasGuestLocationDeclaration(int targetSdk, boolean guestFineDeclared,
            boolean guestCoarseDeclared) {
        return guestFineDeclared || targetSdk < 29 && guestCoarseDeclared;
    }

    static boolean guestMayToggleWifi() {
        return false;
    }

    static boolean canAccessLocation(int targetSdk, boolean guestFineDeclared,
            boolean guestCoarseDeclared, boolean hostFineGranted) {
        return hasGuestLocationDeclaration(targetSdk, guestFineDeclared, guestCoarseDeclared)
                && hostFineGranted;
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType) || actualParameterTypes.length != parameterTypes.length) {
            return false;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
