package com.nexbox.core.core.system.notification;

public final class NotificationCallerPolicy {
    private NotificationCallerPolicy() { }

    public static boolean isCurrentGuest(int callingUid, int hostUid, int callingPid,
            int recordUid, int recordPid, int recordUserId, long recordGeneration,
            int requestedUserId, int currentUserId, long currentGeneration,
            boolean userEnabled, boolean processStillRegistered, boolean clientBinderAlive) {
        return hostUid >= 0 && callingUid == hostUid && callingPid > 0
                && recordUid == hostUid && recordPid == callingPid
                && recordUserId == requestedUserId && requestedUserId == currentUserId
                && recordGeneration > 0L && recordGeneration == currentGeneration
                && userEnabled && processStillRegistered && clientBinderAlive;
    }
}
