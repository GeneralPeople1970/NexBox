package com.nexbox.core.fake.service;

final class PersistentDataBlockRawIpcPolicy {
    private PersistentDataBlockRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
