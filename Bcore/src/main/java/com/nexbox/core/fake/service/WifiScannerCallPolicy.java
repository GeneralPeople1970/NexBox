package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import java.lang.reflect.Method;

final class WifiScannerCallPolicy {
    enum Permission {
        NONE,
        NEARBY_WIFI
    }

    private static final String STRING = "java.lang.String";
    private static final String LISTENER = "android.net.wifi.IWifiScannerListener";
    private static final String WIFI_SCANNER_DESCRIPTOR = "android.net.wifi.IWifiScanner";

    private WifiScannerCallPolicy() { }

    static Permission permission(Method method) {
        String declaringClass = method.getDeclaringClass().getName();
        String name = method.getName();
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] types = new String[parameterTypes.length];
        for (int i = 0; i < types.length; i++) types[i] = parameterTypes[i].getName();
        return permission(declaringClass, name, method.getReturnType().getName(), types);
    }

    static Permission permission(String declaringClass, String name, String returnType,
            String... types) {
        if (!WIFI_SCANNER_DESCRIPTOR.equals(declaringClass)) return null;
        switch (name) {
            case "getAvailableChannels":
                return "android.os.Bundle".equals(returnType)
                        && (matches(types, "int", STRING, STRING, "android.os.Bundle")
                        || matches(types, "int", STRING, STRING))
                        ? Permission.NEARBY_WIFI : null;
            case "unregisterScanListener":
                return "void".equals(returnType) && matches(types, LISTENER, STRING, STRING)
                        ? Permission.NONE : null;
            default:
                return null;
        }
    }

    static boolean isGuestAttributionHead(String packageName, int uid, boolean hasNext,
            String guestPackage, int hostUid) {
        return guestPackage != null && !guestPackage.isEmpty()
                && guestPackage.equals(packageName) && uid == hostUid && !hasNext;
    }

    static boolean hasPackageIdentity(Method method) {
        String name = method.getName();
        switch (name) {
            case "getAvailableChannels":
                return true;
            case "unregisterScanListener":
                return true;
            default:
                return false;
        }
    }

    static boolean matchesOwnPackage(Object[] args, Method method, String guestPackage, String hostPackage) {
        if (!hasPackageIdentity(method) || args == null || guestPackage == null || hostPackage == null) {
            return !hasPackageIdentity(method);
        }
        int index = packageIndex(method);
        if (index < 0 || index >= args.length || !(args[index] instanceof String)) return false;
        String packageName = (String) args[index];
        return guestPackage.equals(packageName) || hostPackage.equals(packageName);
    }

    static int packageIndex(Method method) {
        String name = method.getName();
        switch (name) {
            case "getAvailableChannels":
                return 1;
            case "unregisterScanListener":
                return 1;
            default:
                return -1;
        }
    }

    static int attributionIndex(Method method) {
        int packageIndex = packageIndex(method);
        return packageIndex >= 0 && packageIndex + 1 < method.getParameterTypes().length
                && method.getParameterTypes()[packageIndex + 1] == String.class
                ? packageIndex + 1 : -1;
    }

    static boolean isLocalUnregisterCallback(Method method, Object[] args) {
        if (method == null || permission(method) != Permission.NONE
                || !"unregisterScanListener".equals(method.getName())
                || args == null || args.length != 3
                || !(args[0] instanceof IInterface)) {
            return false;
        }
        IInterface callback = (IInterface) args[0];
        try {
            IBinder binder = callback.asBinder();
            return binder != null && binder.isBinderAlive()
                    && LISTENER.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(LISTENER) == callback;
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual.length != expected.length) return false;
        for (int i = 0; i < actual.length; i++) if (!expected[i].equals(actual[i])) return false;
        return true;
    }
}
