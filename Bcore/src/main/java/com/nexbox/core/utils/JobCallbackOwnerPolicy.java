package com.nexbox.core.utils;

final class JobCallbackOwnerPolicy {
    private JobCallbackOwnerPolicy() { }

    static boolean isCurrentOwner(int callingPid, int ownerPid, String ownerPackage, int ownerUserId,
            long ownerGeneration, String currentPackage, int currentUserId, long currentGeneration,
            int liveUserId, long liveUserGeneration) {
        return ownerPid > 0 && callingPid == ownerPid
                && ownerPackage != null && !ownerPackage.isEmpty()
                && ownerPackage.equals(currentPackage)
                && ownerUserId >= 0 && ownerUserId == currentUserId
                && ownerGeneration > 0 && ownerGeneration == currentGeneration
                && ownerUserId == liveUserId && ownerGeneration == liveUserGeneration;
    }
}
