package com.nexbox.core.fake.service;

final class PowerManagerRawIpcPolicy {
    private PowerManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
