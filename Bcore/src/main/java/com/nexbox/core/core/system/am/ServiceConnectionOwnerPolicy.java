package com.nexbox.core.core.system.am;

final class ServiceConnectionOwnerPolicy {
    private ServiceConnectionOwnerPolicy() { }

    static boolean matches(int registeredAppId, int registeredUserId, long registeredGeneration,
            int callerAppId, int callerUserId, long callerGeneration, int requestedUserId) {
        return registeredAppId >= 0 && registeredUserId >= 0 && registeredUserId == requestedUserId
                && registeredGeneration > 0L && registeredAppId == callerAppId
                && registeredUserId == callerUserId && registeredGeneration == callerGeneration;
    }
}
