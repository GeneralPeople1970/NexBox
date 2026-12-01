package com.nexbox.core.fake.service;

import android.os.SystemClock;
import com.nexbox.core.utils.Slog;

/** Bounded service/operation classifications only; no request, token or account payloads. */
public final class ServiceContractDiagnostics {
    private static long window;
    private static int count;

    private ServiceContractDiagnostics() { }

    public static void record(String service, String method, String stage, String reason) {
        try {
            synchronized (ServiceContractDiagnostics.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - window >= 60_000) { window = now; count = 0; }
                if (count++ >= 60) return;
            }
            Slog.w("ServiceContract", "service=" + service + " method=" + method
                    + " stage=" + stage + " reason=" + reason);
        } catch (Throwable ignored) { /* Preserve the real service result/failure. */ }
    }
}
