package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

/** Explicit platform signatures admitted to the virtual clipboard; never calls system clipboard. */
final class ClipboardCallPolicy {
    private static final String CLIPBOARD_SERVICE = "android.content.IClipboard";

    private ClipboardCallPolicy() { }

    static boolean isClipboardServiceDescriptor(String declaringClass) {
        return CLIPBOARD_SERVICE.equals(declaringClass);
    }

    static boolean isClipboardRead(String method) {
        switch (method) {
            case "getUserPrimaryClip":
            case "getPrimaryClip":
            case "getPrimaryClipDescription":
            case "hasPrimaryClip":
            case "hasClipboardText":
                return true;
            default:
                return false;
        }
    }

    static boolean mayDeliverClipboardChange(boolean virtualClipboardBackendAvailable,
            boolean owningCoreCaller, boolean ownerLifetimeMatches,
            boolean guestHasTopResumedActivity) {
        return virtualClipboardBackendAvailable && owningCoreCaller && ownerLifetimeMatches
                && guestHasTopResumedActivity;
    }

    static void requireDefaultDevice(Method method, Object[] args) {
        Class<?>[] types = method.getParameterTypes();
        if (types.length >= 2 && types[types.length - 1] == int.class
                && types[types.length - 2] == int.class
                && (!(args[args.length - 1] instanceof Integer) || (Integer) args[args.length - 1] != 0)) {
            throw new SecurityException("Virtual clipboard device is unsupported");
        }
    }

    static boolean exposeGuestWrapper(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }

    static boolean isSupportedGuestCall(Method method, boolean identityMapped) {
        String name = method.getName();
        Class<?>[] types = method.getParameterTypes();
        if (!identityMapped) {
            return "removePrimaryClipChangedListener".equals(name)
                    && method.getReturnType() == void.class
                    && types.length == 1
                    && "android.content.IOnPrimaryClipChangedListener".equals(types[0].getName());
        }
        if ("setPrimaryClipAsPackage".equals(name) || "getPrimaryClipSource".equals(name)) return false;
        if ("getUserPrimaryClip".equals(name)) {
            return "android.content.ClipData".equals(method.getReturnType().getName())
                    && isUserPrimaryClipSignature(types);
        }
        int packageIndex = firstString(types);
        if (packageIndex < 0 || !hasSupportedIdentityTail(types, packageIndex)) return false;
        switch (name) {
            case "setPrimaryClip":
                return method.getReturnType() == void.class && packageIndex == 1
                        && "android.content.ClipData".equals(types[0].getName());
            case "clearPrimaryClip":
                return method.getReturnType() == void.class && packageIndex == 0;
            case "getPrimaryClip":
                return "android.content.ClipData".equals(method.getReturnType().getName())
                        && packageIndex == 0;
            case "getPrimaryClipDescription":
                return "android.content.ClipDescription".equals(method.getReturnType().getName())
                        && packageIndex == 0;
            case "hasPrimaryClip":
            case "hasClipboardText":
                return method.getReturnType() == boolean.class && packageIndex == 0;
            case "addPrimaryClipChangedListener":
            case "removePrimaryClipChangedListener":
                return method.getReturnType() == void.class && packageIndex == 1
                        && "android.content.IOnPrimaryClipChangedListener".equals(types[0].getName());
            default:
                return false;
        }
    }

    static boolean isSharedClipboardMutation(Method method) {
        if (method == null) return false;
        String name = method.getName();
        return ("setPrimaryClip".equals(name) || "clearPrimaryClip".equals(name))
                && isSupportedGuestCall(method, true);
    }

    static boolean isClipboardListenerRegistration(String methodName) {
        return "addPrimaryClipChangedListener".equals(methodName);
    }

    static boolean requiresVirtualClipboardBackend(Method method) {
        if (method == null || !isSupportedGuestCall(method, true)) return false;
        String name = method.getName();
        return isClipboardRead(name) || isSharedClipboardMutation(method)
                || isClipboardListenerRegistration(name);
    }

    static boolean mayRemoveClipboardListener(boolean localToCurrentProcess,
            boolean registeredByCurrentOwner) {
        return localToCurrentProcess && registeredByCurrentOwner;
    }

    static boolean rewrite(Method method, Object[] args, String hostPackage, int guestUserId, int hostUserId) {
        if (args == null || hostPackage == null || hostPackage.isEmpty()
                || guestUserId < 0 || hostUserId < 0) return false;
        Class<?>[] types = method.getParameterTypes();
        if (types.length != args.length) return false;
        switch (method.getName()) {
            case "getUserPrimaryClip":
                // MIUI uses a separate Binder read for a user-initiated paste. It must keep
                // that API's permission/interaction semantics, with the same transport
                // identity as getPrimaryClip; never retry it through the ordinary read.
                if (!isUserPrimaryClipSignature(types)) return false;
                break;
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
                return false; // Never reinterpret an unknown/vendor method's arbitrary strings or IDs.
        }
        int packageIndex = firstString(types);
        // Old remove-listener calls have only the listener Binder, and no calling identity.
        if (packageIndex < 0) return false;

        // Android 12+ adds attributionTag immediately after callingPackage. Guest tags are
        // not declared by the host; do not pass them to AppOps under a different package.
        int afterPackage = packageIndex + 1;
        int attributionIndex = -1;
        if (afterPackage < types.length && types[afterPackage] == String.class) {
            attributionIndex = afterPackage;
            afterPackage++;
        }
        // Android 9+ has userId after the identity; Android 14+ adds deviceId after userId.
        // Only the Android user is mapped. Do not confuse a virtual device or source package
        // (setPrimaryClipAsPackage) with the virtual container profile.
        int userIndex = -1;
        if (afterPackage < types.length && afterPackage < args.length && types[afterPackage] == int.class) {
            if (!(args[afterPackage] instanceof Integer)) return false;
            int requestedUser = (Integer) args[afterPackage];
            if (requestedUser != guestUserId && requestedUser != -2 && requestedUser != hostUserId) {
                throw new SecurityException("Guest clipboard call targets another Android user");
            }
            if (requestedUser != hostUserId) userIndex = afterPackage;
        }

        // Validate the complete identity before changing the argument array. A rejected
        // cross-user request must not leave a partially rewritten package or attribution.
        args[packageIndex] = hostPackage;
        if (attributionIndex >= 0) args[attributionIndex] = null;
        if (userIndex >= 0) args[userIndex] = hostUserId;
        return true;
    }

    private static int firstString(Class<?>[] types) {
        for (int i = 0; i < types.length; i++) {
            if (types[i] == String.class) return i;
        }
        return -1;
    }

    private static boolean hasSupportedIdentityTail(Class<?>[] types, int packageIndex) {
        int tailLength = types.length - packageIndex;
        if (tailLength == 1) return true;
        if (tailLength == 2) {
            return types[packageIndex + 1] == int.class;
        }
        if (tailLength == 3) {
            return types[packageIndex + 1] == String.class
                    && types[packageIndex + 2] == int.class;
        }
        return tailLength == 4 && types[packageIndex + 1] == String.class
                && types[packageIndex + 2] == int.class && types[packageIndex + 3] == int.class;
    }

    private static boolean isUserPrimaryClipSignature(Class<?>[] types) {
        if (types.length < 2 || types[0] != String.class) return false;
        int userIndex = types[1] == String.class ? 2 : 1;
        return userIndex < types.length && types[userIndex] == int.class
                && (types.length == userIndex + 1
                || (types.length == userIndex + 2 && types[userIndex + 1] == int.class));
    }
}
