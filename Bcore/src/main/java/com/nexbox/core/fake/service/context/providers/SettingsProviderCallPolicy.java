package com.nexbox.core.fake.service.context.providers;

import android.os.Bundle;

import java.lang.reflect.Method;
import java.util.Set;

public final class SettingsProviderCallPolicy {
    private static final String PROVIDER = "android.content.IContentProvider";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String SETTINGS_SECURE_ANDROID_ID = "android_id";
    private static final String GET_GLOBAL = "GET_global";
    private static final String LIST_CONFIG = "LIST_config";
    private static final String CONFIG_PREFIX = "_prefix";
    private static final String CONFIG_TRACK_GENERATION = "_track_generation";

    private SettingsProviderCallPolicy() { }

    static boolean supportsCallSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return PROVIDER.equals(declaringClass) && "call".equals(methodName)
                && BUNDLE.equals(returnType)
                && GuestProviderCallPolicy.isCallSignature(returnType, parameterTypes);
    }

    static boolean isVirtualAndroidIdCall(String declaringClass, String methodName,
            String returnType, String[] parameterTypes, Object[] arguments) {
        if (!supportsCallSignature(declaringClass, methodName, returnType, parameterTypes)
                || arguments == null || arguments.length != parameterTypes.length) {
            return false;
        }
        ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout(methodName, parameterTypes);
        int methodIndex = layout.callMethod;
        int argumentIndex = methodIndex + 1;
        return methodIndex >= 0 && argumentIndex < arguments.length
                && "GET_secure".equals(arguments[methodIndex])
                && SETTINGS_SECURE_ANDROID_ID.equals(arguments[argumentIndex]);
    }

    static boolean isFrameworkUiRead(String authority, String declaringClass,
            String methodName, String returnType, String[] parameterTypes, Object[] arguments) {
        if (!"settings".equals(authority)
                || !supportsCallSignature(declaringClass, methodName, returnType, parameterTypes)
                || arguments == null || arguments.length != parameterTypes.length) {
            return false;
        }
        ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout(methodName, parameterTypes);
        int methodIndex = layout.callMethod;
        int settingIndex = methodIndex + 1;
        if (methodIndex < 0 || settingIndex >= arguments.length - 1
                || !(arguments[settingIndex] instanceof String)) {
            return false;
        }
        String setting = (String) arguments[settingIndex];
        String operation = arguments[methodIndex] instanceof String ? (String) arguments[methodIndex] : "";
        return GET_GLOBAL.equals(operation) && isFrameworkGlobalKey(setting)
                || "GET_secure".equals(operation) && isSecretDisplayKey(setting)
                || "GET_system".equals(operation) && "show_password".equals(setting);
    }

    private static boolean isFrameworkGlobalKey(String setting) {
        return "render_shadows_in_compositor".equals(setting)
                || "device_provisioned".equals(setting)
                || "force_resizable_activities".equals(setting)
                || "animator_duration_scale".equals(setting)
                || "transition_animation_scale".equals(setting)
                || "window_animation_scale".equals(setting);
    }

    private static boolean isSecretDisplayKey(String key) {
        return "show_password_touch".equals(key) || "show_password_physical".equals(key);
    }

    public static String localAccessibilityPreference(String table, String key) {
        if ("secure".equals(table)) {
            switch (key == null ? "" : key) {
                case "enabled_accessibility_services": return "";
                case "accessibility_text_cursor_blink_interval_ms": return "500";
                case "accessibility_enabled":
                case "touch_exploration_enabled":
                case "speak_password":
                case "accessibility_display_inversion_enabled":
                case "high_text_contrast_enabled": return "0";
                default: return null;
            }
        }
        return "system".equals(table) && "touch_exploration_enabled".equals(key) ? "0" : null;
    }

    static String localAccessibilityPreference(Method method, Object[] arguments) {
        if (method == null || arguments == null
                || !supportsCallSignature(method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), parameterNames(method.getParameterTypes()))
                || arguments.length != method.getParameterCount()) return null;
        int operation = ProviderCallIdentity.layout(method).callMethod;
        if (operation < 0 || operation + 1 >= arguments.length
                || !(arguments[operation] instanceof String) || !(arguments[operation + 1] instanceof String)) return null;
        String name = (String) arguments[operation];
        return name.startsWith("GET_")
                ? localAccessibilityPreference(name.substring(4), (String) arguments[operation + 1]) : null;
    }

    public static boolean isLocalAccessibilityObserver(android.net.Uri uri) {
        if (!isCanonicalSettingsUri(uri)) return false;
        java.util.List<String> path = uri.getPathSegments();
        return path.size() == 2 && localAccessibilityPreference(path.get(0), path.get(1)) != null;
    }

    private static boolean isCanonicalSettingsUri(android.net.Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && "settings".equals(uri.getAuthority())
                && uri.getQuery() == null && uri.getFragment() == null
                && java.util.Objects.equals(uri.getEncodedPath(), uri.getPath());
    }

    /** Read-only observer routes share the same finite framework settings surface. */
    public static boolean isFrameworkObserverRead(android.net.Uri uri) {
        if (!isCanonicalSettingsUri(uri)) return false;
        java.util.List<String> path = uri.getPathSegments();
        if (path.size() != 2) return false;
        String table = path.get(0);
        String key = path.get(1);
        return "global".equals(table) && isFrameworkGlobalKey(key)
                || "secure".equals(table) && isSecretDisplayKey(key)
                || "system".equals(table) && "show_password".equals(key)
                || "config".equals(table) && isPublicFrameworkConfigPrefix(key + "/");
    }

    static boolean isFrameworkUiRead(String authority, Method method, Object[] arguments) {
        if (method == null) return false;
        return isFrameworkUiRead(authority, method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()), arguments);
    }

    @SuppressWarnings("deprecation") // Raw Bundle types distinguish malformed generation values from null.
    static boolean isFrameworkConfigListRead(String authority, String declaringClass,
            String methodName, String returnType, String[] parameterTypes, Object[] arguments) {
        if (!"settings".equals(authority)
                || !supportsCallSignature(declaringClass, methodName, returnType, parameterTypes)
                || arguments == null || arguments.length != parameterTypes.length) {
            return false;
        }
        ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout(methodName, parameterTypes);
        int methodIndex = layout.callMethod;
        int argumentIndex = methodIndex + 1;
        int extrasIndex = arguments.length - 1;
        if (methodIndex < 0 || argumentIndex >= extrasIndex
                || !LIST_CONFIG.equals(arguments[methodIndex])
                || arguments[argumentIndex] != null
                || !(arguments[extrasIndex] instanceof Bundle)) {
            return false;
        }
        Bundle extras = (Bundle) arguments[extrasIndex];
        try {
            Object prefixValue = extras.get(CONFIG_PREFIX);
            boolean tracksGeneration = extras.containsKey(CONFIG_TRACK_GENERATION);
            Object generationTracker = extras.get(CONFIG_TRACK_GENERATION);
            if (!(prefixValue instanceof String) || generationTracker != null) return false;
            return isFrameworkConfigListValuesRead(authority,
                    (String) arguments[methodIndex], (String) arguments[argumentIndex],
                    extras.keySet(), (String) prefixValue, tracksGeneration, null);
        } catch (ClassCastException malformed) {
            return false;
        }
    }

    static boolean isFrameworkConfigListValuesRead(String authority, String method,
            String argument, Set<String> extraKeys, String prefix,
            boolean tracksGeneration, String generationTracker) {
        if (!"settings".equals(authority) || !LIST_CONFIG.equals(method) || argument != null
                || extraKeys == null || extraKeys.isEmpty() || extraKeys.size() > 2
                || !extraKeys.contains(CONFIG_PREFIX)
                || !isPublicFrameworkConfigPrefix(prefix)) {
            return false;
        }
        for (String key : extraKeys) {
            if (!CONFIG_PREFIX.equals(key) && !CONFIG_TRACK_GENERATION.equals(key)) {
                return false;
            }
        }
        return tracksGeneration == extraKeys.contains(CONFIG_TRACK_GENERATION)
                && (!tracksGeneration || generationTracker == null);
    }

    private static boolean isPublicFrameworkConfigPrefix(String prefix) {
        if (prefix == null) return false;
        // SDK37 DeviceConfig.PUBLIC_NAMESPACES plus its mandatory shared applyOverrides
        // read. Keep a fixed snapshot: the public framework List can be mutated by apps.
        switch (prefix) {
            case "textclassifier/":
            case "runtime/":
            case "statsd_java/":
            case "statsd_java_boot/":
            case "selection_toolbar/":
            case "autofill/":
            case "device_policy_manager/":
            case "content_capture/":
            case "device_config_overrides/":
                return true;
            default:
                return false;
        }
    }

    static boolean isFrameworkConfigListRead(String authority, Method method,
            Object[] arguments) {
        if (method == null) return false;
        return isFrameworkConfigListRead(authority, method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()), arguments);
    }

    private static String[] parameterNames(Class<?>[] parameterTypes) {
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }
}
