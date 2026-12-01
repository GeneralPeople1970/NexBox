package com.nexbox.core.fake.service;

import android.os.IInterface;

import java.lang.reflect.Method;

final class PermissionChangeListenerPolicy {
    private PermissionChangeListenerPolicy() { }

    static boolean isListenerMethod(String methodName) {
        return "addOnPermissionsChangeListener".equals(methodName)
                || "removeOnPermissionsChangeListener".equals(methodName);
    }

    static boolean isRegistration(String methodName) {
        return "addOnPermissionsChangeListener".equals(methodName);
    }

    static boolean isSupportedListenerMethod(Method method) {
        return isListenerMethod(method.getName())
                && method.getReturnType() == void.class
                && method.getParameterTypes().length == 1
                && IInterface.class.isAssignableFrom(method.getParameterTypes()[0]);
    }

    static void rejectGuestRegistration(String serviceName, String methodName) {
        ServiceContractDiagnostics.record(
                serviceName, methodName, "unsupported", "no_virtual_permission_change_dispatcher");
        throw new SecurityException("Guest permission change listeners are unavailable");
    }

    static void ignoreGuestRemoval(String serviceName, String methodName) {
        ServiceContractDiagnostics.record(
                serviceName, methodName, "handled", "guest_listener_not_registered");
    }

    static void rejectUnknownSignature(String serviceName, String methodName) {
        ServiceContractDiagnostics.record(serviceName, methodName, "unsupported", "unknown_signature");
        throw new UnsupportedOperationException("Unsupported guest permission change listener signature");
    }
}
