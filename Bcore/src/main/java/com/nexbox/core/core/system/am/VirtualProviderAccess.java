package com.nexbox.core.core.system.am;

import android.content.Intent;
import android.content.pm.PathPermission;
import android.content.pm.ProviderInfo;
import android.net.Uri;

import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.user.BUserHandle;

/** General provider access, separate from temporary or persisted URI grants. */
public final class VirtualProviderAccess {
    private static final int MODES = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    private VirtualProviderAccess() { }

    public static boolean canAccess(ProcessRecord caller, ProviderInfo provider, Uri uri, int modes) {
        if (caller == null || provider == null || provider.applicationInfo == null || uri == null
                || modes == 0 || (modes & ~MODES) != 0 || !provider.enabled || !provider.applicationInfo.enabled) return false;
        if (BUserHandle.getUserId(provider.applicationInfo.uid) != caller.userId) return false;
        int uid = BUserHandle.getUid(caller.userId, BUserHandle.getAppId(caller.buid));
        if (provider.applicationInfo.uid == uid) return true;
        if (!provider.exported) return false;
        return ((modes & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0 || canAccessMode(caller, provider, uri, true))
                && ((modes & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0 || canAccessMode(caller, provider, uri, false));
    }

    public static boolean canAcquireProviderBinder(ProcessRecord caller, ProviderInfo provider) {
        if (caller == null || provider == null || provider.applicationInfo == null
                || !provider.enabled || !provider.applicationInfo.enabled
                || caller.userId < 0 || BUserHandle.getUserId(provider.applicationInfo.uid) != caller.userId) {
            return false;
        }
        boolean sameApp = BUserHandle.getAppId(caller.buid)
                == BUserHandle.getAppId(provider.applicationInfo.uid);
        String readPermission = provider.readPermission;
        boolean topLevelPermissionGranted = readPermission != null && hasPermission(caller, readPermission)
                || provider.writePermission != null && hasPermission(caller, provider.writePermission);
        boolean pathPermissionGranted = hasPathPermission(caller, provider);
        return VirtualProviderAcquisitionPolicy.mayAcquireProviderBinder(sameApp, provider.exported,
                readPermission != null, topLevelPermissionGranted, pathPermissionGranted);
    }

    private static boolean canAccessMode(ProcessRecord caller, ProviderInfo provider, Uri uri, boolean read) {
        String permission = read ? provider.readPermission : provider.writePermission;
        if (hasPermission(caller, permission)) return true;
        boolean defaultAllowed = permission == null;
        if (provider.pathPermissions != null) for (PathPermission path : provider.pathPermissions) {
            String required = read ? path.getReadPermission() : path.getWritePermission();
            if (required != null && path.match(uri.getPath())) {
                if (hasPermission(caller, required)) return true;
                defaultAllowed = false;
            }
        }
        return defaultAllowed;
    }

    private static boolean hasPermission(ProcessRecord caller, String permission) {
        return permission != null && BActivityManagerService.get().hasVirtualPermission(caller, permission);
    }

    private static boolean hasPathPermission(ProcessRecord caller, ProviderInfo provider) {
        if (provider.pathPermissions == null) return false;
        for (PathPermission path : provider.pathPermissions) {
            if (hasPermission(caller, path.getReadPermission())
                    || hasPermission(caller, path.getWritePermission())) return true;
        }
        return false;
    }
}
