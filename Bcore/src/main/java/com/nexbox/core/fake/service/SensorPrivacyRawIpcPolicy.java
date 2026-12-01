package com.nexbox.core.fake.service;

final class SensorPrivacyRawIpcPolicy {
    private SensorPrivacyRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
