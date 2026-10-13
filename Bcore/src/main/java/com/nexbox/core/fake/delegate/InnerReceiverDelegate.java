package com.nexbox.core.fake.delegate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import java.util.HashMap;
import java.util.Map;
import black.android.content.BRBroadcastReceiver;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.GuestBroadcastCompletion;
import com.nexbox.core.core.system.am.IBroadcastDelivery;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.Slog;

/** OS callbacks remain OS callbacks; virtual callbacks carry server-issued completion tokens. */
public final class InnerReceiverDelegate {
    private static final Map<IBinder, InnerReceiverDelegate> RECEIVERS = new HashMap<>();
    private final IIntentReceiver original;
    private final Object dispatcher;
    private final BroadcastReceiver receiver;
    private final Context context;
    private final Handler handler;
    private volatile boolean registered;
    private final IBroadcastDelivery delivery = new IBroadcastDelivery.Stub() {
        @Override public void receive(ReceiverData data) {
            if (data == null || data.data == null || data.data.mToken == null || data.intent == null) {
                throw new IllegalArgumentException("Incomplete virtual broadcast delivery");
            }
            GuestBroadcastCompletion.register(data.data);
            if (!handler.post(() -> receiveVirtual(data))) GuestBroadcastCompletion.fail(data.data, null);
        }
    };

    private InnerReceiverDelegate(IIntentReceiver original) {
        this.original = original;
        ReceiverDispatcherCompat resolved = ReceiverDispatcherCompat.resolve(original);
        dispatcher = resolved.dispatcher;
        receiver = resolved.receiver;
        context = resolved.context;
        handler = resolved.handler;
    }

    public static synchronized InnerReceiverDelegate getDelegate(IBinder binder) { return RECEIVERS.get(binder); }

    public static synchronized InnerReceiverDelegate createProxy(IIntentReceiver base) {
        if (base == null || base.asBinder() == null) throw new IllegalArgumentException("Receiver Binder is missing");
        InnerReceiverDelegate delegate = RECEIVERS.get(base.asBinder());
        if (delegate == null) {
            delegate = new InnerReceiverDelegate(base);
            RECEIVERS.put(base.asBinder(), delegate);
        }
        return delegate;
    }

    public void registerVirtual(IntentFilter filter, String permission, int flags) throws RemoteException {
        boolean previous = registered;
        registered = true;
        try {
            NexBoxCore.getBActivityManager().getService().registerBroadcastReceiver(delivery.asBinder(), filter, permission, flags);
            Slog.dLazy("InnerReceiverDelegate", () -> "action=registerReceiver stage=virtualRegistered"
                    + " flags=" + flags + " actions=" + (filter == null ? 0 : filter.countActions()));
        } catch (RemoteException | RuntimeException failure) {
            registered = previous;
            throw failure;
        }
    }

    public void unregisterVirtual() throws RemoteException {
        registered = false;
        try {
            NexBoxCore.getBActivityManager().getService().unregisterBroadcastReceiver(delivery.asBinder());
            Slog.dLazy("InnerReceiverDelegate", () -> "action=unregisterReceiver stage=virtualUnregistered");
        } finally {
            discardIfUnregistered();
        }
    }

    public void discardIfUnregistered() {
        synchronized (InnerReceiverDelegate.class) {
            if (!registered) {
                RECEIVERS.remove(original.asBinder(), this);
            }
        }
    }

    private void receiveVirtual(ReceiverData data) {
        BroadcastReceiver.PendingResult result = null;
        try {
            if (!registered || Boolean.TRUE.equals(Reflector.with(dispatcher).field("mForgotten").get())) {
                GuestBroadcastCompletion.fail(data.data, null);
                return;
            }
            result = data.data.build();
            if (result == null) throw new IllegalStateException("Virtual broadcast result unavailable");
            ClassLoader loader = receiver.getClass().getClassLoader();
            data.intent.setExtrasClassLoader(loader);
            if (data.data.mResultExtras != null) data.data.mResultExtras.setClassLoader(loader);
            BRBroadcastReceiver.get(receiver).setPendingResult(result);
            receiver.onReceive(context, data.intent);
            BroadcastReceiver.PendingResult remaining = BRBroadcastReceiver.get(receiver).getPendingResult();
            if (remaining != null) remaining.finish();
        } catch (Throwable failure) {
            GuestBroadcastCompletion.fail(data.data, result);
            Slog.e("InnerReceiverDelegate", "Virtual dynamic receiver failed", failure);
        }
    }

}
