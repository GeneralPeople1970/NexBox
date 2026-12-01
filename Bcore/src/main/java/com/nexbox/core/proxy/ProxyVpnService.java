package com.nexbox.core.proxy;

import android.content.Intent;
import android.net.VpnService;

import com.nexbox.core.utils.Slog;

public class ProxyVpnService extends VpnService {
    private static final String TAG = "ProxyVpnService";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Slog.w(TAG, "Refusing standalone VPN startup because packet forwarding is unavailable");
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        super.onRevoke();
        Slog.w(TAG, "VPN service authorization revoked");
    }
}
