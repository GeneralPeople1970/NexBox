package com.nexbox.core.fake.service;

final class ActivityTaskQueryPolicy {
    private ActivityTaskQueryPolicy() { }

    static boolean isHostTaskQuery(String methodName) {
        return "getAppTasks".equals(methodName) || "getRecentTasks".equals(methodName)
                || "getTasks".equals(methodName);
    }
}
