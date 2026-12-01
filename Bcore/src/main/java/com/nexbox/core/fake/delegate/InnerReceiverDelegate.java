package com.nexbox.core.fake.delegate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.RemoteException;
import java.util.HashMap;
import java.util.Map;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.app.GuestBroadcastCompletion;
import com.nexbox.core.app.GuestBroadcastDispatcher;
import com.nexbox.core.core.system.am.IBroadcastDelivery;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.utils.Slog;

/** OS callbacks remain OS callbacks; virtual callbacks carry server-issued completion tokens. */
public final class InnerReceiverDelegate {
    private static final Map<IBinder, InnerReceiverDelegate> RECEIVERS = new HashMap<>();
    private static final Map<IBinder, ResultEntry> RESULTS = new HashMap<>();
    private static final Handler RESULT_RETENTION = new Handler(Looper.getMainLooper());
    private static final ThreadLocal<IBinder> LOCAL_DELIVERY = new ThreadLocal<>();
    private final IIntentReceiver original;
    private final ReceiverDispatcherCompat dispatcher;
    private final BroadcastReceiver receiver;
    private final Context context;
    private final Handler handler;
    private volatile boolean registered;
    private final IBroadcastDelivery delivery = new IBroadcastDelivery.Stub() {
        @Override public void receive(ReceiverData data) {
            requireLocalDelivery(asBinder());
            if (data == null || data.data == null || data.data.mToken == null || data.intent == null) {
                throw new IllegalArgumentException("Incomplete virtual broadcast delivery");
            }
            if (!GuestBroadcastCompletion.register(data.data)) return;
            if (!handler.post(() -> receiveVirtual(data))) {
                GuestBroadcastCompletion.fail(data.data, null);
                Slog.e("InnerReceiverDelegate", "action=deliverBroadcast stage=handlerPost result=failed");
            }
        }
    };

    private static void requireCoreCaller() {
        if (!BActivityThread.currentActivityThread().isCoreCallbackCaller()) {
            throw new SecurityException("Virtual broadcast delivery is core-owned");
        }
    }

    private static void requireLocalDelivery(IBinder key) {
        // receive is declared oneway. Its remote Binder identity is never authorization;
        // only the authenticated synchronous process entry may call this local object.
        if (!key.equals(LOCAL_DELIVERY.get())) {
            throw new SecurityException("Broadcast callback requires local process delivery");
        }
    }

    /** A final receiver is not a registration and must not share its application-thread token. */
    public static IBinder resultReceiver(IIntentReceiver original) {
        if (original == null) return null;
        IBinder binder = original.asBinder();
        if (binder == null || binder.queryLocalInterface("android.content.IIntentReceiver") != original) {
            throw new SecurityException("Broadcast result receiver must be local");
        }
        ReceiverDispatcherCompat result = ReceiverDispatcherCompat.resolve(original);
        IBroadcastDelivery resultDelivery = new IBroadcastDelivery.Stub() {
            @Override public void receive(ReceiverData data) {
                requireLocalDelivery(asBinder());
                if (data == null || data.data == null || data.intent == null) {
                    throw new IllegalArgumentException("Incomplete broadcast result");
                }
                if (!GuestBroadcastCompletion.register(data.data)) return;
                if (!result.handler.post(() -> {
                    // Keep the framework callback alive until its original scheduler consumes it.
                    if (!original.asBinder().isBinderAlive()) {
                        GuestBroadcastCompletion.fail(data.data, null);
                        return;
                    }
                    GuestBroadcastDispatcher.dispatch(result.receiver, result.context, data, "final");
                })) {
                    GuestBroadcastCompletion.fail(data.data, null);
                }
            }
        };
        IBinder key = resultDelivery.asBinder();
        ResultEntry entry = new ResultEntry(resultDelivery);
        synchronized (InnerReceiverDelegate.class) {
            if (RESULTS.size() >= 256) throw new IllegalStateException("Too many broadcast result receivers");
            RESULTS.put(key, entry);
            if (!RESULT_RETENTION.postDelayed(entry.expire, 60_000)) {
                RESULTS.remove(key);
                throw new IllegalStateException("Broadcast result retention unavailable");
            }
        }
        return key;
    }

    public static synchronized void discardResultReceiver(IBinder key) {
        ResultEntry entry = RESULTS.remove(key);
        if (entry != null) RESULT_RETENTION.removeCallbacks(entry.expire);
    }

    private static final class ResultEntry {
        final IBroadcastDelivery callback;
        final Runnable expire;
        ResultEntry(IBroadcastDelivery callback) {
            this.callback = callback;
            expire = () -> discardResultReceiver(callback.asBinder());
        }
    }

    /** Core addresses the captured process, which resolves only its own callbacks. Possession
     * of another guest's callback Binder cannot register or invoke it on behalf of this process. */
    public static void deliver(IBinder key, ReceiverData data) throws RemoteException {
        requireCoreCaller();
        IBroadcastDelivery callback;
        synchronized (InnerReceiverDelegate.class) {
            ResultEntry result = RESULTS.remove(key);
            callback = result == null ? null : result.callback;
            if (result != null) RESULT_RETENTION.removeCallbacks(result.expire);
            if (callback == null) for (InnerReceiverDelegate delegate : RECEIVERS.values()) {
                if (delegate.registered && delegate.delivery.asBinder().equals(key)) {
                    callback = delegate.delivery;
                    break;
                }
            }
        }
        if (callback == null) throw new SecurityException("Broadcast callback is not owned by this process");
        IBinder previous = LOCAL_DELIVERY.get();
        LOCAL_DELIVERY.set(key);
        try { callback.receive(data); }
        finally {
            if (previous == null) LOCAL_DELIVERY.remove();
            else LOCAL_DELIVERY.set(previous);
        }
    }

    private InnerReceiverDelegate(IIntentReceiver original) {
        this.original = original;
        dispatcher = ReceiverDispatcherCompat.resolve(original);
        receiver = dispatcher.receiver;
        context = dispatcher.context;
        handler = dispatcher.handler;
    }

    public static synchronized InnerReceiverDelegate getDelegate(IBinder binder) { return RECEIVERS.get(binder); }

    public boolean isRegistered() {
        return registered;
    }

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
        try {
            if (!registered || dispatcher.isForgotten()) {
                GuestBroadcastCompletion.skip(data.data);
                Slog.dLazy("InnerReceiverDelegate", () -> "action=deliverBroadcast stage=registrationCheck"
                        + " result=cancelled reason=unregistered");
                return;
            }
            GuestBroadcastDispatcher.dispatch(receiver, context, data, "dynamic");
        } catch (Throwable failure) {
            GuestBroadcastCompletion.fail(data.data, null);
            Slog.e("InnerReceiverDelegate", "action=deliverBroadcast stage=registrationCheck result=failed", failure);
        }
    }

}
