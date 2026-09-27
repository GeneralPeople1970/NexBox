package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

/** Version-aware Binder identity mapping, deliberately independent of clipboard payloads. */
final class ClipboardCallPolicy {
    private ClipboardCallPolicy() { }

    static void rewrite(Method method, Object[] args, String hostPackage, int hostUserId) {
        if (args == null || hostPackage == null || hostPackage.isEmpty()) return;
        switch (method.getName()) {
            case "setPrimaryClip":
            case "setPrimaryClipAsPackage":
            case "clearPrimaryClip":
            case "getPrimaryClip":
            case "getPrimaryClipDescription":
            case "hasPrimaryClip":
            case "hasClipboardText":
            case "addPrimaryClipChangedListener":
            case "removePrimaryClipChangedListener":
            case "getPrimaryClipSource":
                break;
            default:
                return; // Never reinterpret an unknown/vendor method's arbitrary strings or IDs.
        }
        Class<?>[] types = method.getParameterTypes();
        int packageIndex = -1;
        for (int i = 0; i < types.length && i < args.length; i++) {
            if (types[i] == String.class) {
                packageIndex = i;
                break;
            }
        }
        // Old remove-listener calls have only the listener Binder, and no calling identity.
        if (packageIndex < 0) return;
        args[packageIndex] = hostPackage;

        // Android 12+ adds attributionTag immediately after callingPackage. Guest tags are
        // not declared by the host; do not pass them to AppOps under a different package.
        int afterPackage = packageIndex + 1;
        if (afterPackage < types.length && afterPackage < args.length && types[afterPackage] == String.class) {
            args[afterPackage] = null;
            afterPackage++;
        }
        // Android 9+ has userId after the identity; Android 14+ adds deviceId after userId.
        // Only the Android user is mapped. Do not confuse a virtual device or source package
        // (setPrimaryClipAsPackage) with the virtual container profile.
        if (afterPackage < types.length && afterPackage < args.length && types[afterPackage] == int.class) {
            args[afterPackage] = hostUserId;
        }
    }
}
