package com.nexbox.core.fake.delegate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IIntentReceiver;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.Slog;

import java.lang.ref.Reference;
import java.util.Map;

/** Resolves a registered receiver by Binder identity, never by guest-supplied intent data. */
final class ReceiverDispatcherCompat {
    final Object dispatcher;
    final BroadcastReceiver receiver;
    final Context context;
    final Handler handler;

    private ReceiverDispatcherCompat(Object dispatcher) throws Exception {
        this.dispatcher = dispatcher;
        receiver = Reflector.with(dispatcher).field("mReceiver").get();
        context = Reflector.with(dispatcher).field("mContext").get();
        handler = Reflector.with(dispatcher).field("mActivityThread").get();
        Object forgotten = Reflector.with(dispatcher).field("mForgotten").get();
        if (receiver == null || context == null || handler == null || !(forgotten instanceof Boolean)) {
            throw new IllegalStateException("Incomplete receiver dispatcher");
        }
    }

    static ReceiverDispatcherCompat resolve(IIntentReceiver original) {
        IBinder binder = original.asBinder();
        if (binder == null) throw new IllegalArgumentException("Receiver Binder is missing");
        Exception firstFailure;
        try {
            return fromReceiver(original, binder);
        } catch (Exception failure) {
            firstFailure = failure;
        }
        // Wrappers can expose the framework Binder without themselves being its InnerReceiver.
        try {
            IInterface local = binder.queryLocalInterface("android.content.IIntentReceiver");
            Object source = local != null ? local : binder;
            if (source != original) {
                ReceiverDispatcherCompat resolved = fromReceiver(source, binder);
                Slog.dLazy("InnerReceiverDelegate", () -> "action=resolveReceiverDispatcher source=local_binder");
                return resolved;
            }
        } catch (Exception failure) {
            firstFailure.addSuppressed(failure);
        }
        try {
            BActivityThread thread = BActivityThread.currentActivityThread();
            Object loadedApk = thread.isInit() ? thread.getPackageInfo() : null;
            if (loadedApk != null) {
                Object receivers = Reflector.with(loadedApk).field("mReceivers").get();
                if (receivers instanceof Map<?, ?>) {
                    // LoadedApk serializes registration/removal on this exact map.
                    synchronized (receivers) {
                        for (Object registrations : ((Map<?, ?>) receivers).values()) {
                            if (!(registrations instanceof Map<?, ?>)) continue;
                            for (Object dispatcher : ((Map<?, ?>) registrations).values()) {
                                if (matches(dispatcher, binder)) {
                                    ReceiverDispatcherCompat resolved = new ReceiverDispatcherCompat(dispatcher);
                                    Slog.dLazy("InnerReceiverDelegate", () -> "action=resolveReceiverDispatcher source=framework_registry");
                                    return resolved;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception failure) {
            firstFailure.addSuppressed(failure);
        }
        IllegalStateException failure = new IllegalStateException(
                "Receiver dispatcher unavailable for " + original.getClass().getName(), firstFailure);
        Slog.e("InnerReceiverDelegate", "action=registerReceiver stage=resolveDispatcher result=failed"
                + " receiverType=" + original.getClass().getName()
                + " binderType=" + binder.getClass().getName(), failure);
        throw failure;
    }

    private static ReceiverDispatcherCompat fromReceiver(Object source, IBinder binder) throws Exception {
        Object reference = Reflector.with(source).field("mDispatcher").get();
        Object dispatcher = reference instanceof Reference<?> ? ((Reference<?>) reference).get() : reference;
        if (!matches(dispatcher, binder)) {
            throw new IllegalStateException("Receiver dispatcher does not match its Binder");
        }
        return new ReceiverDispatcherCompat(dispatcher);
    }

    private static boolean matches(Object dispatcher, IBinder binder) throws Exception {
        if (dispatcher == null) return false;
        Object registered = Reflector.with(dispatcher).field("mIIntentReceiver").get();
        return registered instanceof IIntentReceiver
                && binder.equals(((IIntentReceiver) registered).asBinder());
    }
}
