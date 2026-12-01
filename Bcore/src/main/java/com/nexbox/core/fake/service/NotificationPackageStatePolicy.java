package com.nexbox.core.fake.service;

import android.app.NotificationManager;

import java.lang.reflect.Method;

final class NotificationPackageStatePolicy {
    private static final String SERVICE = "android.app.INotificationManager";

    enum Decision {
        ALLOW,
        LOCAL_DEFAULT,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private NotificationPackageStatePolicy() { }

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
        if (!isManagedName(methodName)) return Decision.ALLOW;
        if (!SERVICE.equals(declaringClass) || !hasExactSignature(
                methodName, returnType, parameterTypes)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if ("getPackageImportance".equals(methodName)) return Decision.ALLOW;
        return Decision.LOCAL_DEFAULT;
    }

    static Object localDefault(Method method) {
        switch (method.getName()) {
            case "isPackagePaused":
            case "areBubblesAllowed":
            case "areBubblesEnabled":
                return false;
            case "getBubblePreferenceForPackage":
                return NotificationManager.BUBBLE_PREFERENCE_NONE;
            default:
                throw new IllegalArgumentException(
                        "No notification package-state default: " + method.getName());
        }
    }

    private static boolean isManagedName(String methodName) {
        switch (methodName) {
            case "getPackageImportance":
            case "isPackagePaused":
            case "areBubblesAllowed":
            case "getBubblePreferenceForPackage":
            case "areBubblesEnabled":
                return true;
            default:
                return false;
        }
    }

    private static boolean hasExactSignature(String methodName, String result,
            String... parameters) {
        switch (methodName) {
            case "getPackageImportance":
                return matches(result, parameters, "int", "java.lang.String");
            case "isPackagePaused":
            case "areBubblesAllowed":
                return matches(result, parameters, "boolean", "java.lang.String");
            case "getBubblePreferenceForPackage":
                return matches(result, parameters, "int", "java.lang.String", "int");
            case "areBubblesEnabled":
                return matches(result, parameters, "boolean", "android.os.UserHandle");
            default:
                return false;
        }
    }

    private static boolean matches(String result, String[] actual, String expectedResult,
            String... expectedParameters) {
        if (!expectedResult.equals(result) || actual == null
                || actual.length != expectedParameters.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameters[index].equals(actual[index])) return false;
        }
        return true;
    }
}
