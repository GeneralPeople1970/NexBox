package com.nexbox.core.core.system.am;

public final class VirtualProviderAcquisitionPolicy {
    private VirtualProviderAcquisitionPolicy() { }

    public static boolean mayAcquireProviderBinder(boolean sameApp, boolean exported,
            boolean readPermissionRequired, boolean topLevelPermissionGranted,
            boolean pathPermissionGranted) {
        if (sameApp) return true;
        if (!exported) return false;
        if (!readPermissionRequired) return true;
        return topLevelPermissionGranted || pathPermissionGranted;
    }
}
