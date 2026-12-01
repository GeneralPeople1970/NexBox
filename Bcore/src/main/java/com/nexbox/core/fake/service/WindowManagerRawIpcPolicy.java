package com.nexbox.core.fake.service;

final class WindowManagerRawIpcPolicy {
    private WindowManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
