package com.nexbox.core.fake.service;

final class CameraServiceRecoveryPolicy {
    static final int MAX_RAW_LOOKUP_ATTEMPTS = 3;

    private CameraServiceRecoveryPolicy() { }

    static boolean mayReconnect(boolean currentBinderAlive, boolean callerIsCameraManagerGlobal) {
        return !currentBinderAlive && callerIsCameraManagerGlobal;
    }

    static boolean acceptsRawService(boolean available, boolean alive, boolean isProxy,
            boolean descriptorMatches) {
        return available && alive && !isProxy && descriptorMatches;
    }
}
