package com.nexbox.core.fake.service;

final class SupervisionCallPolicy {
    private SupervisionCallPolicy() { }

    static boolean rejectUnboundGuestCall(boolean guestProcess, boolean appConfigBound,
            boolean objectMethod) {
        return guestProcess && !appConfigBound && !objectMethod;
    }
}
