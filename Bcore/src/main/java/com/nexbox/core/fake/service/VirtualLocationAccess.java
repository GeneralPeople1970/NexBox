package com.nexbox.core.fake.service;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BPackageManager;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Guest declaration and live host permission/AppOps gate for simulated location data. */
public final class VirtualLocationAccess {
    public enum Level { DENIED, COARSE, FINE }

    private static final String COARSE = "android.permission.ACCESS_COARSE_LOCATION";
    private static final String FINE = "android.permission.ACCESS_FINE_LOCATION";
    private static final ConcurrentHashMap<Target, Set<String>> DECLARATIONS = new ConcurrentHashMap<>();
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private static final class Target {
        final int userId;
        final long generation;
        final String packageName;

        Target(int userId, long generation, String packageName) {
            this.userId = userId;
            this.generation = generation;
            this.packageName = packageName;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Target)) return false;
            Target target = (Target) other;
            return userId == target.userId && generation == target.generation
                    && packageName.equals(target.packageName);
        }

        @Override public int hashCode() {
            int result = userId;
            result = 31 * result + Long.hashCode(generation);
            return 31 * result + packageName.hashCode();
        }
    }

    private VirtualLocationAccess() { }

    public static Level checkCurrentProcess() {
        AppConfig configuration = BActivityThread.getAppConfig();
        if (configuration == null) return Level.DENIED;
        try {
            VirtualUserQueries.current();
        } catch (Exception failure) {
            record(configuration.packageName, "guest_generation_unavailable");
            return Level.DENIED;
        }
        return check(configuration.packageName, configuration.userId, configuration.userGeneration);
    }

    public static boolean hasCurrentProcessPermission(String permission) {
        AppConfig configuration = BActivityThread.getAppConfig();
        if (configuration == null || !COARSE.equals(permission) && !FINE.equals(permission)) return false;
        try {
            VirtualUserQueries.current();
            Target target = new Target(configuration.userId, configuration.userGeneration,
                    configuration.packageName);
            Set<String> requested = declarations(target);
            if (!requested.contains(permission)) return false;
            Context context = NexBoxCore.getContext();
            if (context == null || !NexBoxCore.getHostPkg().equals(context.getPackageName())) return false;
            return checkHostPermission(context, permission, configuration.packageName, Process.myPid());
        } catch (Exception failure) {
            record(configuration.packageName, "host_permission_check_failed");
            return false;
        }
    }

    public static Level check(String packageName, int userId, long generation) {
        return check(packageName, userId, generation, Process.myPid());
    }

    public static Level check(String packageName, int userId, long generation, int ownerPid) {
        if (packageName == null || packageName.isEmpty() || userId < 0 || generation <= 0) {
            record(packageName, "invalid_target");
            return Level.DENIED;
        }

        if (NexBoxCore.get().isGuestProcess()) {
            AppConfig configuration = BActivityThread.getAppConfig();
            if (configuration == null || !packageName.equals(configuration.packageName)
                    || userId != configuration.userId || generation != configuration.userGeneration) {
                record(packageName, "guest_identity_mismatch");
                return Level.DENIED;
            }
        }

        Set<String> requested;
        try {
            requested = declarations(new Target(userId, generation, packageName));
        } catch (DeclarationUnavailable failure) {
            record(packageName, "guest_manifest_unavailable");
            return Level.DENIED;
        }

        Context context = NexBoxCore.getContext();
        String hostPackage = NexBoxCore.getHostPkg();
        if (context == null || hostPackage == null || !hostPackage.equals(context.getPackageName())) {
            record(packageName, "host_permission_context_unavailable");
            return Level.DENIED;
        }

        boolean fine = requested.contains(FINE)
                && checkHostPermission(context, FINE, packageName, ownerPid);
        if (fine) return Level.FINE;

        boolean coarse = requested.contains(COARSE)
                && checkHostPermission(context, COARSE, packageName, ownerPid);
        if (coarse) return Level.COARSE;

        record(packageName, requested.contains(FINE) || requested.contains(COARSE)
                ? "host_permission_or_appop_denied" : "guest_location_permission_not_declared");
        return Level.DENIED;
    }

    private static Set<String> loadDeclarations(Target target) {
        try {
            IBPackageManagerService packages = BPackageManager.get().getService();
            if (packages == null) throw new DeclarationUnavailable();
            PackageInfo info = packages.getPackageInfo(target.packageName,
                    PackageManager.GET_PERMISSIONS, target.userId);
            if (info == null || !target.packageName.equals(info.packageName) || info.applicationInfo == null) {
                throw new DeclarationUnavailable();
            }
            Set<String> permissions = new HashSet<>();
            if (info.requestedPermissions != null) {
                Collections.addAll(permissions, info.requestedPermissions);
            }
            return Collections.unmodifiableSet(permissions);
        } catch (DeclarationUnavailable failure) {
            throw failure;
        } catch (Exception failure) {
            throw new DeclarationUnavailable(failure);
        }
    }

    private static Set<String> declarations(Target target) {
        synchronized (DECLARATIONS) {
            Set<String> requested = DECLARATIONS.get(target);
            if (requested != null) return requested;
            requested = loadDeclarations(target);
            DECLARATIONS.put(target, requested);
            return requested;
        }
    }

    private static boolean checkHostPermission(Context context, String permission, String guestPackage, int ownerPid) {
        try {
            int result = GuestPermissionAccess.checkHostPermission(context, permission, ownerPid,
                    NexBoxCore.getHostUid(), NexBoxCore.getHostPkg());
            if (result == PackageManager.PERMISSION_GRANTED) return true;
            return false;
        } catch (RuntimeException failure) {
            record(guestPackage, "host_permission_check_failed");
            return false;
        }
    }

    public static void enforceCurrentProcess() {
        Level level = checkCurrentProcess();
        if (level == Level.DENIED) throw new SecurityException("Location permission or AppOps denied");
    }

    public static void invalidatePackage(String packageName, int userId) {
        synchronized (DECLARATIONS) {
            DECLARATIONS.keySet().removeIf(target -> target.userId == userId
                    && target.packageName.equals(packageName));
        }
    }

    public static void removeUser(int userId) {
        synchronized (DECLARATIONS) {
            DECLARATIONS.keySet().removeIf(target -> target.userId == userId);
        }
    }

    private static void record(String packageName, String reason) {
        String key = String.valueOf(packageName) + ':' + reason;
        if (LOGGED.size() < 128 && LOGGED.add(key)) {
            ServiceContractDiagnostics.record("VirtualLocation", "permission", "denied", reason);
        }
    }

    private static final class DeclarationUnavailable extends RuntimeException {
        DeclarationUnavailable() { }
        DeclarationUnavailable(Throwable cause) { super(cause); }
    }
}
