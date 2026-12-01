package com.nexbox.core.fake.service;

final class PendingIntentCancellationPolicy {
    private PendingIntentCancellationPolicy() { }

    static boolean isClearlyExternalCreator(String hostPackage, int hostUid, String creatorPackage,
            int creatorUid) {
        return hostPackage != null && !hostPackage.isEmpty() && creatorPackage != null
                && !creatorPackage.isEmpty() && !hostPackage.equals(creatorPackage)
                && hostUid >= 0 && creatorUid >= 0 && creatorUid != hostUid;
    }
}
