package com.nexbox.core.fake.service;

final class PermissionManagerRawIpcPolicy {
    private PermissionManagerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
