package com.nexbox.core.core.system.am;

public final class JobCallerPolicy {
    private JobCallerPolicy() { }

    public static boolean isCurrentGuest(int callingUid, int hostUid, int callingPid,
            int callerPid, boolean processStillRegistered, boolean callerBinderAlive,
            int callerUserId, long callerGeneration, int currentUserId,
            long currentGeneration, boolean userEnabled) {
        return hostUid >= 0 && callingUid == hostUid && callingPid > 0
                && callerPid == callingPid && processStillRegistered && callerBinderAlive
                && callerUserId >= 0 && callerUserId == currentUserId
                && callerGeneration > 0L && callerGeneration == currentGeneration
                && userEnabled;
    }
}
