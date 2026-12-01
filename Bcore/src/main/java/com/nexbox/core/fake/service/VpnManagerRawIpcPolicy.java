package com.nexbox.core.fake.service;

final class VpnManagerRawIpcPolicy {
    private VpnManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
