package com.nexbox.core.fake.service;

final class AccountManagerRawIpcPolicy {
    private AccountManagerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
