package com.nexbox.core.core.system.am;

import android.os.IBinder;

interface IBClipboardListener {
    // Oneway Binder has no caller PID. A per-listener capability authenticates the
    // callback channel; confirmation still proves the guest PID with synchronous IPC.
    oneway void verifyOwner(long challenge, in IBinder callbackToken);
    oneway void onPrimaryClipChanged(long registrationId, in IBinder callbackToken);
}
