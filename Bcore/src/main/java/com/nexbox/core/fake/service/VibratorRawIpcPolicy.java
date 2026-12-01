package com.nexbox.core.fake.service;

final class VibratorRawIpcPolicy {
    private VibratorRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
