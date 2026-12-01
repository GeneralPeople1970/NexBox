package com.nexbox.core.fake.service;

final class UserManagerRawIpcPolicy {
    private UserManagerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
