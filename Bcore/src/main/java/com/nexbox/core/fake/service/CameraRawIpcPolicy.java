package com.nexbox.core.fake.service;

final class CameraRawIpcPolicy {
    private CameraRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
