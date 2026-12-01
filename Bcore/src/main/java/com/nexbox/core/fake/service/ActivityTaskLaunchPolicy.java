package com.nexbox.core.fake.service;

final class ActivityTaskLaunchPolicy {
    private ActivityTaskLaunchPolicy() {
    }

    static boolean rejectUnregisteredGuestLaunch(String methodName, boolean handlerRegistered) {
        if (handlerRegistered || methodName == null) return false;
        return methodName.startsWith("startActivity")
                || methodName.startsWith("startActivities")
                || "startNextMatchingActivity".equals(methodName);
    }

    static boolean rejectsCrossUserActivities(Object[] arguments, int hostUserId) {
        return arguments == null || arguments.length != 8
                || !(arguments[7] instanceof Integer)
                || (Integer) arguments[7] != hostUserId;
    }
}
