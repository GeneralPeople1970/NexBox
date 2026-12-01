package com.nexbox.core.fake.service;

final class TelephonyRawIpcPolicy {
    private TelephonyRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
