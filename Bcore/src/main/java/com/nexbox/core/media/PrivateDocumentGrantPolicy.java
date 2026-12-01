package com.nexbox.core.media;

import com.nexbox.core.core.system.user.BUserHandle;

final class PrivateDocumentGrantPolicy {
    private PrivateDocumentGrantPolicy() { }

    static boolean allowsSingleReadRequest(String scheme, String authority,
            String expectedAuthority, boolean treeUri, boolean hasQuery, boolean hasFragment,
            boolean canonicalUri, int modeFlags) {
        return "content".equals(scheme) && expectedAuthority != null
                && expectedAuthority.equals(authority) && !treeUri && !hasQuery
                && !hasFragment && canonicalUri
                && modeFlags == android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
    }

    static boolean hasDistinctInstalledRecipient(String grantorPackage, int grantorAppId,
            String recipientPackage, int recipientAppId, boolean recipientInstalled) {
        return recipientInstalled && grantorPackage != null && !grantorPackage.isEmpty()
                && recipientPackage != null && !recipientPackage.isEmpty()
                && !grantorPackage.equals(recipientPackage)
                && grantorAppId > 0 && recipientAppId > 0 && grantorAppId != recipientAppId;
    }

    static boolean matchesSharedGrantCleanup(int grantUserId, String grantorPackage,
            String granteePackage, int cleanupUserId, String cleanupPackage) {
        return grantUserId == cleanupUserId && (cleanupPackage == null
                || cleanupPackage.equals(grantorPackage)
                || cleanupPackage.equals(granteePackage));
    }

    static boolean matchesVirtualUid(int userId, int appId, int virtualUid) {
        return userId >= 0 && appId > 0
                && virtualUid == BUserHandle.getUid(userId, appId)
                && BUserHandle.getUserId(virtualUid) == userId
                && BUserHandle.getAppId(virtualUid) == appId;
    }
}
