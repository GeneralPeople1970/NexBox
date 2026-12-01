package com.nexbox.core.fake.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class ConnectivityDiagnosticsCachePolicy {
    enum CleanupResult {
        RELEASED,
        ABSENT,
        UNCONFIRMED
    }

    private ConnectivityDiagnosticsCachePolicy() { }

    static CleanupResult removeCallbackByIdentity(ConcurrentHashMap<?, ?> callbacks,
            Class<?> callbackType, Object callbackBinder) {
        if (callbacks == null || callbackType == null || callbackBinder == null) {
            return CleanupResult.UNCONFIRMED;
        }
        Object callback = null;
        for (Map.Entry<?, ?> entry : callbacks.entrySet()) {
            if (entry.getValue() != callbackBinder) continue;
            if (!callbackType.isInstance(entry.getKey())) return CleanupResult.UNCONFIRMED;
            if (callback != null) return CleanupResult.UNCONFIRMED;
            callback = entry.getKey();
        }
        if (callback == null) return CleanupResult.ABSENT;
        removeIfSameValue(callbacks, callback, callbackBinder);
        for (Map.Entry<?, ?> entry : callbacks.entrySet()) {
            if (entry.getValue() == callbackBinder) return CleanupResult.UNCONFIRMED;
        }
        return CleanupResult.RELEASED;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void removeIfSameValue(ConcurrentHashMap<?, ?> callbacks, Object callback,
            Object callbackBinder) {
        ((ConcurrentHashMap) callbacks).computeIfPresent(callback,
                (key, currentValue) -> currentValue == callbackBinder ? null : currentValue);
    }
}
