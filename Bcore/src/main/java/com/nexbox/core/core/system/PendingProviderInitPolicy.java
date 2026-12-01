package com.nexbox.core.core.system;

public final class PendingProviderInitPolicy {
    private PendingProviderInitPolicy() { }

    public static boolean isAuthorized(int callingUid, int hostUid, int callingPid,
                                       int originPid, int serverPid, int originUid,
                                       int callerSlot, int recordSlot, int slotCount,
                                       int registeredPid, String requestedAuthority,
                                       String expectedAuthority, int recordUserId,
                                       int currentUserId, long recordGeneration,
                                       long currentGeneration, boolean userEnabled,
                                       boolean currentPendingStart, boolean ownsSlot,
                                       boolean connecting, boolean cancelled, boolean retired) {
        return hostUid >= 0 && callingUid == hostUid && callingPid > 0
                && serverPid > 0 && originPid == serverPid && originUid == hostUid
                && slotCount > 0 && callerSlot >= 0 && callerSlot < slotCount
                && callerSlot == recordSlot
                && (registeredPid <= 0 || registeredPid == callingPid)
                && requestedAuthority != null && !requestedAuthority.isEmpty()
                && requestedAuthority.equals(expectedAuthority)
                && recordUserId >= 0 && currentUserId == recordUserId
                && recordGeneration > 0L && currentGeneration == recordGeneration && userEnabled
                && currentPendingStart && ownsSlot && connecting && !cancelled && !retired;
    }
}
