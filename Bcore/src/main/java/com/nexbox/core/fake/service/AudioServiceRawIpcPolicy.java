package com.nexbox.core.fake.service;

final class AudioServiceRawIpcPolicy {
    private AudioServiceRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
