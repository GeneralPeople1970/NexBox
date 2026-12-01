package com.nexbox.core.fake.service;

final class NetworkManagementRawIpcPolicy {
    private NetworkManagementRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
