package com.nexbox.core.fake.delegate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import black.android.content.BRBroadcastReceiver;
import black.android.content.BRIIntentReceiver;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.GuestBroadcastCompletion;
import com.nexbox.core.core.system.am.IBroadcastDelivery;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.Slog;

/** OS callbacks remain OS callbacks; virtual callbacks carry server-issued completion tokens. */
public final class InnerReceiverDelegate extends IIntentReceiver.Stub {
    private static final Map<IBinder, InnerReceiverDelegate> RECEIVERS = new HashMap<>();
    private final IIntentReceiver original;
    private final Object dispatcher;
    private final BroadcastReceiver receiver;
    private final Context context;
    private final Handler handler;
    private volatile boolean registered;
    private final IBroadcastDelivery delivery = new IBroadcastDelivery.Stub() {
        @Override public void receive(ReceiverData data) {
            GuestBroadcastCompletion.register(data.data);
            if (!handler.post(() -> receiveVirtual(data))) GuestBroadcastCompletion.fail(data.data, null);
        }
    };

    private InnerReceiverDelegate(IIntentReceiver original) {
        this.original = original;
        WeakReference<?> reference = BRLoadedApkReceiverDispatcherInnerReceiver.get(original).mDispatcher();
        dispatcher = reference == null ? null : reference.get();
        if (dispatcher == null) throw new IllegalStateException("Receiver dispatcher unavailable");
        try {
            receiver = Reflector.with(dispatcher).field("mReceiver").get();
            context = Reflector.with(dispatcher).field("mContext").get();
            handler = Reflector.with(dispatcher).field("mActivityThread").get();
        } catch (Exception failure) {
            throw new IllegalStateException("Unsupported receiver dispatcher", failure);
        }
        if (receiver == null || context == null || handler == null) throw new IllegalStateException("Incomplete receiver dispatcher");
    }

    public static synchronized InnerReceiverDelegate getDelegate(IBinder binder) { return RECEIVERS.get(binder); }

    public static synchronized IIntentReceiver createProxy(IIntentReceiver base) {
        if (base instanceof InnerReceiverDelegate) return base;
        InnerReceiverDelegate delegate = RECEIVERS.get(base.asBinder());
        if (delegate == null) {
            delegate = new InnerReceiverDelegate(base);
            RECEIVERS.put(base.asBinder(), delegate);
            RECEIVERS.put(delegate.asBinder(), delegate);
        }
        return delegate;
    }

    public void registerVirtual(IntentFilter filter, String permission, int flags) throws RemoteException {
        boolean previous = registered;
        registered = true;
        try {
            NexBoxCore.getBActivityManager().getService().registerBroadcastReceiver(delivery.asBinder(), filter, permission, flags);
        } catch (RemoteException | RuntimeException failure) {
            registered = previous;
            throw failure;
        }
    }

    public void unregisterVirtual() throws RemoteException {
        registered = false;
        try {
            NexBoxCore.getBActivityManager().getService().unregisterBroadcastReceiver(delivery.asBinder());
        } finally {
            discardIfUnregistered();
        }
    }

    public void discardIfUnregistered() {
        synchronized (InnerReceiverDelegate.class) {
            if (!registered) {
                RECEIVERS.remove(original.asBinder());
                RECEIVERS.remove(asBinder());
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
            data.intent.setExtrasClassLoader(context.getClassLoader());
            BRBroadcastReceiver.get(receiver).setPendingResult(result);
            receiver.onReceive(context, data.intent);
            BroadcastReceiver.PendingResult remaining = BRBroadcastReceiver.get(receiver).getPendingResult();
            if (remaining != null) remaining.finish();
        } catch (Throwable failure) {
            GuestBroadcastCompletion.fail(data.data, result);
            Slog.e("InnerReceiverDelegate", "Virtual dynamic receiver failed", failure);
        }
    }

    @Override public void performReceive(Intent intent, int resultCode, String data, Bundle extras,
            boolean ordered, boolean sticky, int sendingUser) throws RemoteException {
        // Never interpret external _B_|_target_ or _B_|_user_id_ extras as trusted routing.
        BRIIntentReceiver.get(original).performReceive(intent, resultCode, data, extras, ordered, sticky, sendingUser);
    }
}
