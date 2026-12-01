package com.nexbox.core.fake.service;

import android.app.NotificationManager;
import android.service.notification.ZenPolicy;

import java.lang.reflect.Method;
import java.util.Collections;

final class NotificationZenCallPolicy {
    enum Decision {
        ALLOW,
        REJECT_ZEN_STATE,
        REJECT_UNSUPPORTED_SIGNATURE,
        LOCAL_DEFAULT
    }

    private NotificationZenCallPolicy() { }

    static Decision classify(Method method) {
        if (method == null) return Decision.ALLOW;
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) names[index] = types[index].getName();
        return classify(method.getName(), method.getReturnType().getName(), names);
    }

    static Decision classify(String methodName, String returnType, String... parameterTypes) {
        if (isUnvirtualizedZenMutationName(methodName)) {
            if (isVerifiedMutationSignature(methodName, returnType, parameterTypes)) {
                return Decision.REJECT_ZEN_STATE;
            }
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isUnvirtualizedZenQueryName(methodName)) {
            if (isVerifiedQuerySignature(methodName, returnType, parameterTypes)) {
                return Decision.LOCAL_DEFAULT;
            }
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isUnvirtualizedZenFamilyName(methodName)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return Decision.ALLOW;
    }

    private static boolean isUnvirtualizedZenFamilyName(String methodName) {
        if (methodName == null) return false;
        return methodName.contains("Zen")
                || methodName.contains("InterruptionFilter")
                || methodName.contains("NotificationPolicy")
                || methodName.contains("NotificationRule")
                || methodName.contains("ConditionProvider");
    }

    static boolean isUnvirtualizedZenMutationName(String methodName) {
        switch (methodName) {
            case "setZenMode":
            case "addAutomaticZenRule":
            case "updateAutomaticZenRule":
            case "setAutomaticZenRuleState":
            case "removeAutomaticZenRule":
            case "removeAutomaticZenRules":
            case "setNotificationPolicy":
            case "setNotificationPolicyAccessGranted":
            case "setManualZenRuleDeviceEffects":
            case "setInterruptionFilter":
            case "setConditionProviderEnabled":
            case "addNotificationRule":
            case "updateNotificationRule":
            case "removeNotificationRule":
            case "notifyConditions":
                return true;
            default:
                return false;
        }
    }

    static boolean isUnvirtualizedZenQueryName(String methodName) {
        switch (methodName) {
            case "isSystemConditionProviderEnabled":
            case "getZenMode":
            case "getZenModeConfig":
            case "getConsolidatedNotificationPolicy":
            case "getEffectsSuppressor":
            case "getRuleInstanceCount":
            case "getAutomaticZenRules":
            case "getAutomaticZenRule":
            case "getAutomaticZenRuleState":
            case "isNotificationPolicyAccessGranted":
            case "isNotificationPolicyAccessGrantedForPackage":
            case "matchesCallFilter":
            case "getEnabledZenPackages":
            case "getNotificationPolicy":
            case "getDefaultZenPolicy":
            case "getNotificationRules":
                return true;
            default:
                return false;
        }
    }

    private static boolean isVerifiedQuerySignature(String method, String result,
            String... parameters) {
        switch (method) {
            case "isSystemConditionProviderEnabled":
            case "isNotificationPolicyAccessGrantedForPackage":
                return matches(result, parameters, "boolean", "java.lang.String");
            case "getZenMode":
                return matches(result, parameters, "int");
            case "getZenModeConfig":
                return matches(result, parameters, "android.service.notification.ZenModeConfig");
            case "getConsolidatedNotificationPolicy":
                return matches(result, parameters, "android.app.NotificationManager$Policy");
            case "getEffectsSuppressor":
                return matches(result, parameters, "android.content.ComponentName");
            case "getRuleInstanceCount":
                return matches(result, parameters, "int", "android.content.ComponentName");
            case "getAutomaticZenRules":
                return matches(result, parameters, "android.content.pm.ParceledListSlice");
            case "getAutomaticZenRule":
                return matches(result, parameters, "android.app.AutomaticZenRule", "java.lang.String");
            case "getAutomaticZenRuleState":
                return matches(result, parameters, "int", "java.lang.String");
            case "isNotificationPolicyAccessGranted":
                return matches(result, parameters, "boolean", "java.lang.String");
            case "matchesCallFilter":
                return matches(result, parameters, "boolean", "android.os.Bundle");
            case "getEnabledZenPackages":
                return matches(result, parameters, "java.util.List");
            case "getNotificationPolicy":
                return matches(result, parameters, "android.app.NotificationManager$Policy",
                        "java.lang.String");
            case "getDefaultZenPolicy":
                return matches(result, parameters, "android.service.notification.ZenPolicy");
            case "getNotificationRules":
                return matches(result, parameters, "android.content.pm.ParceledListSlice",
                        "java.lang.String", "int");
            default:
                return false;
        }
    }

    static Object localDefault(Method method) {
        switch (method.getName()) {
            case "isSystemConditionProviderEnabled":
            case "isNotificationPolicyAccessGranted":
            case "isNotificationPolicyAccessGrantedForPackage":
            case "matchesCallFilter":
                return false;
            case "getZenMode":
                return 0;
            case "getZenModeConfig":
                return null;
            case "getConsolidatedNotificationPolicy":
            case "getNotificationPolicy":
                return new NotificationManager.Policy(0, 0, 0);
            case "getEffectsSuppressor":
                return null;
            case "getRuleInstanceCount":
                return 0;
            case "getAutomaticZenRules":
                return com.nexbox.core.utils.compat.ParceledListSliceCompat.create(
                        method, Collections.emptyList());
            case "getAutomaticZenRule":
                return null;
            case "getAutomaticZenRuleState":
                return android.service.notification.Condition.STATE_UNKNOWN;
            case "getEnabledZenPackages":
                return Collections.emptyList();
            case "getDefaultZenPolicy":
                return new ZenPolicy.Builder().build();
            case "getNotificationRules":
                return com.nexbox.core.utils.compat.ParceledListSliceCompat.create(
                        method, Collections.emptyList());
            default:
                throw new IllegalArgumentException("No Zen query default: " + method.getName());
        }
    }

    private static boolean isVerifiedMutationSignature(String method, String result,
            String... parameters) {
        switch (method) {
            case "setZenMode":
                return matches(result, parameters, "void", "int", "android.net.Uri",
                        "java.lang.String", "boolean");
            case "addAutomaticZenRule":
                return matches(result, parameters, "java.lang.String",
                        "android.app.AutomaticZenRule", "java.lang.String", "boolean");
            case "updateAutomaticZenRule":
                return matches(result, parameters, "boolean", "java.lang.String",
                        "android.app.AutomaticZenRule", "boolean");
            case "setAutomaticZenRuleState":
                return matches(result, parameters, "void", "java.lang.String",
                        "android.service.notification.Condition");
            case "removeAutomaticZenRule":
            case "removeAutomaticZenRules":
                return matches(result, parameters, "boolean", "java.lang.String", "boolean");
            case "setNotificationPolicy":
                return matches(result, parameters, "void", "java.lang.String",
                        "android.app.NotificationManager$Policy", "boolean");
            case "setNotificationPolicyAccessGranted":
                return matches(result, parameters, "void", "java.lang.String", "boolean");
            case "setManualZenRuleDeviceEffects":
                return matches(result, parameters, "void",
                        "android.service.notification.ZenDeviceEffects");
            case "setInterruptionFilter":
                return matches(result, parameters, "void", "java.lang.String", "int", "boolean");
            case "setConditionProviderEnabled":
                return matches(result, parameters, "void", "java.lang.String",
                        "java.lang.String", "boolean", "int");
            case "addNotificationRule":
                return matches(result, parameters, "android.app.NotificationRule", "int",
                        "android.app.NotificationRule", "int");
            case "updateNotificationRule":
                return matches(result, parameters, "android.app.NotificationRule", "int",
                        "android.app.NotificationRule");
            case "removeNotificationRule":
                return matches(result, parameters, "boolean", "int", "int");
            case "notifyConditions":
                return matches(result, parameters, "void", "java.lang.String",
                        "android.service.notification.IConditionProvider",
                        "[Landroid.service.notification.Condition;");
            default:
                return false;
        }
    }

    private static boolean matches(String result, String[] actual, String expectedResult,
            String... expectedParameters) {
        if (!expectedResult.equals(result) || actual.length != expectedParameters.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameters[index].equals(actual[index])) return false;
        }
        return true;
    }
}
