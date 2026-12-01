package com.nexbox.core.fake.service;

final class InputMethodRawIpcPolicy {
    private InputMethodRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
