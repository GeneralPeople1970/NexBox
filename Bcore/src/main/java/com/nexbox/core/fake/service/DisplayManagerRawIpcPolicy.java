package com.nexbox.core.fake.service;

final class DisplayManagerRawIpcPolicy {
    private DisplayManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawDump(boolean guestProcess) {
        return guestProcess;
    }
}
