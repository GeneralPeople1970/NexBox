package com.nexbox.core.fake.service;

final class AccessibilityManagerRawIpcPolicy {
    private AccessibilityManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
