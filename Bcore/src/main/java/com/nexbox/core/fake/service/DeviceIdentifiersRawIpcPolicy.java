package com.nexbox.core.fake.service;

final class DeviceIdentifiersRawIpcPolicy {
    private DeviceIdentifiersRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
