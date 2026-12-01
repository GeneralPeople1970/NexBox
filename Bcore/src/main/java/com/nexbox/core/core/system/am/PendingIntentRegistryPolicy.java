package com.nexbox.core.core.system.am;

import android.app.PendingIntent;

import com.nexbox.core.core.system.user.BUserHandle;

final class PendingIntentRegistryPolicy {
    enum ExistingTokenAction {
        RETURN_EXISTING,
        UPDATE_EXISTING,
        CANCEL_AND_RETURN_NULL,
        CANCEL_AND_CREATE
    }

    private PendingIntentRegistryPolicy() { }

    static ExistingTokenAction existingTokenAction(int flags) {
        if ((flags & PendingIntent.FLAG_CANCEL_CURRENT) != 0) {
            return (flags & PendingIntent.FLAG_NO_CREATE) != 0
                    ? ExistingTokenAction.CANCEL_AND_RETURN_NULL
                    : ExistingTokenAction.CANCEL_AND_CREATE;
        }
        if ((flags & PendingIntent.FLAG_UPDATE_CURRENT) != 0) {
            return ExistingTokenAction.UPDATE_EXISTING;
        }
        return ExistingTokenAction.RETURN_EXISTING;
    }

    static boolean preserveMissingRoute(int storedFlags) {
        return (storedFlags & PendingIntent.FLAG_ONE_SHOT) != 0;
    }

    static boolean matchesCaller(String callerPackage, int callerUid, int callerUserId,
            String requestedPackage, int requestedUid, int requestedUserId) {
        return callerPackage != null && callerPackage.equals(requestedPackage)
                && callerUid == requestedUid && callerUserId == requestedUserId;
    }

    static boolean matchesVirtualOwner(String callerPackage, int callerUserId, long callerGeneration,
            String ownerPackage, int ownerUserId, long ownerGeneration) {
        return callerPackage != null && callerPackage.equals(ownerPackage)
                && callerUserId >= 0 && callerUserId == ownerUserId
                && callerGeneration > 0L && callerGeneration == ownerGeneration;
    }

    static boolean maySendCancelled(String callerPackage, int callerUserId, long callerGeneration,
            String ownerPackage, int ownerUserId, long ownerGeneration, boolean cancellationConfirmed) {
        return cancellationConfirmed && matchesVirtualOwner(callerPackage, callerUserId, callerGeneration,
                ownerPackage, ownerUserId, ownerGeneration);
    }

    static boolean matchesMetadataLifetime(int callerUserId, long callerGeneration, int requestedUserId,
            int ownerUserId, long ownerGeneration) {
        return callerUserId >= 0 && callerUserId == requestedUserId && callerUserId == ownerUserId
                && callerGeneration > 0L && callerGeneration == ownerGeneration;
    }

    static int virtualUid(int userId, int appId) {
        if (userId < 0 || appId < 0) return -1;
        return BUserHandle.getUid(userId, appId);
    }

    static boolean matchesVirtualUid(int userId, int appId, int ownerUid) {
        int expectedUid = virtualUid(userId, appId);
        return expectedUid >= 0 && ownerUid == expectedUid;
    }

}
