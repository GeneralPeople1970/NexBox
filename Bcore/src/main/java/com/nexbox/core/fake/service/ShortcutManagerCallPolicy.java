package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Arrays;

final class ShortcutManagerCallPolicy {
    private static final String STRING = "java.lang.String";
    private static final String INT = "int";
    private static final String LIST = "java.util.List";
    private static final String SLICE = "android.content.pm.ParceledListSlice";
    private static final String INTENT_FILTER = "android.content.IntentFilter";
    private static final String SHORTCUT = "android.content.pm.ShortcutInfo";
    private static final String INTENT_SENDER = "android.content.IntentSender";
    private static final String CHAR_SEQUENCE = "java.lang.CharSequence";
    private static final String ANDROID_FUTURE = "com.android.internal.infra.AndroidFuture";

    private ShortcutManagerCallPolicy() { }

    static boolean isGuestLocalRead(String name, String returnType, String... parameterTypes) {
        switch (name) {
            case "getShortcuts":
                return matches(returnType, parameterTypes, SLICE, STRING, INT, INT);
            case "getDynamicShortcuts":
            case "getManifestShortcuts":
            case "getPinnedShortcuts":
                return matches(returnType, parameterTypes, SLICE, STRING, INT);
            case "getShareTargets":
                return matches(returnType, parameterTypes, SLICE, STRING, INTENT_FILTER, INT);
            case "hasShareTargets":
                return matches(returnType, parameterTypes, "boolean", STRING, STRING, INT);
            case "isRequestPinItemSupported":
                return matches(returnType, parameterTypes, "boolean", STRING, INT, INT);
            case "getRemainingCallCount":
                return matches(returnType, parameterTypes, "int", STRING, INT);
            case "getRateLimitResetTime":
                return matches(returnType, parameterTypes, "long", STRING, INT);
            default:
                return false;
        }
    }

    static boolean isUnsupportedAsyncResultMethod(Method method) {
        if (method == null) return false;
        String[] parameters = new String[method.getParameterTypes().length];
        for (int index = 0; index < parameters.length; index++) {
            parameters[index] = method.getParameterTypes()[index].getName();
        }
        if ("requestPinShortcut".equals(method.getName())) {
            return matches(method.getReturnType().getName(), parameters, "void", STRING,
                    SHORTCUT, INTENT_SENDER, INT, ANDROID_FUTURE);
        }
        if ("createShortcutResultIntent".equals(method.getName())) {
            return matches(method.getReturnType().getName(), parameters, "void", STRING,
                    SHORTCUT, INT, ANDROID_FUTURE);
        }
        return false;
    }

    static boolean isVirtualShortcutStoreMutation(Method method) {
        if (method == null) return false;
        String[] parameters = new String[method.getParameterTypes().length];
        for (int index = 0; index < parameters.length; index++) {
            parameters[index] = method.getParameterTypes()[index].getName();
        }
        return isVirtualShortcutStoreMutation(method.getName(), method.getReturnType().getName(),
                parameters);
    }

    static boolean isVirtualShortcutStoreMutation(String name, String returnType,
            String... parameterTypes) {
        if ("setDynamicShortcuts".equals(name) || "addDynamicShortcuts".equals(name)
                || "updateShortcuts".equals(name)) {
            return matches(returnType, parameterTypes, "boolean", STRING, SLICE, INT);
        }
        return "pushDynamicShortcut".equals(name)
                && matches(returnType, parameterTypes, "void", STRING, SHORTCUT, INT);
    }

    static boolean isGuestUnvirtualizedVoidMutation(String name, String returnType,
            String... parameterTypes) {
        if ("removeDynamicShortcuts".equals(name)
                || "removeLongLivedShortcuts".equals(name)
                || "enableShortcuts".equals(name)) {
            return matches(returnType, parameterTypes, "void", STRING, LIST, INT);
        }
        if ("removeAllDynamicShortcuts".equals(name)) {
            return matches(returnType, parameterTypes, "void", STRING, INT);
        }
        if ("disableShortcuts".equals(name)) {
            return matches(returnType, parameterTypes, "void", STRING, LIST,
                    CHAR_SEQUENCE, INT, INT);
        }
        return "reportShortcutUsed".equals(name)
                && matches(returnType, parameterTypes, "void", STRING, STRING, INT);
    }

    static Object[] rewriteGuestArguments(String name, String returnType, String[] parameterTypes,
            Object[] args, String guestPackage, String hostPackage) {
        return rewriteGuestArguments(name, returnType, parameterTypes, args, guestPackage,
                hostPackage, 0);
    }

    static Object[] rewriteGuestArguments(String name, String returnType, String[] parameterTypes,
            Object[] args, String guestPackage, String hostPackage, int hostUserId) {
        if (parameterTypes == null || args == null || parameterTypes.length != args.length) {
            throw new UnsupportedOperationException("Unsupported guest ShortcutManager signature");
        }

        int userIdIndex = userIdIndex(name, returnType, parameterTypes);
        int callerPackageIndex = callerPackageIndex(name, returnType, parameterTypes);
        boolean userScopedWithoutCaller = isKnownUserScopedWithoutCaller(
                name, returnType, parameterTypes);
        if (userIdIndex >= 0 && callerPackageIndex < 0 && !userScopedWithoutCaller) {
            rejectUnsupportedSignature(name, parameterTypes);
        }
        if (userIdIndex < 0 && (callerPackageIndex >= 0
                || !isKnownUnscopedMethod(name, returnType, parameterTypes))) {
            rejectUnsupportedSignature(name, parameterTypes);
        }

        Object[] rewritten = args;
        if (userIdIndex >= 0) {
            if (hostUserId < 0 || userIdIndex >= args.length
                    || !(args[userIdIndex] instanceof Integer)) {
                throw new UserScopeException(
                        "ShortcutManager user identity is unavailable");
            }
            int requestedUserId = (Integer) args[userIdIndex];
            if (requestedUserId != 0 && requestedUserId != hostUserId) {
                throw new UserScopeException(
                        "ShortcutManager user must be the current host Android user");
            }
            if (requestedUserId == 0 && hostUserId != 0) {
                rewritten = args.clone();
                rewritten[userIdIndex] = hostUserId;
            }
        }

        if (callerPackageIndex >= 0) {
            if (guestPackage == null || guestPackage.isEmpty()
                    || hostPackage == null || hostPackage.isEmpty()
                    || !guestPackage.equals(args[callerPackageIndex])) {
                throw new SecurityException("ShortcutManager caller package does not match the current guest");
            }
            if (rewritten == args) rewritten = args.clone();
            rewritten[callerPackageIndex] = hostPackage;
            return rewritten;
        }

        return rewritten;
    }

    private static int callerPackageIndex(String name, String returnType, String[] parameters) {
        switch (name) {
            case "getShortcuts":
                return matches(returnType, parameters, SLICE, STRING, INT, INT) ? 0 : -1;
            case "getDynamicShortcuts":
            case "getManifestShortcuts":
            case "getPinnedShortcuts":
                return matches(returnType, parameters, SLICE, STRING, INT) ? 0 : -1;
            case "setDynamicShortcuts":
            case "addDynamicShortcuts":
            case "updateShortcuts":
                return matches(returnType, parameters, "boolean", STRING, SLICE, INT) ? 0 : -1;
            case "removeDynamicShortcuts":
            case "removeLongLivedShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST, INT) ? 0 : -1;
            case "removeAllDynamicShortcuts":
                return matches(returnType, parameters, "void", STRING, INT) ? 0 : -1;
            case "disableShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST,
                        CHAR_SEQUENCE, INT, INT) ? 0 : -1;
            case "enableShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST, INT) ? 0 : -1;
            case "getMaxShortcutCountPerActivity":
            case "getIconMaxDimensions":
                return matches(returnType, parameters, "int", STRING, INT) ? 0 : -1;
            case "getRemainingCallCount":
                return matches(returnType, parameters, "int", STRING, INT) ? 0 : -1;
            case "getRateLimitResetTime":
                return matches(returnType, parameters, "long", STRING, INT) ? 0 : -1;
            case "reportShortcutUsed":
                return matches(returnType, parameters, "void", STRING, STRING, INT) ? 0 : -1;
            case "requestPinShortcut":
                return matches(returnType, parameters, "boolean", STRING, SHORTCUT,
                                INTENT_SENDER, INT)
                        || matches(returnType, parameters, "void", STRING, SHORTCUT,
                                INTENT_SENDER, INT, ANDROID_FUTURE) ? 0 : -1;
            case "createShortcutResultIntent":
                return matches(returnType, parameters, "android.content.Intent",
                                STRING, SHORTCUT, INT)
                        || matches(returnType, parameters, "void", STRING, SHORTCUT, INT,
                                ANDROID_FUTURE) ? 0 : -1;
            case "pushDynamicShortcut":
                return matches(returnType, parameters, "void", STRING, SHORTCUT, INT) ? 0 : -1;
            case "isRequestPinItemSupported":
                return matches(returnType, parameters, "boolean", STRING, INT, INT) ? 0 : -1;
            case "getShareTargets":
                return matches(returnType, parameters, SLICE, STRING, INTENT_FILTER, INT) ? 0 : -1;
            case "hasShareTargets":
                return matches(returnType, parameters, "boolean", STRING, STRING, INT) ? 0 : -1;
            default:
                return -1;
        }
    }

    private static boolean isKnownUnscopedMethod(String name, String returnType, String[] parameters) {
        return ("getInterfaceVersion".equals(name) && matches(returnType, parameters, "int"))
                || ("getInterfaceHash".equals(name) && matches(returnType, parameters, STRING));
    }

    private static boolean isKnownUserScopedWithoutCaller(String name, String returnType,
            String[] parameters) {
        return "isRequestPinItemSupported".equals(name)
                && matches(returnType, parameters, "boolean", INT, INT);
    }

    private static int userIdIndex(String name, String returnType, String[] parameters) {
        switch (name) {
            case "getShortcuts":
                return matches(returnType, parameters, SLICE, STRING, INT, INT) ? 2 : -1;
            case "getDynamicShortcuts":
            case "getManifestShortcuts":
            case "getPinnedShortcuts":
                return matches(returnType, parameters, SLICE, STRING, INT) ? 1 : -1;
            case "setDynamicShortcuts":
            case "addDynamicShortcuts":
            case "updateShortcuts":
                return matches(returnType, parameters, "boolean", STRING, SLICE, INT) ? 2 : -1;
            case "removeDynamicShortcuts":
            case "removeLongLivedShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST, INT) ? 2 : -1;
            case "removeAllDynamicShortcuts":
                return matches(returnType, parameters, "void", STRING, INT) ? 1 : -1;
            case "disableShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST,
                        CHAR_SEQUENCE, INT, INT) ? 4 : -1;
            case "enableShortcuts":
                return matches(returnType, parameters, "void", STRING, LIST, INT) ? 2 : -1;
            case "getMaxShortcutCountPerActivity":
            case "getIconMaxDimensions":
            case "getRemainingCallCount":
                return matches(returnType, parameters, "int", STRING, INT) ? 1 : -1;
            case "getRateLimitResetTime":
                return matches(returnType, parameters, "long", STRING, INT) ? 1 : -1;
            case "reportShortcutUsed":
                return matches(returnType, parameters, "void", STRING, STRING, INT) ? 2 : -1;
            case "requestPinShortcut":
                return matches(returnType, parameters, "boolean", STRING, SHORTCUT,
                                INTENT_SENDER, INT)
                        || matches(returnType, parameters, "void", STRING, SHORTCUT,
                                INTENT_SENDER, INT, ANDROID_FUTURE) ? 3 : -1;
            case "createShortcutResultIntent":
                return matches(returnType, parameters, "android.content.Intent",
                                STRING, SHORTCUT, INT)
                        || matches(returnType, parameters, "void", STRING, SHORTCUT, INT,
                                ANDROID_FUTURE) ? 2 : -1;
            case "pushDynamicShortcut":
                return matches(returnType, parameters, "void", STRING, SHORTCUT, INT) ? 2 : -1;
            case "isRequestPinItemSupported":
                if (matches(returnType, parameters, "boolean", STRING, INT, INT)) return 1;
                return matches(returnType, parameters, "boolean", INT, INT) ? 0 : -1;
            case "getShareTargets":
                return matches(returnType, parameters, SLICE, STRING, INTENT_FILTER, INT) ? 2 : -1;
            case "hasShareTargets":
                return matches(returnType, parameters, "boolean", STRING, STRING, INT) ? 2 : -1;
            default:
                return -1;
        }
    }

    private static void rejectUnsupportedSignature(String name, String[] parameterTypes) {
        for (String parameterType : parameterTypes) {
            if (STRING.equals(parameterType)) {
                throw new UnsupportedOperationException(
                        "Unsupported guest ShortcutManager string signature");
            }
        }
        throw new UnsupportedOperationException(
                "Unsupported guest ShortcutManager method: " + name);
    }

    static final class UserScopeException extends SecurityException {
        UserScopeException(String message) {
            super(message);
        }
    }

    private static boolean matches(String returnType, String[] actual, String expectedReturn,
            String... expectedParameters) {
        return expectedReturn.equals(returnType) && Arrays.equals(actual, expectedParameters);
    }
}
