package com.nexbox.core.fake.service;

final class BiometricRawIpcPolicy {
    private BiometricRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
