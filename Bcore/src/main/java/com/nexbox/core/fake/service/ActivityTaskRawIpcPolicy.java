package com.nexbox.core.fake.service;

final class ActivityTaskRawIpcPolicy {
    private ActivityTaskRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
