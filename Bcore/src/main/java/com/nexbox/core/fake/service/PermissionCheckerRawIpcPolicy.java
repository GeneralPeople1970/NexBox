package com.nexbox.core.fake.service;

final class PermissionCheckerRawIpcPolicy {
    private PermissionCheckerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
