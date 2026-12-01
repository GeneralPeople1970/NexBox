package com.nexbox.core.utils;

import android.content.AttributionSource;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.os.Parcel;
import android.os.Process;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.xposed.NativeAttributionHook;
import com.nexbox.core.fake.service.GuestPermissionAccess;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Bound guest identity is virtual; outgoing system-service identity belongs to the host UID. */
public final class SystemCallIdentity {
    private static final AtomicLong NEXT_FAILURE_LOG = new AtomicLong();
    private static boolean nativeHookAttempted;
    private static boolean audioCaptureHookAttempted;
    private static final ThreadLocal<Boolean> AUDIO_CAPTURE_ATTRIBUTION_VALIDATED =
            ThreadLocal.withInitial(() -> false);
    private static final Map<String, long[]> LOG_WINDOWS = new HashMap<>();

    private SystemCallIdentity() { }

    private static boolean hasGuestOwner() {
        return NexBoxCore.get().isGuestProcess() && BActivityThread.getAppConfig() != null;
    }

    private static boolean ownsPackage(Object packageName) {
        String guest = BActivityThread.getAppPackageName();
        return hasGuestOwner() && guest != null && !guest.isEmpty()
                && (guest.equals(packageName) || NexBoxCore.getHostPkg().equals(packageName));
    }

    /** Callers must first validate the actual platform signature and its caller identity slots. */
    public static Object[] packageArguments(Object[] args, int packageIndex, int attributionIndex,
            String operation) {
        if (args == null || packageIndex < 0 || packageIndex >= args.length
                || !ownsPackage(args[packageIndex])) return args;
        Object[] mapped = args.clone();
        mapped[packageIndex] = NexBoxCore.getHostPkg();
        if (attributionIndex >= 0 && attributionIndex < mapped.length) mapped[attributionIndex] = null;
        mapped(operation, "package");
        return mapped;
    }

    public static synchronized void installNativeTransportHook() {
        if (!hasGuestOwner() || nativeHookAttempted) return;
        nativeHookAttempted = true;
        try {
            Method setup = audioTrackSetup();
            NativeAttributionHook.install(setup, SystemCallIdentity::audioTrackParcel,
                    SystemCallIdentity::nativePlaybackPackage, SystemCallIdentity::audioTrackResult);
            Slog.i("SystemIdentity", "action=installNativeTransport stage=installed"
                    + " boundary=AudioTrack.native_setup parameters=" + setup.getParameterTypes().length);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            // Retain real platform denial if a ROM cannot support this boundary; never fake setup.
            failed("installNativeTransport", failure);
        }
        installAudioCaptureTransport();
    }

    private static synchronized void installAudioCaptureTransport() {
        if (!hasGuestOwner() || audioCaptureHookAttempted) return;
        audioCaptureHookAttempted = true;
        try {
            Method audioRecord = audioRecordSetup();
            NativeAttributionHook.installAudioRecord(audioRecord, SystemCallIdentity::audioCaptureParcel,
                    SystemCallIdentity::audioRecordResult);
            Slog.i("SystemIdentity", "action=installNativeTransport stage=installed"
                    + " boundary=AudioRecord.native_setup parameters=" + audioRecord.getParameterTypes().length);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            failed("audioRecord.install", failure);
        }
        try {
            Method mediaRecorder = declaredMethod(MediaRecorder.class, "native_setup",
                    new Class<?>[]{Object.class, String.class, Parcel.class});
            NativeAttributionHook.installMediaRecorder(mediaRecorder, SystemCallIdentity::audioCaptureParcel,
                    SystemCallIdentity::audioCapturePackage);
            Slog.i("SystemIdentity", "action=installNativeTransport stage=installed"
                    + " boundary=MediaRecorder.native_setup parameters=" + mediaRecorder.getParameterTypes().length);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            failed("mediaRecorder.install", failure);
        }
    }

    private static Method audioRecordSetup() throws ReflectiveOperationException {
        Class<?>[][] signatures = {
                {Object.class, Object.class, int[].class, int.class, int.class, int.class, int.class,
                        int[].class, Parcel.class, long.class, int.class},
                {Object.class, Object.class, int[].class, Object.class, int.class, int.class,
                        int[].class, Parcel.class, long.class, int.class, int.class}
        };
        ReflectiveOperationException unavailable = new NoSuchMethodException("AudioRecord.native_setup");
        for (Class<?>[] signature : signatures) {
            try { return declaredMethod(AudioRecord.class, "native_setup", signature); }
            catch (NoSuchMethodException failure) { unavailable.addSuppressed(failure); }
        }
        throw unavailable;
    }

    private static Parcel audioCaptureParcel(Parcel original) {
        AUDIO_CAPTURE_ATTRIBUTION_VALIDATED.set(false);
        return AttributionSourceUtils.copyNativeTransportParcel(original, SystemCallIdentity::audioCaptureSource);
    }

    private static AttributionSource audioCaptureSource(AttributionSource source) {
        if (!hasGuestOwner()) return source;
        com.nexbox.core.entity.AppConfig config = BActivityThread.getAppConfig();
        String guestPackage = BActivityThread.getAppPackageName();
        String hostPackage = NexBoxCore.getHostPkg();
        String attributedPackage = source.getPackageName();
        if (guestPackage == null || guestPackage.isEmpty() || !guestPackage.equals(config.packageName)) return source;
        int guestUid = BUserHandle.getUid(config.userId, BUserHandle.getAppId(config.buid));
        int sourceUid = source.getUid();
        boolean ownedUid = sourceUid == config.buid || sourceUid == config.uid || sourceUid == guestUid
                || sourceUid == NexBoxCore.getHostUid();
        boolean guestHead = guestPackage.equals(attributedPackage);
        boolean hostHead = hostPackage != null && hostPackage.equals(attributedPackage)
                && sourceUid == NexBoxCore.getHostUid();
        boolean unlabelledOwnHead = attributedPackage == null;
        boolean mismatchedOwnIdentity = ownedUid && !guestHead && !hostHead && !unlabelledOwnHead
                || (guestHead || hostPackage != null && hostPackage.equals(attributedPackage)) && !ownedUid;
        if (mismatchedOwnIdentity) {
            throw new SecurityException("Audio capture attribution does not belong to the current guest");
        }
        if (!ownedUid) return source;
        GuestPermissionAccess.enforceCurrent("android.permission.RECORD_AUDIO", Process.myPid());
        AUDIO_CAPTURE_ATTRIBUTION_VALIDATED.set(true);
        if (hostHead) return source;
        AttributionSource mapped = AttributionSourceUtils.copyForNativeTransport(source,
                hostPackage, NexBoxCore.getHostUid());
        mapped("audioCapture.setup", "attributionSource");
        return mapped;
    }

    private static String audioCapturePackage(String packageName) {
        if (!hasGuestOwner()) return packageName;
        String guestPackage = BActivityThread.getAppPackageName();
        String hostPackage = NexBoxCore.getHostPkg();
        boolean guestPackageRequest = guestPackage != null && guestPackage.equals(packageName);
        boolean hostPackageRequest = hostPackage != null && hostPackage.equals(packageName);
        boolean attributionValidated = AUDIO_CAPTURE_ATTRIBUTION_VALIDATED.get();
        AUDIO_CAPTURE_ATTRIBUTION_VALIDATED.remove();
        if ((guestPackageRequest || hostPackageRequest) && !attributionValidated) {
            throw new SecurityException("MediaRecorder attribution was not validated");
        }
        return guestPackageRequest ? hostPackage : packageName;
    }

    private static void audioRecordResult(int status) {
        AUDIO_CAPTURE_ATTRIBUTION_VALIDATED.remove();
        try {
            if (Slog.isLoggable("SystemIdentity", android.util.Log.DEBUG) && allowLog("audioRecord.result")) {
                Slog.d("SystemIdentity", "action=audioCapture.record stage=returned status=" + status);
            }
        } catch (Throwable ignored) { /* Diagnostics cannot replace the platform status. */ }
    }

    /*
     * The legacy AudioRecord channel-mask form is the AOSP Android 12/13 contract. The
     * AudioFormat.ChannelMasks object form is the AOSP Android 14-16 contract.
     */
    private static Method declaredMethod(Class<?> owner, String name, Class<?>[] parameters)
            throws NoSuchMethodException {
        try {
            Method method = owner.getDeclaredMethod(name, parameters);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            Method method = HiddenApiBypass.getDeclaredMethod(owner, name, parameters);
            method.setAccessible(true);
            return method;
        }
    }

    private static Method audioTrackSetup() throws ReflectiveOperationException {
        Class<?>[][] signatures = {
                {Object.class, Object.class, int[].class, Object.class, int.class, int.class,
                        int.class, int[].class, Parcel.class, long.class, boolean.class, int.class,
                        Object.class, String.class, String.class},
                {Object.class, Object.class, int[].class, int.class, int.class, int.class,
                        int.class, int.class, int[].class, Parcel.class, long.class, boolean.class,
                        int.class, Object.class, String.class},
                {Object.class, Object.class, int[].class, int.class, int.class, int.class,
                        int.class, int.class, int[].class, long.class, boolean.class, int.class,
                        Object.class, String.class}
        };
        ReflectiveOperationException unavailable = new NoSuchMethodException("AudioTrack.native_setup");
        for (Class<?>[] signature : signatures) {
            try {
                Method setup;
                try {
                    setup = android.media.AudioTrack.class.getDeclaredMethod("native_setup", signature);
                } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                    setup = HiddenApiBypass.getDeclaredMethod(android.media.AudioTrack.class,
                            "native_setup", signature);
                }
                setup.setAccessible(true);
                return setup;
            } catch (NoSuchMethodException failure) {
                unavailable.addSuppressed(failure);
            }
        }
        throw unavailable;
    }

    private static Parcel audioTrackParcel(Parcel original) {
        try {
            return AttributionSourceUtils.copyNativeTransportParcel(original, SystemCallIdentity::nativeSource);
        } catch (RuntimeException | LinkageError failure) {
            failed("audioTrack.setup", failure);
            throw failure;
        }
    }

    private static void audioTrackResult(int status) {
        try {
            if (Slog.isLoggable("SystemIdentity", android.util.Log.DEBUG) && allowLog("audioTrack.result")) {
                Slog.d("SystemIdentity", "action=audioTrack.setup stage=returned status=" + status
                        + " success=" + (status == 0));
            }
        } catch (Throwable ignored) { /* Keep the platform's real status. */ }
    }

    private static String nativePlaybackPackage(String packageName) {
        return ownsPackage(packageName) ? NexBoxCore.getHostPkg() : packageName;
    }

    private static AttributionSource nativeSource(AttributionSource source) {
        try {
            if (Slog.isLoggable("SystemIdentity", android.util.Log.DEBUG) && allowLog("audioTrack.observed")) {
                String packageKind = BActivityThread.getAppPackageName().equals(source.getPackageName()) ? "guest"
                        : NexBoxCore.getHostPkg().equals(source.getPackageName()) ? "host" : "foreign";
                Slog.d("SystemIdentity", "action=audioTrack.setup stage=identityObserved inputUid="
                        + source.getUid() + " packageIdentity=" + packageKind);
            }
        } catch (Throwable ignored) { /* Observation cannot change transport behavior. */ }
        if (!ownsPackage(source.getPackageName())) return source;
        int uid = source.getUid();
        if (uid != NexBoxCore.getHostUid() && uid != BActivityThread.getBUid()
                && uid != BActivityThread.getUid()
                && uid != BUserHandle.getUid(BActivityThread.getUserId(), BActivityThread.getBUid())) return source;
        if (uid == NexBoxCore.getHostUid() && NexBoxCore.getHostPkg().equals(source.getPackageName())) {
            return source;
        }
        try {
            AttributionSource mapped = AttributionSourceUtils.copyForNativeTransport(source,
                    NexBoxCore.getHostPkg(), NexBoxCore.getHostUid());
            mapped("audioTrack.setup", "attributionSource");
            return mapped;
        } catch (RuntimeException | LinkageError failure) {
            failed("nativeTransport", failure);
            throw failure;
        }
    }

    private static void mapped(String operation, String form) {
        try {
            if (!Slog.isLoggable("SystemIdentity", android.util.Log.DEBUG)) return;
            if (!allowLog(operation)) return;
            Slog.d("SystemIdentity", "action=" + operation + " stage=identityMapped form=" + form
                    + " transportUid=" + NexBoxCore.getHostUid() + " transportPackage=" + NexBoxCore.getHostPkg());
        } catch (Throwable ignored) { /* Diagnostics must not replace a real transport result. */ }
    }

    private static synchronized boolean allowLog(String operation) {
        long now = SystemClock.elapsedRealtime();
        long[] window = LOG_WINDOWS.get(operation);
        if (window == null) {
            window = new long[]{now, 0};
            LOG_WINDOWS.put(operation, window);
        }
        if (now - window[0] >= 60_000) { window[0] = now; window[1] = 0; }
        return window[1]++ < 60;
    }

    private static void failed(String operation, Throwable failure) {
        try {
            long now = SystemClock.elapsedRealtime();
            long next = NEXT_FAILURE_LOG.get();
            if (now < next || !NEXT_FAILURE_LOG.compareAndSet(next, now + 5000)) return;
            Slog.w("SystemIdentity", "action=" + operation + " stage=failed reason="
                    + failure.getClass().getSimpleName());
        } catch (Throwable ignored) { /* Preserve the original adaptation failure. */ }
    }
}
