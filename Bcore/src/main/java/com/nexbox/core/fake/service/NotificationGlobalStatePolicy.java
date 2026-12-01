package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Collections;

final class NotificationGlobalStatePolicy {
    private static final String SERVICE = "android.app.INotificationManager";

    enum Decision {
        ALLOW,
        LOCAL_FALSE,
        LOCAL_EMPTY,
        LOCAL_NULL,
        REJECT,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private NotificationGlobalStatePolicy() {
    }

    static Decision classify(Method method) {
        if (method == null) return Decision.ALLOW;
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) {
            names[index] = types[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names);
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isManagedMethod(methodName)) return Decision.ALLOW;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "getEnabledNotificationListenerPackages":
                return matches(returnType, parameterTypes, "java.util.List")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getEnabledNotificationListeners":
                return matches(returnType, parameterTypes, "java.util.List", "int")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAllowedNotificationAssistant":
                return matches(returnType, parameterTypes, "android.content.ComponentName")
                        ? Decision.LOCAL_NULL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "hasEnabledNotificationListener":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String",
                        "int")
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "canBePromoted":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setCanBePromoted":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "int",
                        "boolean", "boolean")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static Object localResult(Method method) {
        if (method == null) throw new IllegalArgumentException("method is required");
        switch (classify(method)) {
            case LOCAL_FALSE:
                return false;
            case LOCAL_EMPTY:
                return Collections.emptyList();
            case LOCAL_NULL:
                return null;
            default:
                throw new IllegalArgumentException(
                        "No local notification global-state result: " + method.getName());
        }
    }

    static String reason(String methodName, Decision decision) {
        if (decision == Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            return "unsupported_notification_global_state_signature";
        }
        if ("setCanBePromoted".equals(methodName)) {
            return "guest_notification_promotion_state_not_virtualized";
        }
        return "guest_notification_global_state_not_virtualized";
    }

    private static boolean isManagedMethod(String methodName) {
        if (methodName == null) return false;
        if (methodName.startsWith("getEnabledNotificationListener")
                || methodName.startsWith("getAllowedNotificationAssistant")
                || methodName.startsWith("hasEnabledNotificationListener")
                || methodName.startsWith("canBePromoted")
                || methodName.startsWith("setCanBePromoted")) {
            return true;
        }
        switch (methodName) {
            case "getEnabledNotificationListenerPackages":
            case "getEnabledNotificationListeners":
            case "getAllowedNotificationAssistant":
            case "hasEnabledNotificationListener":
            case "canBePromoted":
            case "setCanBePromoted":
                return true;
            default:
                return false;
        }
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType) || actualParameters == null
                || actualParameters.length != parameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actualParameters.length; index++) {
            if (!parameterTypes[index].equals(actualParameters[index])) return false;
        }
        return true;
    }
}
