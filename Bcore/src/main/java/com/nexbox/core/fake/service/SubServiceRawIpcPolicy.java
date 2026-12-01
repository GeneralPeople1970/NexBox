package com.nexbox.core.fake.service;

final class SubServiceRawIpcPolicy {
    private SubServiceRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
