package com.nexbox.core.utils;

import android.os.SystemClock;

/** Fixed lifecycle metadata only. Never pass notification, Intent, URI or exception messages. */
public final class ForegroundServiceDiagnostics {
    private static long window;
    private static int count;
    private ForegroundServiceDiagnostics() { }

    public static void record(String metadata) {
        synchronized (ForegroundServiceDiagnostics.class) {
            long now = SystemClock.elapsedRealtime();
            if (now - window >= 60_000L) { window = now; count = 0; }
            if (count++ >= 60) return;
        }
        if (metadata.contains("stage=systemReturned")) Slog.d("ForegroundService", metadata);
        else Slog.w("ForegroundService", metadata);
    }
}
