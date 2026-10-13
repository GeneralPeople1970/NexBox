package com.nexbox.core.app;

import android.content.BroadcastReceiver;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.entity.am.PendingResultData;
import com.nexbox.core.utils.Slog;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Routes framework PendingResult.finish() back to its virtual delivery. */
public final class GuestBroadcastCompletion {
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<IBinder, Entry> PENDING = new HashMap<>();
    // PendingResult retains its token, so late/duplicate finishes remain recognized without
    // retaining every completed delivery for the lifetime of the guest process.
    private static final Map<IBinder, Boolean> OWNED = new WeakHashMap<>();
    private static final long RETENTION_MS = 60_000;

    private GuestBroadcastCompletion() {
    }

    public static void register(PendingResultData data) {
        synchronized (PENDING) {
            OWNED.put(data.mToken, Boolean.TRUE);
            Entry entry = new Entry(data);
            PENDING.put(data.mToken, entry);
            HANDLER.postDelayed(entry.expire, RETENTION_MS);
        }
    }

    public static boolean finish(IBinder token, int code, String result,
                                 Bundle extras, boolean abort) {
        Entry entry;
        synchronized (PENDING) {
            if (!OWNED.containsKey(token)) {
                return false;
            }
            entry = PENDING.remove(token);
        }
        if (entry != null) {
            HANDLER.removeCallbacks(entry.expire);
            PendingResultData data = entry.data;
            data.mResultCode = code;
            data.mResultData = result;
            data.mResultExtras = extras;
            data.mAbortBroadcast = abort;
            data.mFinished = true;
            report(data);
        }
        return true;
    }

    public static void fail(PendingResultData original, BroadcastReceiver.PendingResult pending) {
        PendingResultData result = original;
        if (pending != null) {
            try {
                result = new PendingResultData(pending);
            } catch (Throwable error) {
                Slog.e("GuestBroadcastCompletion", "Unable to read receiver result", error);
            }
        }
        finish(original.mToken, result.mResultCode, result.mResultData,
                result.mResultExtras, result.mAbortBroadcast);
    }

    private static void report(PendingResultData data) {
        try {
            NexBoxCore.getBActivityManager().finishBroadcast(data);
        } catch (Throwable error) {
            // Server-side timeout/process death still releases the host delivery.
            Slog.e("GuestBroadcastCompletion", "Unable to finish virtual broadcast", error);
        }
    }

    private static final class Entry {
        final PendingResultData data;
        final Runnable expire;

        Entry(PendingResultData data) {
            this.data = data;
            expire = () -> {
                synchronized (PENDING) {
                    if (PENDING.get(data.mToken) == this) {
                        PENDING.remove(data.mToken);
                    }
                }
            };
        }
    }
}
