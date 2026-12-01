package com.nexbox.core.fake.service.context.providers;

import android.os.Bundle;

import java.lang.reflect.Method;
import java.util.Set;

public final class SettingsProviderCallPolicy {
    private static final String PROVIDER = "android.content.IContentProvider";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String SETTINGS_SECURE_ANDROID_ID = "android_id";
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
                || layout.authority >= 0 && !"settings".equals(arguments[layout.authority])
                || !(arguments[settingIndex] instanceof String)) {
            return false;
        }
        String setting = (String) arguments[settingIndex];
        String operation = arguments[methodIndex] instanceof String ? (String) arguments[methodIndex] : "";
        return operation.startsWith("GET_")
                && frameworkSettingCapability(operation.substring(4), setting) != null;
    }

    /** Finite read capabilities shared by provider reads, registration and callback filtering. */
    public static String frameworkSettingCapability(String table, String key) {
        if ("global".equals(table) && isFrameworkGlobalKey(key)) return "framework_ui";
        if ("secure".equals(table) && isSecretDisplayKey(key)
                || "system".equals(table) && "show_password".equals(key)) return "password_display";
        // Chromium StylusWritingSettingsState; DEFAULT_INPUT_METHOD is the @Readable current
        // selection, never the enabled list, subtype history, device IME or text being entered.
        if ("secure".equals(table) && "default_input_method".equals(key)) return "input_method_selection";
        if ("system".equals(table) && "direct_writing".equals(key)) return "input_direct_writing";
        // Chromium uses global below API34 and secure from API34 onward.
        if (("secure".equals(table) || "global".equals(table))
                && "stylus_handwriting_enabled".equals(key)) return "input_handwriting";
        return null;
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
                && "settings".equals(uri.getEncodedAuthority()) && uri.isHierarchical()
                && uri.getQuery() == null && uri.getFragment() == null
                && java.util.Objects.equals(uri.getEncodedPath(), uri.getPath())
                && ("/" + String.join("/", uri.getPathSegments())).equals(uri.getPath());
    }

    /** Read-only observer routes share the same finite framework settings surface. */
    public static boolean isFrameworkObserverRead(android.net.Uri uri) {
        return frameworkObserverCapability(uri) != null;
    }

    public static String frameworkObserverCapability(android.net.Uri uri) {
        if (!isCanonicalSettingsUri(uri)) return null;
        java.util.List<String> path = uri.getPathSegments();
        if (path.size() != 2) return null;
        String table = path.get(0);
        String key = path.get(1);
        return "config".equals(table) && isPublicFrameworkConfigPrefix(key + "/")
                ? "framework_config" : frameworkSettingCapability(table, key);
    }

    public static boolean isFrameworkObserverChange(android.net.Uri observed, android.net.Uri changed) {
        if (!isFrameworkObserverRead(observed) || !isCanonicalSettingsUri(changed)) return false;
        if (!"config".equals(observed.getPathSegments().get(0))) return observed.equals(changed);
        java.util.List<String> path = changed.getPathSegments();
        return path.size() >= 2 && "config".equals(path.get(0))
                && observed.getPathSegments().get(1).equals(path.get(1));
    }

    /** Diagnostics use fixed capability names, never arbitrary authorities, paths or keys. */
    public static String observerDiagnosticCapability(android.net.Uri uri) {
        if (isLocalAccessibilityObserver(uri)) return "local_accessibility";
        String capability = frameworkObserverCapability(uri);
        if (capability != null) return capability;
        return uri != null && "settings".equals(uri.getAuthority())
                ? "unsupported_settings" : "other_content";
    }

    @SuppressWarnings("deprecation")
    public static Bundle frameworkReadExtras(Bundle extras, int guestUser, int hostUser) {
        if (extras != null) {
            if (extras.size() > 2) throw new SecurityException("Unsupported framework setting read extras");
            for (String key : extras.keySet()) {
                Object value = extras.get(key);
                if ("_user".equals(key)) {
                    if (!(value instanceof Integer) || !isCurrentUserAlias((Integer) value, guestUser, hostUser)) {
                        throw new SecurityException("Framework setting read belongs to another user");
                    }
                } else if (!"_track_generation".equals(key) || value != null) {
                    throw new SecurityException("Unsupported framework setting read extras");
                }
            }
        }
        Bundle mapped = new Bundle();
        mapped.putInt("_user", hostUser);
        // Do not request shared Settings generation memory for a single permitted key.
        return mapped;
    }

    static boolean isCurrentUserAlias(int requested, int guestUser, int hostUser) {
        return requested == guestUser || requested == hostUser || requested == -2;
    }

    @SuppressWarnings("deprecation")
    public static Bundle frameworkReadResult(Bundle systemResult) {
        if (systemResult == null || !systemResult.containsKey("value")) {
            throw new IllegalStateException("Framework setting provider returned no value result");
        }
        Object value = systemResult.get("value");
        if (value != null && !(value instanceof String)) {
            throw new IllegalStateException("Unsupported framework setting value type");
        }
        Bundle result = new Bundle();
        result.putString("value", (String) value);
        return result;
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
