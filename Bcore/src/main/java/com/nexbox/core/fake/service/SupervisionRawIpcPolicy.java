package com.nexbox.core.fake.service;

final class SupervisionRawIpcPolicy {
    private SupervisionRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
