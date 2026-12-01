package com.nexbox.core.core.system.am;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import com.nexbox.core.utils.Slog;

/** One core-lifetime subscription to a protected, public, payload-free system state signal. */
final class MicrophoneMuteSignalRelay {
    private BroadcastReceiver receiver;
    private volatile boolean confirmed;

    static boolean observes(IntentFilter filter) {
        return filter != null && filter.match(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED,
                null, null, null, null, "NexBox") >= 0;
    }

    static Intent signal() {
        // No incoming extras, sender identity, URI, component, package or sticky result crosses.
        return new Intent(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY);
    }

    synchronized void ensureRegistered(Handler handler, Runnable changed) {
        if (receiver != null) {
            if (!confirmed) throw new IllegalStateException("Microphone signal registration is unconfirmed");
            return;
        }
        if (!NexBoxCore.get().isServerProcess()) throw new SecurityException("Microphone relay is core-owned");
        BroadcastReceiver prepared = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (confirmed && intent != null && AudioManager.ACTION_MICROPHONE_MUTE_CHANGED.equals(intent.getAction())) {
                    changed.run();
                }
            }
        };
        Context context = NexBoxCore.getContext();
        receiver = prepared;
        long identity = Binder.clearCallingIdentity();
        try {
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(prepared, filter, null, handler, Context.RECEIVER_NOT_EXPORTED);
            } else {
                // API31/32 lack NOT_EXPORTED. This action is checked protected by the core
                // before registration; ordinary apps cannot send it through system_server.
                context.registerReceiver(prepared, filter, null, handler);
            }
            confirmed = true;
        } catch (RuntimeException failure) {
            // A lost registration reply is not evidence of no side effect. Do not duplicate
            // the subscription on another add, or deliver from an unconfirmed receiver.
            ServiceContractDiagnostics.record("Audio", "observeMicrophoneMute", "unconfirmed",
                    "microphone_signal_registration_unconfirmed");
            throw failure;
        } finally { Binder.restoreCallingIdentity(identity); }
        Slog.d("AudioServiceProxy", "action=observeMicrophoneMute stage=systemRegistered scope=coreLifetime");
    }
}
