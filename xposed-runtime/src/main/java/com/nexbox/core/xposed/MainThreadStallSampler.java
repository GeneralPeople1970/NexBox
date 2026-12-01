package com.nexbox.core.xposed;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.atomic.AtomicLong;

/** Opt-in queue-latency evidence, not an ANR detector or a recovery mechanism. */
final class MainThreadStallSampler {
    private static final String TAG = "MainThreadStall";
    private static final AtomicLong IDS = new AtomicLong();
    private static Session active;

    private MainThreadStallSampler() { }

    static synchronized void configurationChanged(boolean enabled) {
        if (!enabled) {
            if (active != null) active.stop();
            active = null;
        } else if (active == null) {
            Looper looper = Looper.getMainLooper();
            if (looper == null) return;
            Session session = new Session(looper);
            session.start();
            active = session;
        }
    }

    private static final class Session implements Runnable {
        private final Handler main;
        private final Thread mainThread;
        private final Thread worker;
        private volatile boolean stopped;
        private volatile Heartbeat heartbeat;

        private static final class Heartbeat implements Runnable {
            volatile long acknowledgedAt;
            @Override public void run() { acknowledgedAt = SystemClock.uptimeMillis(); }
        }

        Session(Looper looper) {
            main = new Handler(looper);
            mainThread = looper.getThread();
            worker = new Thread(this, "NexBox-StallSampler");
            worker.setDaemon(true);
        }

        void start() { worker.start(); }

        void stop() {
            stopped = true;
            cancelHeartbeat();
            worker.interrupt();
        }

        private void cancelHeartbeat() {
            Heartbeat pending = heartbeat;
            if (pending != null) main.removeCallbacks(pending);
        }

        @Override public void run() {
            long postedAt = 0;
            long id = 0;
            int sampled = 0;
            try {
                while (!stopped) {
                    if (!RuntimeLog.isEnabled(Log.DEBUG)) {
                        // Configuration owns cancellation. Exiting here could race a fast re-enable
                        // that still sees this session as active, leaving sampling disabled.
                        cancelHeartbeat();
                        postedAt = 0;
                        sampled = 0;
                        Thread.sleep(500);
                        continue;
                    }
                    long now = SystemClock.uptimeMillis();
                    if (postedAt == 0) {
                        Heartbeat pending = new Heartbeat();
                        heartbeat = pending;
                        postedAt = now;
                        sampled = 0;
                        id = IDS.incrementAndGet();
                        if (!main.post(pending)) return;
                        // A concurrent opt-out may have removed the callback just before post().
                        if (stopped) { main.removeCallbacks(pending); return; }
                    } else if (heartbeat.acknowledgedAt != 0) {
                        if (sampled != 0) {
                            write("stage=recovered id=" + id + " blockedMs="
                                    + Math.max(0, heartbeat.acknowledgedAt - postedAt)
                                    + " measurement=mainQueueLatency");
                        }
                        postedAt = 0;
                    } else {
                        long delay = now - postedAt;
                        if (delay >= 3_000 && (sampled & 1) == 0) {
                            sample(id, postedAt, 3_000);
                            sampled |= 1;
                        }
                        if (delay >= 10_000 && (sampled & 2) == 0) {
                            sample(id, postedAt, 10_000);
                            sampled |= 2;
                        }
                    }
                    Thread.sleep(500);
                }
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (Throwable unavailable) {
                // Optional diagnostics cannot terminate an application or its main Looper.
            } finally {
                cancelHeartbeat();
                synchronized (MainThreadStallSampler.class) {
                    if (active == this) active = null;
                }
            }
        }

        private void sample(long id, long postedAt, int threshold) {
            if (stopped || heartbeat.acknowledgedAt != 0 || !RuntimeLog.isEnabled(Log.DEBUG)) return;
            StackTraceElement[] stack = mainThread.getStackTrace();
            if (stopped || heartbeat.acknowledgedAt != 0 || !RuntimeLog.isEnabled(Log.DEBUG)) return;
            StringBuilder message = new StringBuilder(2048);
            message.append("stage=blocked id=").append(id).append(" thresholdMs=").append(threshold)
                    .append(" blockedMs=").append(SystemClock.uptimeMillis() - postedAt)
                    .append(" measurement=mainQueueLatency threadState=").append(mainThread.getState())
                    .append(" totalFrames=").append(stack.length).append(" maxFrames=48");
            int count = 0;
            for (; count < stack.length && count < 48 && message.length() < 5_800; count++) {
                String frame = stack[count].toString();
                message.append("\n at ").append(frame, 0, Math.min(frame.length(), 160));
            }
            if (count < stack.length) message.append("\n[stack truncated]");
            write(message.toString());
        }

        private void write(String message) {
            if (!stopped && RuntimeLog.isEnabled(Log.DEBUG)) RuntimeLog.d(TAG, message);
        }
    }
}
