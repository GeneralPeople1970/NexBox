package com.nexbox.core.core.system.am;

import android.os.IBinder;
import android.os.SystemClock;

import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One bounded confirmation; caller PID, ProcessRecord and generation are checked by the registry. */
public final class ContentObserverOwnership {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TIMEOUT_MS = 2_000L;
    public final long challenge = RANDOM.nextLong();
    public final IBinder callbackToken;
    private final long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
    private final CountDownLatch completion = new CountDownLatch(1);
    private boolean confirmed;
    private boolean canceled;

    public ContentObserverOwnership(IBinder callbackToken) {
        if (callbackToken == null) throw new IllegalArgumentException("Missing content observer proof");
        this.callbackToken = callbackToken;
    }

    public synchronized boolean confirm(long value, IBinder proof) {
        if (canceled || value != challenge || callbackToken != proof
                || (!confirmed && SystemClock.elapsedRealtime() >= deadline)) return false;
        confirmed = true;
        completion.countDown();
        return true;
    }

    public boolean await() throws InterruptedException {
        long remaining = Math.max(0L, deadline - SystemClock.elapsedRealtime());
        completion.await(remaining, TimeUnit.MILLISECONDS);
        return isConfirmed();
    }

    public synchronized boolean isConfirmed() { return confirmed && !canceled; }

    public synchronized void cancel() {
        canceled = true;
        completion.countDown();
    }
}
