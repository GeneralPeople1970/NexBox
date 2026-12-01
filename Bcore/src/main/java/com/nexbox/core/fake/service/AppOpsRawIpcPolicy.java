package com.nexbox.core.fake.service;

final class AppOpsRawIpcPolicy {
    private AppOpsRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
