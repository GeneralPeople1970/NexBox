package com.nexbox.core.fake.service;

import android.content.res.Configuration;

import java.lang.reflect.Method;

final class UiModeGlobalStatePolicy {
    private static final int MODE_NIGHT_CUSTOM_TYPE_UNKNOWN = -1;
    private static final int MODE_ATTENTION_THEME_OVERLAY_UNKNOWN = -1;
    private static final int FORCE_INVERT_TYPE_OFF = 0;
    private static final int FORCE_INVERT_PACKAGE_ALLOWED = 0;
    private static final int PROJECTION_TYPE_NONE = 0;

    enum Decision {
        ALLOW,
        REJECT_GLOBAL_STATE,
        REJECT_UNSUPPORTED_SIGNATURE,
        LOCAL_REGISTER,
        LOCAL_DEFAULT,
        LOCAL_CLEANUP
    }

    private UiModeGlobalStatePolicy() { }

    static Decision classify(Method method) {
        if (method == null) return Decision.ALLOW;
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) names[index] = types[index].getName();
        return classify(method.getName(), method.getReturnType().getName(), names);
    }

    static Decision classify(String methodName, String returnType, String... parameterTypes) {
        if ("addCallback".equals(methodName)) {
            return isVerifiedWriteSignature(methodName, returnType, parameterTypes)
                    ? Decision.LOCAL_REGISTER : Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isLocalCleanupMethodName(methodName)) {
            return isVerifiedCleanupSignature(methodName, returnType, parameterTypes)
                    ? Decision.LOCAL_CLEANUP : Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isWriteMethodName(methodName)) {
            if (isVerifiedWriteSignature(methodName, returnType, parameterTypes)) {
                return Decision.REJECT_GLOBAL_STATE;
            }
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isQueryMethodName(methodName)) {
            if (isFrameworkQuerySignature(methodName, returnType, parameterTypes)) {
                return Decision.LOCAL_DEFAULT;
            }
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isManagedMethodFamily(methodName)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return Decision.ALLOW;
    }

    static boolean isWriteMethodName(String methodName) {
        switch (methodName) {
            case "addCallback":
            case "enableCarMode":
            case "disableCarMode":
            case "disableCarModeByCallingPackage":
            case "setNightMode":
            case "setApplicationNightMode":
            case "setNightModeCustomType":
            case "setNightModeActivatedForCustomMode":
            case "setNightModeActivated":
            case "setCustomNightModeStart":
            case "setCustomNightModeEnd":
            case "setAttentionModeThemeOverlay":
            case "setForceInvertOverrideState":
            case "setForceInvertOverrideStateForApp":
            case "addOnProjectionStateChangedListener":
            case "requestProjection":
            case "releaseProjection":
                return true;
            default:
                return false;
        }
    }

    private static boolean isLocalCleanupMethodName(String methodName) {
        return "removeCallback".equals(methodName)
                || "removeOnProjectionStateChangedListener".equals(methodName);
    }

    private static boolean isManagedMethodFamily(String methodName) {
        if (methodName == null) return false;
        return methodName.contains("Mode")
                || methodName.contains("Projection")
                || methodName.contains("ForceInvert")
                || methodName.contains("Contrast")
                || methodName.contains("AttentionMode");
    }

    static boolean isQueryMethodName(String methodName) {
        switch (methodName) {
            case "getNightMode":
            case "getCurrentModeType":
            case "getNightModeCustomType":
            case "isUiModeLocked":
            case "isNightModeLocked":
            case "getAttentionModeThemeOverlay":
            case "getCustomNightModeStart":
            case "getCustomNightModeEnd":
            case "getContrast":
            case "getForceInvertState":
            case "getForceInvertOverrideState":
            case "getAllForceInvertAlwaysDisableApps":
            case "getProjectingPackages":
            case "getActiveProjectionTypes":
                return true;
            default:
                return false;
        }
    }

    private static boolean isVerifiedWriteSignature(String method, String result,
            String... parameters) {
        switch (method) {
            case "addCallback":
                return matches(result, parameters, "void", "android.app.IUiModeManagerCallback")
                        || matches(result, parameters, "void",
                                "android.app.IUiModeManagerCallback", "int");
            case "enableCarMode":
                return matches(result, parameters, "void", "int", "int", "java.lang.String");
            case "disableCarModeByCallingPackage":
                return matches(result, parameters, "void", "int", "java.lang.String");
            case "setNightMode":
            case "setApplicationNightMode":
            case "setNightModeCustomType":
                return matches(result, parameters, "void", "int");
            case "setNightModeActivatedForCustomMode":
                return matches(result, parameters, "boolean", "int", "boolean");
            case "setNightModeActivated":
                return matches(result, parameters, "boolean", "boolean");
            case "setCustomNightModeStart":
            case "setCustomNightModeEnd":
                return matches(result, parameters, "void", "long");
            case "setAttentionModeThemeOverlay":
                return matches(result, parameters, "void", "int");
            case "setForceInvertOverrideState":
                return matches(result, parameters, "boolean", "int", "java.lang.String", "int");
            case "setForceInvertOverrideStateForApp":
                return matches(result, parameters, "boolean", "java.lang.String", "int", "int");
            case "requestProjection":
                return matches(result, parameters, "boolean", "android.os.IBinder", "int",
                        "java.lang.String");
            case "releaseProjection":
                return matches(result, parameters, "boolean", "int", "java.lang.String");
            case "addOnProjectionStateChangedListener":
                return matches(result, parameters, "void",
                        "android.app.IOnProjectionStateChangedListener", "int");
            case "disableCarMode":
                return false;
            default:
                return false;
        }
    }

    private static boolean isVerifiedCleanupSignature(String method, String result,
            String... parameters) {
        switch (method) {
            case "removeCallback":
                return matches(result, parameters, "void",
                        "android.app.IUiModeManagerCallback")
                        || matches(result, parameters, "void",
                                "android.app.IUiModeManagerCallback", "int");
            case "removeOnProjectionStateChangedListener":
                return matches(result, parameters, "void",
                        "android.app.IOnProjectionStateChangedListener");
            default:
                return false;
        }
    }

    private static boolean isFrameworkQuerySignature(String method, String result,
            String... parameters) {
        switch (method) {
            case "getNightMode":
                return matches(result, parameters, "int", "int");
            case "getCurrentModeType":
                return matches(result, parameters, "int", "int");
            case "getNightModeCustomType":
            case "getAttentionModeThemeOverlay":
                return matches(result, parameters, "int");
            case "isUiModeLocked":
            case "isNightModeLocked":
                return matches(result, parameters, "boolean");
            case "getCustomNightModeStart":
            case "getCustomNightModeEnd":
                return matches(result, parameters, "long");
            case "getContrast":
                return matches(result, parameters, "float", "int");
            case "getForceInvertState":
                return matches(result, parameters, "int", "int");
            case "getForceInvertOverrideState":
                return matches(result, parameters, "int", "int", "java.lang.String");
            case "getAllForceInvertAlwaysDisableApps":
                return matches(result, parameters, "java.util.List", "int");
            case "getProjectingPackages":
                return matches(result, parameters, "java.util.List", "int");
            case "getActiveProjectionTypes":
                return matches(result, parameters, "int");
            default:
                return false;
        }
    }

    static Object localDefault(Method method) {
        String name = method.getName();
        switch (name) {
            case "getNightMode":
                return android.app.UiModeManager.MODE_NIGHT_NO;
            case "getCurrentModeType":
                return Configuration.UI_MODE_TYPE_NORMAL;
            case "getNightModeCustomType":
                return MODE_NIGHT_CUSTOM_TYPE_UNKNOWN;
            case "isUiModeLocked":
            case "isNightModeLocked":
                return true;
            case "getAttentionModeThemeOverlay":
                return MODE_ATTENTION_THEME_OVERLAY_UNKNOWN;
            case "getCustomNightModeStart":
            case "getCustomNightModeEnd":
                return 0L;
            case "getContrast":
                return 0f;
            case "getForceInvertState":
                return FORCE_INVERT_TYPE_OFF;
            case "getForceInvertOverrideState":
                return FORCE_INVERT_PACKAGE_ALLOWED;
            case "getAllForceInvertAlwaysDisableApps":
            case "getProjectingPackages":
                return java.util.Collections.emptyList();
            case "getActiveProjectionTypes":
                return PROJECTION_TYPE_NONE;
            default:
                throw new IllegalArgumentException("No UiModeManager query default: " + name);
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
