package com.nexbox.core.fake.service;

import java.util.Arrays;

final class NotificationDelegateCallPolicy {
    private static final String STRING = "java.lang.String";
    private static final String INT = "int";

    enum Decision {
        REJECT_WRITE,
        EMPTY_DELEGATE,
        SELF_ONLY
    }

    private NotificationDelegateCallPolicy() { }

    static boolean isDelegateMethod(String method) {
        return "setNotificationDelegate".equals(method)
                || "getNotificationDelegate".equals(method)
                || "canNotifyAsPackage".equals(method);
    }

    static Decision classify(String method, String returnType, String... parameterTypes) {
        if ("setNotificationDelegate".equals(method)
                && matches(returnType, parameterTypes, "void", STRING, STRING)) {
            return Decision.REJECT_WRITE;
        }
        if ("getNotificationDelegate".equals(method)
                && matches(returnType, parameterTypes, STRING, STRING)) {
            return Decision.EMPTY_DELEGATE;
        }
        if ("canNotifyAsPackage".equals(method)
                && matches(returnType, parameterTypes, "boolean", STRING, STRING, INT)) {
            return Decision.SELF_ONLY;
        }
        throw new UnsupportedOperationException(
                "Unsupported guest notification delegate signature");
    }

    static boolean canNotifyAsPackage(String targetPackage, String guestPackage) {
        return targetPackage != null && !targetPackage.isEmpty()
                && guestPackage != null && !guestPackage.isEmpty()
                && guestPackage.equals(targetPackage);
    }

    static boolean isCurrentVirtualUser(int requestedUserId, int guestUserId, int hostUserId) {
        if (guestUserId < 0) return false;
        return requestedUserId == guestUserId || hostUserId >= 0 && requestedUserId == hostUserId;
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
            String expectedReturnType, String... expectedParameters) {
        return expectedReturnType.equals(actualReturnType)
                && Arrays.equals(actualParameters, expectedParameters);
    }
}
