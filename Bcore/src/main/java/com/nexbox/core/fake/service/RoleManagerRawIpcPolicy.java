package com.nexbox.core.fake.service;

final class RoleManagerRawIpcPolicy {
    private RoleManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
