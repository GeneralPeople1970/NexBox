package com.nexbox.core.core.system.location;

import java.util.Objects;

final class LocationSubscriptionRemovalPolicy {
    private LocationSubscriptionRemovalPolicy() { }

    static boolean matchesOwner(boolean hostUid, int callerPid, String callerPackage,
            int callerUserId, long callerGeneration, boolean callerProcessAlive,
            int ownerPid, String ownerPackage, int ownerUserId, long ownerGeneration,
            long currentUserGeneration) {
        return hostUid
                && callerPid > 0
                && callerPid == ownerPid
                && callerUserId >= 0
                && callerUserId == ownerUserId
                && callerGeneration > 0L
                && callerGeneration == ownerGeneration
                && callerGeneration == currentUserGeneration
                && callerProcessAlive
                && callerPackage != null
                && Objects.equals(callerPackage, ownerPackage);
    }
}
