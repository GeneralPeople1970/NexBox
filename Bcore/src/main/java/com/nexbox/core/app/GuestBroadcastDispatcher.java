package com.nexbox.core.app;

import android.content.BroadcastReceiver;
import android.content.Context;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.BroadcastReceiverCompat;

/** Called on the receiver's original Handler, for both registered and manifest receivers. */
public final class GuestBroadcastDispatcher {
    private GuestBroadcastDispatcher() {}

    public static void dispatch(BroadcastReceiver receiver, Context context, ReceiverData data, String kind) {
        dispatch(receiver, context, data, kind, BroadcastReceiver.PendingResult::finish);
    }

    static void dispatch(BroadcastReceiver receiver, Context context, ReceiverData data, String kind,
            java.util.function.Consumer<BroadcastReceiver.PendingResult> finisher) {
        BroadcastReceiver.PendingResult result = null;
        String stage = "validateLifetime";
        try {
            if (NexBoxCore.get().isGuestProcess()) {
                AppConfig config = BActivityThread.getAppConfig();
                if (config == null || config.token == null || config.userGeneration <= 0
                        || data.data.mSendingUser != config.userId
                        || data.data.mUserGeneration != config.userGeneration) {
                    throw new SecurityException("Broadcast belongs to another guest lifetime");
                }
                com.nexbox.core.core.system.am.IBActivityManagerService service =
                        NexBoxCore.getBActivityManager().getService();
                AppConfig live = service == null ? null
                        : service.resolveProviderCaller(android.os.Process.myPid(), config.token);
                if (!matchesLifetime(data.data, config, live)) {
                    throw new SecurityException("Broadcast process lifetime expired before callback");
                }
                if (!service.isBroadcastDeliveryCurrent(data.data.mToken, data.data.mBToken,
                        data.data.mUserGeneration)) {
                    throw new SecurityException("Broadcast delivery expired before callback");
                }
            }
            stage = "createResult";
            ClassLoader loader = receiver.getClass().getClassLoader();
            data.intent.setExtrasClassLoader(loader);
            if (data.data.mResultExtras != null) data.data.mResultExtras.setClassLoader(loader);
            result = data.data.build();
            stage = "attachResult";
            BroadcastReceiverCompat.attach(receiver, result);
            stage = "callback";
            receiver.onReceive(context, data.intent);
            stage = "finishResult";
            if (BroadcastReceiverCompat.detach(receiver, result)) {
                finisher.accept(result);
            } else {
                Slog.dLazy("GuestBroadcast", () -> "action=deliverBroadcast stage=asyncOwnership"
                        + " kind=" + kind + " result=pending");
            }
        } catch (Throwable failure) {
            if (result != null) {
                try {
                    BroadcastReceiverCompat.detach(receiver, result);
                } catch (ReflectiveOperationException | RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            GuestBroadcastCompletion.fail(data.data, result);
            Slog.e("GuestBroadcast", "action=deliverBroadcast stage=" + stage + " kind=" + kind
                    + " result=failed queueReleaseRequested=true", failure);
        }
    }

    static boolean matchesLifetime(com.nexbox.core.entity.am.PendingResultData delivery,
            AppConfig captured, AppConfig live) {
        return delivery != null && captured != null && live != null && captured.token != null
                && captured.userGeneration > 0 && captured.token.equals(live.token)
                && captured.userId == delivery.mSendingUser && captured.userId == live.userId
                && captured.userGeneration == delivery.mUserGeneration
                && captured.userGeneration == live.userGeneration
                && java.util.Objects.equals(captured.packageName, live.packageName);
    }
}
