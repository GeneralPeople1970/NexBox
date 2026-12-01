package com.nexbox.core.fake.service;

final class PhoneSubInfoRawIpcPolicy {
    private PhoneSubInfoRawIpcPolicy() { }

    static boolean exposeWrapperBinder(boolean guestProcess) {
        return guestProcess;
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }

    static boolean suppressRealLineNumberFallback(String methodName, boolean syntheticResultHandled) {
        return "getLine1NumberForSubscriber".equals(methodName) && !syntheticResultHandled;
    }
}
