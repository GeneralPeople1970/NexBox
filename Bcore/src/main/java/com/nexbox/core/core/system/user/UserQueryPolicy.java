package com.nexbox.core.core.system.user;

public final class UserQueryPolicy {
    private UserQueryPolicy() {}

    public static boolean canAccessUser(int requestedUserId, int callerUserId) {
        return callerUserId >= 0 && requestedUserId == callerUserId;
    }

    public static boolean isCurrentGuest(int guestUserId, long guestGeneration,
                                         int currentUserId, long currentGeneration,
                                         boolean enabled) {
        return guestUserId >= 0 && guestGeneration > 0
                && currentUserId == guestUserId
                && currentGeneration == guestGeneration
                && enabled;
    }
}
