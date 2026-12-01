package com.nexbox.core.core.system.am;

import android.content.pm.ServiceInfo;

import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.user.BUserHandle;

final class VirtualServiceAccessPolicy {
    private VirtualServiceAccessPolicy() { }

    static boolean sameVirtualApp(ProcessRecord caller, ServiceInfo service, int userId) {
        return caller != null && service != null && service.applicationInfo != null
                && caller.userId == userId && userId >= 0 && caller.buid >= 0
                && service.applicationInfo.uid >= 0
                && BUserHandle.getUserId(service.applicationInfo.uid) == userId
                && BUserHandle.getAppId(caller.buid)
                        == BUserHandle.getAppId(service.applicationInfo.uid);
    }

    static boolean canAccess(ProcessRecord caller, ServiceInfo service, int userId,
            boolean requiredPermissionGranted) {
        if (caller == null || service == null || service.applicationInfo == null
                || caller.userId < 0 || caller.userId != userId
                || BUserHandle.getUserId(service.applicationInfo.uid) != userId
                || !service.enabled || !service.applicationInfo.enabled) {
            return false;
        }
        if (sameVirtualApp(caller, service, userId)) return true;
        return service.exported && (service.permission == null || requiredPermissionGranted);
    }
}
