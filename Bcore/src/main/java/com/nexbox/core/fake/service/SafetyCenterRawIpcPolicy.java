package com.nexbox.core.fake.service;

final class SafetyCenterRawIpcPolicy {
    private SafetyCenterRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
