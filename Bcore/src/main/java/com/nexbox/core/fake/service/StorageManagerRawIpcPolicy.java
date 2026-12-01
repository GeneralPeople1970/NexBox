package com.nexbox.core.fake.service;

final class StorageManagerRawIpcPolicy {
    private StorageManagerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
