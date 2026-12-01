package com.nexbox.core.fake.service;

final class BlobStoreRawIpcPolicy {
    private BlobStoreRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
