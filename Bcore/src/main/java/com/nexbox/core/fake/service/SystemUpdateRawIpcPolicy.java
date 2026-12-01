package com.nexbox.core.fake.service;

final class SystemUpdateRawIpcPolicy {
    private SystemUpdateRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
