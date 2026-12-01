package com.nexbox.core.core.env;

public final class ExternalActivityGuardIdentity {
    private ExternalActivityGuardIdentity() { }

    public static String preferenceKey(String packageName, int userId, long userGeneration) {
        if (packageName == null || packageName.isEmpty() || userId < 0 || userGeneration <= 0L) {
            throw new IllegalArgumentException("A current guest identity is required");
        }
        return "guard_until_" + userId + "_" + userGeneration + "_" + packageName;
    }

    public static String processKey(String packageName, int userId, long userGeneration) {
        return userId + ":" + userGeneration + ":" + packageName;
    }
}
