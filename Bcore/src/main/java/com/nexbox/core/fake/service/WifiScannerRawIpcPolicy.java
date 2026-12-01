package com.nexbox.core.fake.service;

final class WifiScannerRawIpcPolicy {
    private WifiScannerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
