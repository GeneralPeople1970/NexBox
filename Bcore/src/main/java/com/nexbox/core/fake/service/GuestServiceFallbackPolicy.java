package com.nexbox.core.fake.service;

final class GuestServiceFallbackPolicy {
    private GuestServiceFallbackPolicy() { }

    static boolean mayDelegate(boolean virtualPackageInstalled, boolean serviceEnabled,
            boolean applicationEnabled, boolean exported, String permission,
            String permissionOwnerPackage) {
        if (virtualPackageInstalled || !serviceEnabled || !applicationEnabled || !exported) return false;
        if (permission == null) return true;
        return "android".equals(permissionOwnerPackage);
    }
}
