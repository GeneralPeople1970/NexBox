package com.nexbox.core.fake.service;

final class ShortcutManagerRawIpcPolicy {
    private ShortcutManagerRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
