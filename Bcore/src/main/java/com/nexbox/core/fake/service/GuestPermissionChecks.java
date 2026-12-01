package com.nexbox.core.fake.service;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.RemoteException;
import android.os.Binder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BPackageManager;
import com.nexbox.core.fake.frameworks.BAccountManager;
import com.nexbox.core.core.system.accounts.IBAccountManagerService;
import com.nexbox.core.core.system.accounts.AccountAuthenticatorTransport;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Manifest + host grants, with narrow Google exceptions backed by enabled virtual data sources. */
final class GuestPermissionChecks {
    private static final String TAG = "GuestPermissionChecks";
    private static volatile boolean sPermissionCachesConfigured;
    private static final Set<String> LOGGED_RESULTS = ConcurrentHashMap.newKeySet();
    private static volatile ManifestSnapshot sManifest;

    private static final class ManifestSnapshot {
        final AppConfig configuration;
        final Set<String> requested;
        final int targetSdk;

        ManifestSnapshot(AppConfig configuration, Set<String> requested, int targetSdk) {
            this.configuration = configuration;
            this.requested = Collections.unmodifiableSet(requested);
            this.targetSdk = targetSdk;
        }
    }

    private GuestPermissionChecks() { }

    /** Declaration only; actual host permission/AppOps and hardware checks still run. */
    static void requireDeclaredAny(String... permissions) throws Throwable {
        AppConfig configuration = NexBoxCore.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || configuration == null) {
            throw new SecurityException("A bound guest permission declaration is required");
        }
        VirtualUserQueries.current();
        ManifestSnapshot snapshot = manifest(configuration);
        if (snapshot == null) throw new IllegalStateException("Guest permission manifest unavailable");
        if (permissions != null) for (String permission : permissions) {
            if (permission != null && snapshot.requested.contains(permission)) return;
        }
        throw new SecurityException("Required permission is not declared by the guest");
    }

    static boolean isDeclared(String permission) throws RemoteException {
        AppConfig configuration = NexBoxCore.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || configuration == null) {
            throw new SecurityException("A bound guest permission declaration is required");
        }
        ManifestSnapshot snapshot = manifest(configuration);
        if (snapshot == null) throw new IllegalStateException("Guest permission manifest unavailable");
        return permission != null && snapshot.requested.contains(permission);
    }

    static int guestTargetSdk() throws RemoteException {
        AppConfig configuration = NexBoxCore.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || configuration == null) {
            throw new SecurityException("A bound guest permission declaration is required");
        }
        ManifestSnapshot snapshot = manifest(configuration);
        if (snapshot == null) throw new IllegalStateException("Guest permission manifest unavailable");
        return snapshot.targetSdk;
    }

    static Object invoke(PermissionCheckPolicy.Backend backend, Object service, Method method,
            Object[] args) throws Throwable {
        Class<?>[] parameters = method.getParameterTypes();
        if (args == null || args.length != parameters.length || method.getReturnType() != int.class) {
            if (NexBoxCore.get().isGuestProcess()
                    && (backend == PermissionCheckPolicy.Backend.ACTIVITY
                    || PermissionCheckPolicy.isPackageScopedBackend(backend))) {
                ServiceContractDiagnostics.record("PermissionQuery", method.getName(),
                        "rejected", "unknown_signature");
                if (method.getReturnType() == int.class) return PackageManager.PERMISSION_DENIED;
                throw new UnsupportedOperationException("Unsupported guest Activity permission query signature");
            }
            return invokeOriginal(service, method, args);
        }
        String[] types = new String[parameters.length];
        for (int i = 0; i < parameters.length; i++) types[i] = parameters[i].getName();
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(backend, method.getName(), types);
        if (layout.permission < 0 && !NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record("PermissionQuery", method.getName(), "delegated", "unknown_signature");
        }
        if (layout.permission >= 0 && "android.permission.ACCOUNT_MANAGER".equals(args[layout.permission])) {
            Slog.d(TAG, "action=accountPermission backend=" + backend + " method=" + method.getName()
                    + " requestedPid=" + (layout.pid < 0 ? -1 : args[layout.pid])
                    + " requestedUid=" + (layout.uid < 0 ? -1 : args[layout.uid])
                    + " binderPid=" + Binder.getCallingPid() + " binderUid=" + Binder.getCallingUid());
        }
        AppConfig configuration = NexBoxCore.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess()) return invokeOriginal(service, method, args);
        if (backend == PermissionCheckPolicy.Backend.ACTIVITY
                && GuestPermissionAccess.isCheckingHostPermission()
                && isCurrentHostPermissionCheck(layout, args)) {
            return invokeOriginal(service, method, args);
        }
        if (configuration == null) {
            return rejectGuestPermissionQuery(method, "guest_identity_unavailable");
        }
        try {
            VirtualUserQueries.current();
        } catch (RuntimeException | RemoteException unavailable) {
            return rejectGuestPermissionQuery(method, "guest_generation_unavailable");
        }
        if (layout.permission < 0) return rejectGuestPermissionQuery(method, "unknown_signature");
        if (backend == PermissionCheckPolicy.Backend.ACTIVITY
                && layout.permission >= 0 && layout.pid >= 0 && layout.uid >= 0
                && "android.permission.ACCOUNT_MANAGER".equals(args[layout.permission])
                && args[layout.pid] instanceof Integer && args[layout.uid] instanceof Integer) {
            int callerPid = (Integer) args[layout.pid];
            int callerUid = (Integer) args[layout.uid];
            if (AccountAuthenticatorTransport.isAccountManagerCall(callerPid, callerUid)) {
                Slog.d(TAG, "action=accountPermission result=granted transport=authenticatedOneway");
                return PackageManager.PERMISSION_GRANTED;
            }
            // Only a live incoming Binder call from our account-service process qualifies.
            // Sharing the host UID alone is insufficient: every guest has that Linux UID.
            if (callerPid != Process.myPid() && callerPid == Binder.getCallingPid()
                    && callerUid == Binder.getCallingUid() && callerUid == NexBoxCore.getHostUid()) {
                IBAccountManagerService accounts = BAccountManager.get().getService();
                if (accounts != null && accounts.isAccountServiceProcess(callerPid, callerUid)) {
                    return PackageManager.PERMISSION_GRANTED;
                }
            }
        }
        PermissionCheckPolicy.Identity identity = new PermissionCheckPolicy.Identity(
                configuration.packageName, configuration.buid, configuration.userId,
                NexBoxCore.getHostPkg(), NexBoxCore.getHostUid(), NexBoxCore.getHostUserId(), Process.myPid());
        if (!PermissionCheckPolicy.isCurrentGuest(layout, args, identity)) {
            if (backend == PermissionCheckPolicy.Backend.ACTIVITY) {
                return rejectGuestPermissionQuery(method, "non_current_subject");
            }
            if (PermissionCheckPolicy.isPackageScopedBackend(backend)) {
                return rejectGuestPermissionQuery(method, "non_current_subject");
            }
            return invokeOriginal(service, method, args);
        }

        String permission = (String) args[layout.permission];
        ManifestSnapshot manifest = manifest(configuration);
        if (!GuestPermissionAccess.isCheckingHostPermission()
                && GooglePermissionCompat.hasVirtualGrant(configuration.packageName,
                manifest == null ? null : manifest.requested, permission)) {
            logResult(backend, permission, identity, "google_virtual_backend", PackageManager.PERMISSION_GRANTED);
            return PackageManager.PERMISSION_GRANTED;
        }
        Object[] hostQuery = PermissionCheckPolicy.mapCurrentGuest(layout, args, identity);
        int result = PermissionCheckPolicy.checkDeclared(manifest == null ? null : manifest.requested,
                permission, () -> (Integer) invokeOriginal(service, method, hostQuery));
        String reason = manifest == null ? "manifest_unavailable"
                : manifest.requested.contains(permission) ? "declared_host_checked" : "not_declared";
        logResult(backend, permission, identity, reason, result);
        return result;
    }

    private static Object rejectGuestPermissionQuery(Method method, String reason) {
        ServiceContractDiagnostics.record("PermissionQuery", method.getName(), "rejected", reason);
        if (method.getReturnType() == int.class) return PackageManager.PERMISSION_DENIED;
        throw new UnsupportedOperationException("Unsupported guest permission query");
    }

    private static boolean isCurrentHostPermissionCheck(PermissionCheckPolicy.Layout layout, Object[] args) {
        if (layout == null || layout.pid < 0 || layout.uid < 0
                || args == null || layout.pid >= args.length || layout.uid >= args.length
                || !(args[layout.pid] instanceof Integer) || !(args[layout.uid] instanceof Integer)) {
            return false;
        }
        int callerPid = Binder.getCallingPid();
        int callerUid = Binder.getCallingUid();
        int hostUid = NexBoxCore.getHostUid();
        return callerPid == Process.myPid() && callerUid == Process.myUid()
                && callerUid == hostUid && (Integer) args[layout.pid] == callerPid
                && (Integer) args[layout.uid] == callerUid;
    }

    private static ManifestSnapshot manifest(AppConfig configuration) throws RemoteException {
        ManifestSnapshot cached = sManifest;
        if (cached != null && cached.configuration == configuration) return cached;
        synchronized (GuestPermissionChecks.class) {
            cached = sManifest;
            if (cached != null && cached.configuration == configuration) return cached;
            IBPackageManagerService packages = BPackageManager.get().getService();
            if (packages == null) return null;
            // Do not use the convenience PM fallback, which can read a same-name host APK.
            PackageInfo info = packages.getPackageInfo(configuration.packageName,
                    PackageManager.GET_PERMISSIONS, configuration.userId);
            if (info == null || !configuration.packageName.equals(info.packageName) || info.applicationInfo == null) return null;
            Set<String> requested = new HashSet<>();
            if (info.requestedPermissions != null) {
                for (String permission : info.requestedPermissions) if (permission != null) requested.add(permission);
            }
            // A guest's installed manifest is fixed for its bound AppConfig/process lifetime.
            // Host runtime grants are intentionally NOT cached here, so revocations still apply.
            cached = new ManifestSnapshot(configuration, requested, info.applicationInfo.targetSdkVersion);
            sManifest = cached;
            return cached;
        }
    }

    static void configureGuestPermissionCaches() {
        if (!NexBoxCore.get().isGuestProcess()) return;
        synchronized (GuestPermissionChecks.class) {
            if (sPermissionCachesConfigured) return;
            try {
                Class<?> manager = Class.forName("android.permission.PermissionManager");
                String[][] cacheControls = {
                        {"disablePermissionCache", "sPermissionCache"},
                        {"disablePackageNamePermissionCache", "sPackageNamePermissionCache"}
                };
                for (String[] control : cacheControls) {
                    String methodName = control[0];
                    String fieldName = control[1];
                    Method disable = findOptionalNoArgumentMethod(manager, methodName);
                    if (disable == null) {
                        Field cache = findStaticField(manager, fieldName);
                        if (cache != null) {
                            validatePermissionCacheField(manager, cache, fieldName);
                            throw new IllegalStateException("Permission cache has no local disable control "
                                    + fieldName);
                        }
                        throw new IllegalStateException("Unsupported permission cache capability "
                                + methodName);
                    }
                    if (disable.getDeclaringClass() != manager || !Modifier.isStatic(disable.getModifiers())
                            || disable.getReturnType() != void.class || disable.getParameterTypes().length != 0) {
                        throw new IllegalStateException("Unexpected permission cache control");
                    }
                    invokeNoArgumentMethod(manager, null, methodName, disable);
                }
                disableRequestStateCache(manager);
                sPermissionCachesConfigured = true;
            } catch (ReflectiveOperationException | RuntimeException failure) {
                ServiceContractDiagnostics.record(
                        "PermissionCache", "configure", "failed", failure.getClass().getSimpleName());
                throw new IllegalStateException("Cannot isolate local permission caches", failure);
            }
        }
    }

    private static void disableRequestStateCache(Class<?> manager) throws ReflectiveOperationException {
        Field field = findStaticField(manager, "sPermissionRequestStateCache");
        // Older platform releases may not maintain a separate permission-request-state cache.
        if (field == null) return;
        validatePermissionCacheField(manager, field, "sPermissionRequestStateCache");
        Object cache = field.get(null);
        if (cache == null) throw new IllegalStateException("Permission request-state cache unavailable");
        Class<?> cacheType = field.getType();
        Method disable = findOptionalNoArgumentMethod(cacheType, "disableLocal");
        if (disable == null || disable.getDeclaringClass() != cacheType
                || Modifier.isStatic(disable.getModifiers()) || disable.getReturnType() != void.class
                || disable.getParameterTypes().length != 0) {
            throw new IllegalStateException("Unexpected permission request-state cache control");
        }
        invokeNoArgumentMethod(cacheType, cache, "disableLocal", disable);
    }

    private static void validatePermissionCacheField(Class<?> manager, Field field, String name) {
        if (field.getDeclaringClass() != manager || !Modifier.isStatic(field.getModifiers())
                || !"android.app.PropertyInvalidatedCache".equals(field.getType().getName())) {
            throw new IllegalStateException("Unexpected permission cache field " + name);
        }
    }

    private static Method findOptionalNoArgumentMethod(Class<?> owner, String name) throws ReflectiveOperationException {
        try {
            Method ordinary = owner.getDeclaredMethod(name);
            try {
                ordinary.setAccessible(true);
                return ordinary;
            } catch (RuntimeException accessDenied) {
                try {
                    Method bypassed = HiddenApiBypass.getDeclaredMethod(owner, name);
                    if (bypassed == null) {
                        throw new IllegalStateException("Cannot access permission cache method " + name,
                                accessDenied);
                    }
                    return bypassed;
                } catch (NoSuchMethodException bypassMissing) {
                    throw new IllegalStateException("Cannot access permission cache method " + name,
                            accessDenied);
                }
            }
        } catch (NoSuchMethodException ordinaryMissing) {
            try {
                Method bypassed = HiddenApiBypass.getDeclaredMethod(owner, name);
                if (bypassed == null) {
                    throw new IllegalStateException("Cannot determine permission cache method capability "
                            + name, ordinaryMissing);
                }
                return bypassed;
            } catch (NoSuchMethodException absentOnPlatform) {
                return null;
            }
        } catch (SecurityException ordinaryAccessDenied) {
            try {
                Method bypassed = HiddenApiBypass.getDeclaredMethod(owner, name);
                if (bypassed == null) {
                    throw new IllegalStateException("Cannot determine permission cache method capability "
                            + name, ordinaryAccessDenied);
                }
                return bypassed;
            } catch (NoSuchMethodException bypassCouldNotResolve) {
                throw new IllegalStateException("Cannot determine permission cache method capability "
                        + name, ordinaryAccessDenied);
            }
        }
    }

    private static Field findStaticField(Class<?> owner, String name) {
        Field ordinary;
        try {
            ordinary = owner.getDeclaredField(name);
        } catch (NoSuchFieldException ordinaryMissing) {
            return findHiddenStaticField(owner, name, false, ordinaryMissing);
        } catch (RuntimeException ordinaryAccessDenied) {
            return findHiddenStaticField(owner, name, true, ordinaryAccessDenied);
        }
        try {
            ordinary.setAccessible(true);
            return ordinary;
        } catch (RuntimeException ordinaryAccessDenied) {
            Field bypassed = findHiddenStaticField(owner, name, true, ordinaryAccessDenied);
            if (bypassed == null) {
                throw new IllegalStateException("Cannot access permission cache field " + name,
                        ordinaryAccessDenied);
            }
            return bypassed;
        }
    }

    private static Field findHiddenStaticField(Class<?> owner, String name, boolean required, Throwable cause) {
        for (Field candidate : HiddenApiBypass.getStaticFields(owner)) {
            if (!name.equals(candidate.getName())) continue;
            try {
                candidate.setAccessible(true);
            } catch (RuntimeException accessDenied) {
                throw new IllegalStateException("Cannot read permission cache field " + name, accessDenied);
            }
            return candidate;
        }
        if (required) {
            throw new IllegalStateException("Cannot access permission cache field " + name, cause);
        }
        return null;
    }

    private static void invokeNoArgumentMethod(Class<?> owner, Object receiver, String name,
            Method method) throws ReflectiveOperationException {
        try {
            method.invoke(receiver);
        } catch (IllegalAccessException accessDenied) {
            HiddenApiBypass.invoke(owner, receiver, name);
        } catch (RuntimeException accessDenied) {
            HiddenApiBypass.invoke(owner, receiver, name);
        }
    }

    private static Object invokeOriginal(Object service, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(service, args == null ? null : args.clone());
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            throw cause == null ? failure : cause;
        }
    }

    private static void logResult(PermissionCheckPolicy.Backend backend, String permission,
            PermissionCheckPolicy.Identity identity, String reason, int result) {
        try {
            String key = backend + ":" + permission + ":" + reason + ":" + result;
            if (LOGGED_RESULTS.size() < 128 && LOGGED_RESULTS.add(key)) {
                Slog.d(TAG, "action=checkPermission backend=" + backend + " permission=" + permission
                        + " guest=" + identity.guestPackage + " virtualUid=" + identity.guestUid
                        + " hostUid=" + identity.hostUid + " reason=" + reason + " result=" + result);
            }
        } catch (Throwable ignored) {
            // An optional log sink cannot replace the permission verdict returned to the app.
        }
    }
}
