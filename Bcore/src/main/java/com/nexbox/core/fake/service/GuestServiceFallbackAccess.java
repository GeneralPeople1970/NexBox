package com.nexbox.core.fake.service;

import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Process;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.fake.frameworks.BPackageManager;

final class GuestServiceFallbackAccess {
    private GuestServiceFallbackAccess() { }

    static void enforce(ResolveInfo resolved, int userId, String method) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return;
        ServiceInfo service = resolved == null ? null : resolved.serviceInfo;
        String permissionOwner = null;
        if (service != null && service.permission != null) {
            try {
                PermissionInfo permission = NexBoxCore.getPackageManager()
                        .getPermissionInfo(service.permission, 0);
                permissionOwner = permission.packageName;
            } catch (PackageManager.NameNotFoundException missingPermission) {
                deny(method, "permission_unavailable");
            }
        }
        IBPackageManagerService packages = BPackageManager.get().getService();
        if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
        boolean virtualPackageInstalled = service != null && service.packageName != null
                && packages.isInstalled(service.packageName, userId);
        boolean applicationEnabled = service != null && service.applicationInfo != null
                && service.applicationInfo.enabled;
        if (service == null || !GuestServiceFallbackPolicy.mayDelegate(virtualPackageInstalled,
                service.enabled, applicationEnabled, service.exported, service.permission, permissionOwner)) {
            String reason = service == null ? "service_unavailable"
                    : virtualPackageInstalled ? "virtual_package_unresolved"
                    : !service.enabled || !applicationEnabled ? "service_disabled"
                    : !service.exported ? "service_not_exported" : "permission_owner_unsupported";
            deny(method, reason);
        }
        if (service.permission != null) {
            GuestPermissionAccess.enforceCurrent(service.permission, Process.myPid());
        }
    }

    private static void deny(String method, String reason) {
        ServiceContractDiagnostics.record("ActivityManager", method, "rejected", reason);
        throw new SecurityException("Guest cannot access the host-resolved service");
    }
}
