package com.nexbox.core.fake.service;

final class ActivityClientRefreshPolicy {
    private ActivityClientRefreshPolicy() { }

    static boolean shouldRefresh(boolean guestProcess, boolean tiramisuOrLater) {
        return guestProcess && tiramisuOrLater;
    }
}
