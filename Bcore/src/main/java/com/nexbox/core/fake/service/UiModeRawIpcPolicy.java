package com.nexbox.core.fake.service;

final class UiModeRawIpcPolicy {
    private UiModeRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
