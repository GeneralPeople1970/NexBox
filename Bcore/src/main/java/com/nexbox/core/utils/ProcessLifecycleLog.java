package com.nexbox.core.utils;

import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.xposed.RuntimeLog;

/** Observations and requests are separate; none of these events supplies an OS exit reason. */
public final class ProcessLifecycleLog {
    private static final String TAG = "ProcessLifecycle";

    private ProcessLifecycleLog() { }

    public static void record(String stage, String reason, ProcessRecord record, String details) {
        try {
            if (record == null || !Slog.isLoggable(TAG, Log.WARN)) return;
            write(stage, reason, "pid=" + record.pid + " package=" + record.getPackageName()
                    + " process=" + record.processName + " userId=" + record.userId
                    + " generation=" + record.userGeneration + " slot=" + record.bpid, details);
        } catch (Throwable unavailable) {
            // A diagnostic failure must not prevent retirement, including during memory exhaustion.
        }
    }

    public static void guest(String stage, String reason, AppConfig config, String details) {
        try {
            if (!Slog.isLoggable(TAG, Log.WARN)) return;
            String identity = config == null ? "identity=unbound" : "package=" + config.packageName
                    + " process=" + config.processName + " userId=" + config.userId
                    + " generation=" + config.userGeneration + " slot=" + config.bpid;
            write(stage, reason, "pid=" + Process.myPid() + " " + identity, details);
        } catch (Throwable unavailable) {
            // The captured identity is diagnostic only and must not delay the original exit.
        }
    }

    public static void self(String stage, String reason, String details) {
        try {
            if (!Slog.isLoggable(TAG, Log.WARN)) return;
            write(stage, reason, "pid=" + Process.myPid() + " " + RuntimeLog.getProcessContext(), details);
        } catch (Throwable unavailable) {
            // Terminal logging must remain best effort even when the original failure is an Error.
        }
    }

    private static void write(String stage, String reason, String identity, String details) {
        Slog.w(TAG, "action=processLifecycle stage=" + stage + " reason=" + reason
                + " " + identity + " sourcePid=" + Process.myPid()
                + " wallTimeMs=" + System.currentTimeMillis()
                + " elapsedRealtimeMs=" + SystemClock.elapsedRealtime()
                + (details == null || details.isEmpty() ? "" : " " + details));
    }
}
