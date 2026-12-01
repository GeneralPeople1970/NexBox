package com.nexbox.core.core.system.pm;

final class PackageQueryUserAccessPolicy {
    private PackageQueryUserAccessPolicy() { }

    static boolean isCurrentGuest(int requestedUserId, int callerUserId, long callerGeneration,
            int currentUserId, long currentGeneration) {
        return requestedUserId >= 0
                && requestedUserId == callerUserId
                && callerUserId == currentUserId
                && callerGeneration > 0L
                && callerGeneration == currentGeneration;
    }
}
