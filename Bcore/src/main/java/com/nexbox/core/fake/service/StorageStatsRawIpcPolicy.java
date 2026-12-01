package com.nexbox.core.fake.service;

final class StorageStatsRawIpcPolicy {
    private StorageStatsRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
