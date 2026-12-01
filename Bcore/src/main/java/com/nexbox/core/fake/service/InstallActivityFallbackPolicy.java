package com.nexbox.core.fake.service;

import com.nexbox.core.utils.compat.ActivityManagerCompat;

final class InstallActivityFallbackPolicy {
    private InstallActivityFallbackPolicy() { }

    static boolean mayFallbackToHostInstaller(boolean guestProcess, boolean containerHandled) {
        return !guestProcess && !containerHandled;
    }

    static int guestFailureResult(Class<?> returnType) {
        if (returnType != int.class) {
            throw new UnsupportedOperationException("Unsupported guest activity start result type");
        }
        return ActivityManagerCompat.START_INTENT_NOT_RESOLVED;
    }
}
