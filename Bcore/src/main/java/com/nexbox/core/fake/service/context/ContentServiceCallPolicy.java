package com.nexbox.core.fake.service.context;

import android.os.SystemClock;

import java.lang.reflect.Method;
import java.util.Locale;

import com.nexbox.core.utils.Slog;

final class ContentServiceCallPolicy {
    private static final String CONTENT_SERVICE = "android.content.IContentService";
    private static final int MAX_LOGS_PER_MINUTE = 60;
    private static long logWindowStart;
    private static int logCount;

    private ContentServiceCallPolicy() { }

    static boolean isGuestHostLogOperation(String methodName) {
        return "onDbCorruption".equals(methodName);
    }

    static boolean isGuestUnvirtualizedSyncMethod(String methodName) {
        if (methodName == null) return false;
        switch (methodName) {
            case "requestSync":
            case "requestSyncAsUser":
            case "sync":
            case "syncAsUser":
            case "cancelRequest":
            case "cancelSync":
            case "cancelSyncAsUser":
            case "getSyncAdapterTypes":
            case "getSyncAdapterTypesAsUser":
            case "getSyncAdapterPackagesForAuthorityAsUser":
            case "getSyncAdapterPackageAsUser":
            case "getSyncAutomatically":
            case "getSyncAutomaticallyAsUser":
            case "setSyncAutomatically":
            case "setSyncAutomaticallyAsUser":
            case "addPeriodicSync":
            case "removePeriodicSync":
            case "getPeriodicSyncs":
            case "getIsSyncable":
            case "getIsSyncableAsUser":
            case "setIsSyncable":
            case "setIsSyncableAsUser":
            case "getMasterSyncAutomatically":
            case "getMasterSyncAutomaticallyAsUser":
            case "setMasterSyncAutomatically":
            case "setMasterSyncAutomaticallyAsUser":
            case "isSyncActive":
            case "getCurrentSyncs":
            case "getCurrentSyncsAsUser":
            case "getSyncStatus":
            case "getSyncStatusAsUser":
            case "isSyncPending":
            case "isSyncPendingAsUser":
            case "addStatusChangeListener":
            case "removeStatusChangeListener":
            case "putCache":
            case "getCache":
            case "resetTodayStats":
                return true;
            default:
                String normalizedName = methodName.toLowerCase(Locale.ROOT);
                return normalizedName.contains("sync") || normalizedName.contains("cache");
        }
    }

    static boolean isGuestUnvirtualizedSyncMethod(Method method) {
        return method != null && isGuestUnvirtualizedSyncMethod(
                method.getDeclaringClass().getName(), method.getName());
    }

    static boolean isGuestUnvirtualizedSyncMethod(String declaringClass, String methodName) {
        return CONTENT_SERVICE.equals(declaringClass)
                && isGuestUnvirtualizedSyncMethod(methodName);
    }

    static boolean isSupportedSyncDescriptor(Method method) {
        if (method == null) return false;
        Class<?>[] parameters = method.getParameterTypes();
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            names[index] = parameters[index].getName();
        }
        return isSupportedSyncDescriptor(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names);
    }

    static boolean isSupportedSyncDescriptor(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!CONTENT_SERVICE.equals(declaringClass)) return false;
        switch (methodName) {
            case "requestSync":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "android.os.Bundle",
                        "java.lang.String");
            case "sync":
                return matches(returnType, parameterTypes, "void",
                        "android.content.SyncRequest", "java.lang.String");
            case "syncAsUser":
                return matches(returnType, parameterTypes, "void",
                        "android.content.SyncRequest", "int", "java.lang.String");
            case "cancelRequest":
                return matches(returnType, parameterTypes, "void", "android.content.SyncRequest");
            case "cancelSync":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName");
            case "cancelSyncAsUser":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName", "int");
            case "getSyncAdapterTypes":
                return matches(returnType, parameterTypes, "android.content.SyncAdapterType[]");
            case "getSyncAdapterTypesAsUser":
                return matches(returnType, parameterTypes, "android.content.SyncAdapterType[]", "int");
            case "getSyncAdapterPackagesForAuthorityAsUser":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;",
                        "java.lang.String", "int");
            case "getSyncAdapterPackageAsUser":
                return matches(returnType, parameterTypes, "java.lang.String",
                        "java.lang.String", "java.lang.String", "int");
            case "getSyncAutomatically":
                return matches(returnType, parameterTypes, "boolean",
                        "android.accounts.Account", "java.lang.String");
            case "getSyncAutomaticallyAsUser":
                return matches(returnType, parameterTypes, "boolean",
                        "android.accounts.Account", "java.lang.String", "int");
            case "setSyncAutomatically":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "boolean");
            case "setSyncAutomaticallyAsUser":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "boolean", "int");
            case "addPeriodicSync":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "android.os.Bundle", "long");
            case "removePeriodicSync":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "android.os.Bundle");
            case "getPeriodicSyncs":
                return matches(returnType, parameterTypes, "java.util.List",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName");
            case "getIsSyncable":
                return matches(returnType, parameterTypes, "int",
                        "android.accounts.Account", "java.lang.String");
            case "getIsSyncableAsUser":
                return matches(returnType, parameterTypes, "int",
                        "android.accounts.Account", "java.lang.String", "int");
            case "setIsSyncable":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "int");
            case "setIsSyncableAsUser":
                return matches(returnType, parameterTypes, "void",
                        "android.accounts.Account", "java.lang.String", "int", "int");
            case "getMasterSyncAutomatically":
                return matches(returnType, parameterTypes, "boolean");
            case "getMasterSyncAutomaticallyAsUser":
                return matches(returnType, parameterTypes, "boolean", "int");
            case "setMasterSyncAutomatically":
                return matches(returnType, parameterTypes, "void", "boolean");
            case "setMasterSyncAutomaticallyAsUser":
                return matches(returnType, parameterTypes, "void", "boolean", "int");
            case "isSyncActive":
                return matches(returnType, parameterTypes, "boolean",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName");
            case "getCurrentSyncs":
                return matches(returnType, parameterTypes, "java.util.List");
            case "getCurrentSyncsAsUser":
                return matches(returnType, parameterTypes, "java.util.List", "int");
            case "getSyncStatus":
                return matches(returnType, parameterTypes, "android.content.SyncStatusInfo",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName");
            case "getSyncStatusAsUser":
                return matches(returnType, parameterTypes, "android.content.SyncStatusInfo",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName", "int");
            case "isSyncPending":
                return matches(returnType, parameterTypes, "boolean",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName");
            case "isSyncPendingAsUser":
                return matches(returnType, parameterTypes, "boolean",
                        "android.accounts.Account", "java.lang.String",
                        "android.content.ComponentName", "int");
            case "addStatusChangeListener":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.content.ISyncStatusObserver");
            case "removeStatusChangeListener":
                return matches(returnType, parameterTypes, "void",
                        "android.content.ISyncStatusObserver");
            case "putCache":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "android.net.Uri", "android.os.Bundle", "int");
            case "getCache":
                return matches(returnType, parameterTypes, "android.os.Bundle",
                        "java.lang.String", "android.net.Uri", "int");
            case "resetTodayStats":
                return matches(returnType, parameterTypes, "void");
            default:
                return false;
        }
    }

    static boolean supportsGuestStatusListenerUnregister(Method method) {
        if (method == null) return false;
        Class<?>[] parameters = method.getParameterTypes();
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            names[index] = parameters[index].getName();
        }
        return supportsGuestStatusListenerUnregister(method.getDeclaringClass().getName(),
                method.getName(),
                method.getReturnType().getName(), names);
    }

    static boolean supportsGuestStatusListenerUnregister(String methodName, String returnType,
            String... parameterTypes) {
        return supportsGuestStatusListenerUnregister(CONTENT_SERVICE, methodName, returnType,
                parameterTypes);
    }

    static boolean supportsGuestStatusListenerUnregister(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return CONTENT_SERVICE.equals(declaringClass)
                && "removeStatusChangeListener".equals(methodName) && "void".equals(returnType)
                && matches(parameterTypes, "android.content.ISyncStatusObserver");
    }

    static boolean requiresBoundGuest(boolean guestProcess, boolean appConfigBound) {
        return guestProcess && !appConfigBound;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }

    static void recordGuestRejection(String methodName, boolean identityUnavailable) {
        recordGuestRejection(methodName, identityUnavailable
                ? "guest_identity_unavailable" : "guest_host_log_boundary");
    }

    static void recordGuestSyncBackendRejection(String methodName) {
        recordGuestRejection(methodName, "guest_sync_backend_unavailable");
    }

    static void recordGuestSyncSignatureRejection(String methodName) {
        recordGuestRejection(methodName, "guest_sync_signature_unsupported");
    }

    static void recordGuestSyncListenerOwnerRejection(String methodName) {
        recordGuestRejection(methodName, "guest_sync_listener_owner_unavailable");
    }

    private static void recordGuestRejection(String methodName, String reason) {
        long now = SystemClock.elapsedRealtime();
        synchronized (ContentServiceCallPolicy.class) {
            if (now - logWindowStart >= 60_000L) {
                logWindowStart = now;
                logCount = 0;
            }
            if (logCount++ >= MAX_LOGS_PER_MINUTE) return;
        }
        try {
            Slog.w("ServiceContract", formatGuestRejection(methodName, reason));
        } catch (Throwable ignored) { }
    }

    static String formatGuestRejection(String methodName, boolean identityUnavailable) {
        return formatGuestRejection(methodName, identityUnavailable
                ? "guest_identity_unavailable" : "guest_host_log_boundary");
    }

    private static String formatGuestRejection(String methodName, String reason) {
        String safeMethod = isSafeMethodName(methodName) ? methodName : "unknown";
        String safeReason = "guest_sync_backend_unavailable".equals(reason)
                || "guest_sync_signature_unsupported".equals(reason)
                || "guest_sync_listener_owner_unavailable".equals(reason)
                ? reason : "guest_host_log_boundary".equals(reason)
                ? reason : "guest_identity_unavailable";
        return "service=ContentService method=" + safeMethod
                + " stage=rejected reason=" + safeReason;
    }

    private static boolean matches(String actualReturn, String[] actualParameters,
            String expectedReturn, String... expectedParameters) {
        return expectedReturn.equals(actualReturn) && matches(actualParameters, expectedParameters);
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }

    private static boolean isSafeMethodName(String methodName) {
        if (methodName == null || methodName.isEmpty() || methodName.length() > 64) return false;
        for (int i = 0; i < methodName.length(); i++) {
            char value = methodName.charAt(i);
            if (!(value >= 'a' && value <= 'z') && !(value >= 'A' && value <= 'Z')
                    && !(value >= '0' && value <= '9') && value != '_') return false;
        }
        return true;
    }
}
