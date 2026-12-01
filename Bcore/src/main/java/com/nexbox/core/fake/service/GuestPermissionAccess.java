package com.nexbox.core.fake.service;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.RemoteException;

import androidx.core.content.PermissionChecker;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;

/** Guest declaration and host permission/AppOps gate for system-service transports. */
public final class GuestPermissionAccess {
    private static final ThreadLocal<Boolean> CHECKING_HOST_PERMISSION =
            ThreadLocal.withInitial(() -> false);

    private GuestPermissionAccess() { }

    /** Check one authenticated current-process guest against its own declaration and host grants. */
    public static void enforceCurrent(String permission, int ownerPid) {
        AppConfig configuration = BActivityThread.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || configuration == null
                || configuration.packageName == null || configuration.packageName.isEmpty()
                || configuration.userId < 0 || configuration.userGeneration <= 0
                || ownerPid != Process.myPid()) {
            throw new SecurityException("A bound current guest permission owner is required");
        }
        try {
            VirtualUserQueries.current();
            if (!GuestPermissionChecks.isDeclared(permission)) {
                ServiceContractDiagnostics.record("GuestPermission", "systemTransport", "denied",
                        "guest_permission_not_declared");
                throw new SecurityException("Required permission is not declared by the guest");
            }
        } catch (RemoteException failure) {
            throw new IllegalStateException("Guest permission identity is unavailable", failure);
        }

        Context context = NexBoxCore.getContext();
        String hostPackage = NexBoxCore.getHostPkg();
        int hostUid = NexBoxCore.getHostUid();
        if (context == null || hostPackage == null || hostPackage.isEmpty()
                || !hostPackage.equals(context.getPackageName()) || hostUid <= 0) {
            throw new IllegalStateException("Host permission context is unavailable");
        }

        int result = checkHostPermission(context, permission, ownerPid, hostUid, hostPackage);
        if (result != PermissionChecker.PERMISSION_GRANTED) {
            ServiceContractDiagnostics.record("GuestPermission", "systemTransport", "denied",
                    "host_permission_or_appop_denied");
            throw new SecurityException("Host permission or AppOps denied");
        }
    }

    static int checkHostPermission(Context context, String permission, int ownerPid,
            int hostUid, String hostPackage) {
        boolean previous = CHECKING_HOST_PERMISSION.get();
        CHECKING_HOST_PERMISSION.set(true);
        try {
            return PermissionChecker.checkPermission(context, permission, ownerPid, hostUid, hostPackage);
        } finally {
            CHECKING_HOST_PERMISSION.set(previous);
        }
    }

    static boolean isCheckingHostPermission() {
        return CHECKING_HOST_PERMISSION.get();
    }
}
