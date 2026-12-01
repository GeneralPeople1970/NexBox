package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Process;
import android.os.RemoteException;
import android.os.UserHandle;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

final class LauncherAppsCallPolicy {
    private static final String STRING = "java.lang.String";
    private static final String USER_HANDLE = "android.os.UserHandle";
    private static final String COMPONENT = "android.content.ComponentName";
    private static final String BINDER = "android.os.IBinder";
    private static final String APP_THREAD = "android.app.IApplicationThread";
    private static final String RECT = "android.graphics.Rect";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String SESSION_INFO = "android.content.pm.PackageInstaller$SessionInfo";
    private static final String SHORTCUT_QUERY = "android.content.pm.ShortcutQueryWrapper";
    private static final String PARCELED_LIST = "android.content.pm.ParceledListSlice";
    private static final String APPS_CHANGED_LISTENER =
            "android.content.pm.IOnAppsChangedListener";
    private static final String PACKAGE_INSTALLER_CALLBACK =
            "android.content.pm.IPackageInstallerCallback";
    private static final String SHORTCUT_CHANGE_CALLBACK =
            "android.content.pm.IShortcutChangeCallback";
    private static final String APPS_CHANGED_DESCRIPTOR =
            "android.content.pm.IOnAppsChangedListener";
    private static final String LIST = "java.util.List";

    enum HostNamespaceDecision {
        ALLOW,
        LOCAL_EMPTY,
        LOCAL_EMPTY_MAP,
        LOCAL_NULL,
        LOCAL_FALSE,
        LOCAL_NOOP,
        REJECT
    }

    private LauncherAppsCallPolicy() { }

    static HostNamespaceDecision hostNamespaceDecision(Method method) {
        if (method == null) return HostNamespaceDecision.REJECT;
        String name = method.getName();
        if (!"getLauncherActivities".equals(name)
                && !"getAllSessions".equals(name)
                && !"getShortcuts".equals(name)
                && !"getAvailableShortcuts".equals(name)
                && !"getShortcutIntent".equals(name)
                && !"getShortcutIconFd".equals(name)
                && !"getShortcutIconUri".equals(name)
                && !"hasShortcutHostPermission".equals(name)
                && !"getAppMarketActivityIntent".equals(name)
                && !"getActivityOverrides".equals(name)
                && !"getActivityLaunchIntentForAllApps".equals(name)
                && !"getShortcutConfigActivities".equals(name)
                && !"getShortcutConfigActivityIntent".equals(name)
                && !"isPackageEnabled".equals(name)
                && !"isActivityEnabled".equals(name)
                && !"getSuspendedPackageLauncherExtras".equals(name)
                && !"shouldHideFromSuggestions".equals(name)
                && !"startActivityAsUser".equals(name)
                && !"startSessionDetailsActivityAsUser".equals(name)
                && !"showAppDetailsAsUser".equals(name)
                && !"addOnAppsChangedListener".equals(name)
                && !"removeOnAppsChangedListener".equals(name)
                && !"startShortcut".equals(name)
                && !"pinShortcuts".equals(name)
                && !"cacheShortcuts".equals(name)
                && !"uncacheShortcuts".equals(name)
                && !"registerPackageInstallerCallback".equals(name)
                && !"registerShortcutChangeCallback".equals(name)
                && !"unregisterShortcutChangeCallback".equals(name)) {
            return HostNamespaceDecision.ALLOW;
        }
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterTypeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypeNames[index] = parameterTypes[index].getName();
        }
        return hostNamespaceDecision(name, method.getReturnType().getName(), parameterTypeNames);
    }

    static HostNamespaceDecision hostNamespaceDecision(String name, String returnType,
            String... parameterTypes) {
        if (name == null || parameterTypes == null) return HostNamespaceDecision.REJECT;
        if ("getLauncherActivities".equals(name)) {
            return "android.content.pm.ParceledListSlice".equals(returnType)
                    && matches(parameterTypes, STRING, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getAllSessions".equals(name)) {
            return "android.content.pm.ParceledListSlice".equals(returnType)
                    && matches(parameterTypes, STRING)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getActivityLaunchIntentForAllApps".equals(name)) {
            return PARCELED_LIST.equals(returnType)
                    && matches(parameterTypes, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getShortcutConfigActivities".equals(name)) {
            return PARCELED_LIST.equals(returnType)
                    && matches(parameterTypes, STRING, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getActivityOverrides".equals(name)) {
            return "java.util.Map".equals(returnType)
                    && matches(parameterTypes, STRING, "int")
                    ? HostNamespaceDecision.LOCAL_EMPTY_MAP : HostNamespaceDecision.REJECT;
        }
        if ("getShortcuts".equals(name)) {
            return PARCELED_LIST.equals(returnType)
                    && matches(parameterTypes, STRING, SHORTCUT_QUERY, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getAvailableShortcuts".equals(name)) {
            return PARCELED_LIST.equals(returnType)
                    && matches(parameterTypes, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_EMPTY : HostNamespaceDecision.REJECT;
        }
        if ("getAppMarketActivityIntent".equals(name)) {
            return "android.content.IntentSender".equals(returnType)
                    && matches(parameterTypes, STRING, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("getShortcutConfigActivityIntent".equals(name)) {
            return "android.content.IntentSender".equals(returnType)
                    && matches(parameterTypes, STRING, COMPONENT, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("getSuspendedPackageLauncherExtras".equals(name)) {
            return BUNDLE.equals(returnType)
                    && matches(parameterTypes, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("getShortcutIntent".equals(name)) {
            return "android.app.PendingIntent".equals(returnType)
                    && matches(parameterTypes, STRING, STRING, STRING, BUNDLE, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("getShortcutIconFd".equals(name)) {
            return "android.os.ParcelFileDescriptor".equals(returnType)
                    && matches(parameterTypes, STRING, STRING, STRING, "int")
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("getShortcutIconUri".equals(name)) {
            return STRING.equals(returnType)
                    && matches(parameterTypes, STRING, STRING, STRING, "int")
                    ? HostNamespaceDecision.LOCAL_NULL : HostNamespaceDecision.REJECT;
        }
        if ("hasShortcutHostPermission".equals(name)) {
            return "boolean".equals(returnType) && matches(parameterTypes, STRING)
                    ? HostNamespaceDecision.LOCAL_FALSE : HostNamespaceDecision.REJECT;
        }
        if ("isPackageEnabled".equals(name)) {
            return "boolean".equals(returnType)
                    && matches(parameterTypes, STRING, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_FALSE : HostNamespaceDecision.REJECT;
        }
        if ("isActivityEnabled".equals(name)) {
            return "boolean".equals(returnType)
                    && matches(parameterTypes, STRING, COMPONENT, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_FALSE : HostNamespaceDecision.REJECT;
        }
        if ("shouldHideFromSuggestions".equals(name)) {
            return "boolean".equals(returnType)
                    && matches(parameterTypes, STRING, USER_HANDLE)
                    ? HostNamespaceDecision.LOCAL_FALSE : HostNamespaceDecision.REJECT;
        }
        if ("startActivityAsUser".equals(name)
                || "startSessionDetailsActivityAsUser".equals(name)
                || "showAppDetailsAsUser".equals(name)
                || "addOnAppsChangedListener".equals(name)) {
            return HostNamespaceDecision.REJECT;
        }
        if ("removeOnAppsChangedListener".equals(name)) {
            return "void".equals(returnType)
                    && matches(parameterTypes, APPS_CHANGED_LISTENER)
                    ? HostNamespaceDecision.LOCAL_NOOP : HostNamespaceDecision.REJECT;
        }
        if ("unregisterShortcutChangeCallback".equals(name)) {
            return "void".equals(returnType)
                    && matches(parameterTypes, STRING, SHORTCUT_CHANGE_CALLBACK)
                    ? HostNamespaceDecision.LOCAL_NOOP : HostNamespaceDecision.REJECT;
        }
        if ("startShortcut".equals(name)
                || "pinShortcuts".equals(name)
                || "cacheShortcuts".equals(name)
                || "uncacheShortcuts".equals(name)) {
            return HostNamespaceDecision.REJECT;
        }
        if ("registerPackageInstallerCallback".equals(name)
                || "registerShortcutChangeCallback".equals(name)) {
            return HostNamespaceDecision.REJECT;
        }
        return HostNamespaceDecision.ALLOW;
    }

    static Object hostNamespaceDefault(Method method) {
        HostNamespaceDecision decision = hostNamespaceDecision(method);
        if (decision != HostNamespaceDecision.LOCAL_EMPTY
                && decision != HostNamespaceDecision.LOCAL_EMPTY_MAP
                && decision != HostNamespaceDecision.LOCAL_NULL
                && decision != HostNamespaceDecision.LOCAL_FALSE
                && decision != HostNamespaceDecision.LOCAL_NOOP) {
            throw new IllegalArgumentException("No LauncherApps host namespace default");
        }
        if (decision != HostNamespaceDecision.LOCAL_NOOP) {
            requireCurrentGeneration(method);
        }
        ServiceContractDiagnostics.record("LauncherApps", method.getName(),
                "defaulted", "guest_host_namespace_unavailable");
        if (decision == HostNamespaceDecision.LOCAL_NOOP) return null;
        if (decision == HostNamespaceDecision.LOCAL_EMPTY_MAP) return Collections.emptyMap();
        if (decision == HostNamespaceDecision.LOCAL_NULL) return null;
        if (decision == HostNamespaceDecision.LOCAL_FALSE) return false;
        return ParceledListSliceCompat.create(method, Collections.emptyList());
    }

    static void rejectHostNamespace(Method method) {
        requireCurrentGeneration(method);
        reject(method, "guest_host_namespace_unavailable");
    }

    static void rewriteCallerPackage(Method method, Object[] arguments) {
        if (method == null) reject(null, "unsupported_signature");
        if (!"removeOnAppsChangedListener".equals(method.getName())
                && !"unregisterShortcutChangeCallback".equals(method.getName())) {
            requireCurrentGeneration(method);
        }
        rewriteUserArguments(method, arguments);
        int packageIndex = callerPackageIndex(method);
        if (packageIndex == -2) {
            reject(method, "unsupported_signature");
        }
        if (packageIndex == -1) return;
        if (packageIndex < 0) {
            validateAppsChangedRemoval(method, arguments);
            return;
        }
        validateLocalCallbackForMethod(method, arguments);
        if (arguments == null || packageIndex >= arguments.length
                || !(arguments[packageIndex] instanceof String)) {
            reject(method, "caller_package_unavailable");
        }
        String guestPackage = BActivityThread.getAppPackageName();
        String requestedPackage = (String) arguments[packageIndex];
        if (guestPackage == null || guestPackage.isEmpty()
                || !guestPackage.equals(requestedPackage)) {
            reject(method, "package_not_owned_by_current_guest");
        }
        String hostPackage = NexBoxCore.getHostPkg();
        if (hostPackage == null || hostPackage.isEmpty()) {
            reject(method, "host_identity_unavailable");
        }
        arguments[packageIndex] = hostPackage;
    }

    static int callerPackageIndex(Method method) {
        if (method == null) return -2;
        Class<?>[] types = method.getParameterTypes();
        String name = method.getName();
        switch (name) {
            case "getLauncherActivities":
            case "getAppMarketActivityIntent":
            case "getActivityLaunchIntentForAllApps":
            case "getAvailableShortcuts":
            case "getShortcutConfigActivities":
            case "isPackageEnabled":
            case "getAppUsageLimit":
            case "getShortcuts":
            case "pinShortcuts":
            case "cacheShortcuts":
            case "uncacheShortcuts":
            case "getShortcutIconFd":
            case "getShortcutIconUri":
            case "registerShortcutChangeCallback":
            case "unregisterShortcutChangeCallback":
                return packageAtZero(types, name);
            case "removeOnAppsChangedListener":
                return matches(types, APPS_CHANGED_LISTENER) ? -3 : -2;
            case "getActivityLaunchIntent":
            case "resolveLauncherActivityInternal":
            case "getShortcutConfigActivityIntent":
            case "isActivityEnabled":
            case "hasShortcutHostPermission":
            case "addOnAppsChangedListener":
            case "getAllSessions":
            case "registerPackageInstallerCallback":
                return packageAtZero(types, name);
            case "getActivityOverrides":
                return matches(method.getReturnType(), "java.util.Map")
                        && matches(types, STRING, int.class) ? 0 : -2;
            case "startActivityAsUser":
                return matches(types, BINDER, APP_THREAD, STRING, STRING, COMPONENT,
                        RECT, BUNDLE, USER_HANDLE) ? 2 : -2;
            case "startSessionDetailsActivityAsUser":
                return matches(types, BINDER, APP_THREAD, STRING, STRING, SESSION_INFO,
                        RECT, BUNDLE, USER_HANDLE) ? 2 : -2;
            case "showAppDetailsAsUser":
                return matches(types, BINDER, APP_THREAD, STRING, STRING, COMPONENT,
                        RECT, BUNDLE, USER_HANDLE) ? 2 : -2;
            case "getShortcutIntent":
                return matches(types, STRING, STRING, STRING, BUNDLE, USER_HANDLE) ? 0 : -2;
            case "getSuspendedPackageLauncherExtras":
            case "shouldHideFromSuggestions":
                return matches(types, STRING, USER_HANDLE) ? -1 : -2;
            default:
                return -2;
        }
    }

    private static void validateAppsChangedRemoval(Method method, Object[] arguments) {
        validateAppsChangedCallback(method, arguments, "removeOnAppsChangedListener", 0);
    }

    private static void validateAppsChangedRegistration(Method method, Object[] arguments) {
        validateAppsChangedCallback(method, arguments, "addOnAppsChangedListener", 1);
    }

    private static void validateLocalCallbackForMethod(Method method, Object[] arguments) {
        switch (method.getName()) {
            case "addOnAppsChangedListener":
                validateAppsChangedRegistration(method, arguments);
                return;
            case "registerPackageInstallerCallback":
                validateLocalCallback(method, arguments, 1, PACKAGE_INSTALLER_CALLBACK);
                return;
            case "registerShortcutChangeCallback":
                validateLocalCallback(method, arguments, 2, SHORTCUT_CHANGE_CALLBACK);
                return;
            case "unregisterShortcutChangeCallback":
                validateLocalCallback(method, arguments, 1, SHORTCUT_CHANGE_CALLBACK);
                return;
            default:
                return;
        }
    }

    private static void requireCurrentGeneration(Method method) {
        try {
            VirtualUserQueries.current();
        } catch (Exception failure) {
            reject(method, "guest_generation_unavailable");
        }
    }

    static boolean isCurrentProfilesQuery(Method method) {
        return method != null && "getUserProfiles".equals(method.getName())
                && LIST.equals(method.getReturnType().getName())
                && method.getParameterCount() == 0;
    }

    static List<UserHandle> currentUserProfiles(Method method) {
        requireCurrentGeneration(method);
        int hostUserId = NexBoxCore.getHostUserId();
        if (hostUserId < 0) reject(method, "host_user_unavailable");
        return Collections.singletonList(Process.myUserHandle());
    }

    private static void rewriteUserArguments(Method method, Object[] arguments) {
        Class<?>[] types = method.getParameterTypes();
        int userIndex = userIdIndex(method);
        boolean hasUserHandle = false;
        for (Class<?> type : types) {
            if (USER_HANDLE.equals(type.getName())) {
                hasUserHandle = true;
                break;
            }
        }
        if (userIndex < 0 && !hasUserHandle) return;
        if (arguments == null || arguments.length != types.length) {
            reject(method, "unsupported_user_signature");
        }
        int hostUserId = NexBoxCore.getHostUserId();
        if (hostUserId < 0) reject(method, "host_user_unavailable");
        if (userIndex >= 0) {
            if (userIndex >= arguments.length || !(arguments[userIndex] instanceof Integer)) {
                reject(method, "unsupported_user_signature");
            }
            int requestedUserId = (Integer) arguments[userIndex];
            if (!isAllowedUserId(requestedUserId, hostUserId)) {
                reject(method, "user_not_owned_by_host_process");
            }
            if (requestedUserId == 0 && hostUserId != 0) {
                arguments[userIndex] = hostUserId;
            }
        }
        for (int index = 0; index < types.length; index++) {
            if (!USER_HANDLE.equals(types[index].getName())) continue;
            if (!(arguments[index] instanceof UserHandle)) {
                reject(method, "unsupported_user_signature");
            }
            int requestedUserId;
            try {
                requestedUserId = FrameworkMemberAccess.Member.USER_HANDLE_IDENTIFIER
                        .readInt(arguments[index]);
            } catch (ReflectiveOperationException failure) {
                reject(method, "user_identity_unavailable");
                return;
            }
            if (!isAllowedUserId(requestedUserId, hostUserId)) {
                reject(method, "user_not_owned_by_host_process");
            }
            if (requestedUserId == 0 && hostUserId != 0) {
                arguments[index] = Process.myUserHandle();
            }
        }
    }

    static boolean isAllowedUserId(int requestedUserId, int hostUserId) {
        return hostUserId >= 0 && (requestedUserId == 0 || requestedUserId == hostUserId);
    }

    static int userIdIndex(Method method) {
        String name = method.getName();
        if ("getActivityOverrides".equals(name)
                && matches(method.getReturnType(), "java.util.Map")
                && matches(method.getParameterTypes(), STRING, int.class)) {
            return 1;
        }
        return -1;
    }

    private static void validateLocalCallback(Method method, Object[] arguments,
            int callbackIndex, String descriptor) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (method.getReturnType() != void.class || callbackIndex < 0
                || callbackIndex >= parameterTypes.length
                || !descriptor.equals(parameterTypes[callbackIndex].getName())
                || arguments == null || arguments.length != parameterTypes.length
                || !(arguments[callbackIndex] instanceof IInterface)) {
            reject(method, "unsupported_callback_signature");
        }
        IInterface callback = (IInterface) arguments[callbackIndex];
        IBinder binder = callback.asBinder();
        if (binder == null || !binder.isBinderAlive()
                || !descriptor.equals(safeDescriptor(binder))
                || binder.queryLocalInterface(descriptor) != callback) {
            reject(method, "callback_not_local");
        }
    }

    private static void validateAppsChangedCallback(Method method, Object[] arguments,
            String expectedMethod, int callbackIndex) {
        if (method == null || !expectedMethod.equals(method.getName())
                || method.getReturnType() != void.class) {
            if (method == null || !expectedMethod.equals(method.getName())
                    || method.getReturnType() != void.class
                    || !hasAppsChangedCallbackParameter(method, callbackIndex)) {
                reject(method, "unsupported_signature");
            }
            reject(method, "callback_not_local");
        }
        if (arguments == null || arguments.length != method.getParameterTypes().length
                || callbackIndex >= arguments.length || !(arguments[callbackIndex] instanceof IInterface)) {
            reject(method, "callback_not_local");
        }
        IInterface callback = (IInterface) arguments[callbackIndex];
        IBinder binder = callback.asBinder();
        if (binder == null || !binder.isBinderAlive()
                || !APPS_CHANGED_DESCRIPTOR.equals(method.getParameterTypes()[callbackIndex].getName())
                || !APPS_CHANGED_DESCRIPTOR.equals(safeDescriptor(binder))
                || binder.queryLocalInterface(APPS_CHANGED_DESCRIPTOR) != callback) {
            reject(method, "callback_not_local");
        }
    }

    private static String safeDescriptor(IBinder binder) {
        try {
            return binder.getInterfaceDescriptor();
        } catch (RemoteException failure) {
            return null;
        }
    }

    private static boolean hasAppsChangedCallbackParameter(Method method, int callbackIndex) {
        Class<?>[] types = method.getParameterTypes();
        return callbackIndex >= 0 && callbackIndex < types.length
                && APPS_CHANGED_DESCRIPTOR.equals(types[callbackIndex].getName());
    }

    private static int packageAtZero(Class<?>[] types, String method) {
        switch (method) {
            case "getLauncherActivities":
            case "getAppMarketActivityIntent":
            case "getShortcutConfigActivities":
                return matches(types, STRING, STRING, USER_HANDLE) ? 0 : -2;
            case "getActivityLaunchIntent":
            case "resolveLauncherActivityInternal":
            case "getShortcutConfigActivityIntent":
            case "isActivityEnabled":
                return matches(types, STRING, COMPONENT, USER_HANDLE) ? 0 : -2;
            case "getActivityLaunchIntentForAllApps":
            case "getAvailableShortcuts":
                return matches(types, STRING, USER_HANDLE) ? 0 : -2;
            case "isPackageEnabled":
            case "getAppUsageLimit":
                return matches(types, STRING, STRING, USER_HANDLE) ? 0 : -2;
            case "getShortcuts":
                return matches(types, STRING, SHORTCUT_QUERY, USER_HANDLE) ? 0 : -2;
            case "pinShortcuts":
                return matches(types, STRING, STRING, LIST, USER_HANDLE) ? 0 : -2;
            case "cacheShortcuts":
            case "uncacheShortcuts":
                return matches(types, STRING, STRING, LIST, USER_HANDLE, "int") ? 0 : -2;
            case "getShortcutIconFd":
            case "getShortcutIconUri":
                return matches(types, STRING, STRING, STRING, "int") ? 0 : -2;
            case "hasShortcutHostPermission":
            case "getAllSessions":
                return matches(types, STRING) ? 0 : -2;
            case "addOnAppsChangedListener":
                return matches(types, STRING, APPS_CHANGED_LISTENER) ? 0 : -2;
            case "registerPackageInstallerCallback":
                return matches(types, STRING, PACKAGE_INSTALLER_CALLBACK) ? 0 : -2;
            case "registerShortcutChangeCallback":
                return matches(types, STRING, SHORTCUT_QUERY, SHORTCUT_CHANGE_CALLBACK) ? 0 : -2;
            case "unregisterShortcutChangeCallback":
                return matches(types, STRING, SHORTCUT_CHANGE_CALLBACK) ? 0 : -2;
            default:
                return -2;
        }
    }

    private static boolean matches(Class<?>[] types, String... names) {
        if (types.length != names.length) return false;
        for (int index = 0; index < types.length; index++) {
            if (!names[index].equals(types[index].getName())) return false;
        }
        return true;
    }

    private static boolean matches(String[] types, String... names) {
        if (types.length != names.length) return false;
        for (int index = 0; index < types.length; index++) {
            if (!names[index].equals(types[index])) return false;
        }
        return true;
    }

    private static boolean matches(Class<?>[] types, String first, Class<?> second) {
        return types.length == 2 && first.equals(types[0].getName()) && types[1] == second;
    }

    private static boolean matches(Class<?> type, String name) {
        return type != null && name.equals(type.getName());
    }

    private static void reject(Method method, String reason) {
        ServiceContractDiagnostics.record("LauncherApps",
                method == null ? "unknown" : method.getName(), "rejected", reason);
        throw new SecurityException("Unsupported guest LauncherApps caller identity");
    }
}
