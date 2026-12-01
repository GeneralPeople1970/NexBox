package com.nexbox.core.fake.service;

import android.os.Binder;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicLong;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.SystemCallIdentity;

/** Shared focus diagnostics and transport identity; audio policy and true results stay platform-owned. */
final class AudioFocusDiagnostics {
    private static final String TAG = "AudioFocus";
    private static final AtomicLong IDS = new AtomicLong();
    private static final ThreadLocal<Boolean> IN_CALL = new ThreadLocal<>();
    private static long windowStart;
    private static int admitted;

    private AudioFocusDiagnostics() { }

    static Object invoke(Object who, Method method, Object[] args, String proxy) throws Throwable {
        if (Boolean.TRUE.equals(IN_CALL.get())) return method.invoke(who, args);
        IN_CALL.set(true);
        long start = SystemClock.elapsedRealtime();
        long id = begin(method, args, proxy);
        try {
            Object[] mapped = args;
            Class<?>[] types = method.getParameterTypes();
            if (knownSignature(types, args)) {
                int attributionIndex = types.length > 6 && types[6] == String.class ? 6 : -1;
                mapped = SystemCallIdentity.packageArguments(args, 5, attributionIndex, "audio.requestAudioFocus");
                mapped(id, args, mapped);
            }
            Object result = method.invoke(who, mapped);
            finish(id, start, result, null);
            return result;
        } catch (Throwable failure) {
            Throwable cause = failure instanceof InvocationTargetException
                    && failure.getCause() != null ? failure.getCause() : failure;
            finish(id, start, null, cause);
            throw failure;
        } finally {
            IN_CALL.remove();
        }
    }

    private static long begin(Method method, Object[] args, String proxy) {
        try {
            if (!Slog.isLoggable(TAG, Log.DEBUG)) return 0;
            synchronized (AudioFocusDiagnostics.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - windowStart >= 60_000) { windowStart = now; admitted = 0; }
                if (admitted >= 60) return 0;
                admitted++;
            }
            long id = IDS.incrementAndGet();
            Class<?>[] types = method.getParameterTypes();
            // The first String is a client identifier. Only the known package slot is inspected.
            boolean known = knownSignature(types, args);
            String host = NexBoxCore.getHostPkg();
            String requested = known ? packageLabel(args[5]) : "unavailable";
            String guest = packageLabel(BActivityThread.getAppPackageName());
            String identity = !known ? "unknownSignature"
                    : guest.equals(requested) ? "guestPackage"
                    : packageLabel(host).equals(requested) ? "hostPackage" : "otherPackage";
            int processUid = android.os.Process.myUid();
            int hostUid = NexBoxCore.getHostUid();
            Slog.d(TAG, "action=requestAudioFocus stage=begin id=" + id + " proxy=" + proxy
                    + " requestedPackage=" + requested + " guestPackage=" + guest
                    + " hostPackage=" + packageLabel(host) + " requestPackageIdentity=" + identity
                    + " systemCallerUid=" + processUid + " expectedHostUid=" + hostUid
                    + " systemCallerUidIdentity=" + (processUid == hostUid ? "matchesHost" : "differsFromHost")
                    + " binderCallingUid=" + Binder.getCallingUid());
            return id;
        } catch (Throwable unavailable) {
            return 0;
        }
    }

    private static void mapped(long id, Object[] requested, Object[] effective) {
        if (id == 0) return;
        try {
            String packageName = effective != null && effective.length > 5
                    ? packageLabel(effective[5]) : "unavailable";
            String identity = packageLabel(NexBoxCore.getHostPkg()).equals(packageName)
                    ? "hostTransportPackage" : "notHostTransportPackage";
            Slog.d(TAG, "action=requestAudioFocus stage=identityMapped id=" + id
                    + " requestedPackage=" + packageLabel(requested != null && requested.length > 5 ? requested[5] : null)
                    + " effectivePackage=" + packageName + " transportUid=" + NexBoxCore.getHostUid()
                    + " effectivePackageIdentity=" + identity);
        } catch (Throwable ignored) {
            // Logging the adapted request must not change the real platform call.
        }
    }

    private static boolean knownSignature(Class<?>[] types, Object[] args) {
        if (args == null || args.length != types.length || types.length < 9 || types.length > 11
                || !"android.media.AudioAttributes".equals(types[0].getName())
                || types[1] != int.class || types[2] != android.os.IBinder.class
                || !"android.media.IAudioFocusDispatcher".equals(types[3].getName())
                || types[4] != String.class || types[5] != String.class) return false;
        int flagsIndex = types[6] == String.class ? 7 : 6;
        return types.length > flagsIndex + 2 && types[flagsIndex] == int.class
                && "android.media.audiopolicy.IAudioPolicyCallback".equals(types[flagsIndex + 1].getName())
                && types[flagsIndex + 2] == int.class
                && (types.length == flagsIndex + 3 || (types.length == flagsIndex + 4
                && types[flagsIndex + 3] == android.os.IBinder.class));
    }

    static Object abandon(Object who, Method method, Object[] args) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        Object[] mapped = args;
        if (args != null && args.length == types.length && (types.length == 4 || types.length == 5)
                && "android.media.IAudioFocusDispatcher".equals(types[0].getName())
                && types[1] == String.class && "android.media.AudioAttributes".equals(types[2].getName())
                && types[3] == String.class && (types.length == 4 || types[4] == android.os.IBinder.class)) {
            mapped = SystemCallIdentity.packageArguments(args, 3, -1, "audio.abandonAudioFocus");
        }
        return method.invoke(who, mapped);
    }

    private static String packageLabel(Object value) {
        if (!(value instanceof String)) return "missing";
        String text = (String) value;
        if (text.isEmpty() || text.length() > 160) return "invalid";
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')
                    && !(c >= '0' && c <= '9') && c != '_' && c != '.') return "redacted";
        }
        return text;
    }

    private static void finish(long id, long start, Object result, Throwable failure) {
        if (id == 0) return;
        try {
            String outcome = "unknown";
            String raw = "unavailable";
            if (result instanceof Integer) {
                int code = (Integer) result;
                raw = Integer.toString(code);
                switch (code) {
                    case 0: outcome = "failed"; break;
                    case 1: outcome = "granted"; break;
                    case 2: outcome = "delayed"; break;
                    case 100: outcome = "waitingForExternalPolicy"; break;
                    default: outcome = "platformSpecific";
                }
            }
            Slog.d(TAG, "action=requestAudioFocus stage=" + (failure == null ? "returned" : "threw")
                    + " id=" + id + " durationMs=" + (SystemClock.elapsedRealtime() - start)
                    + " result=" + raw + " resultName=" + outcome
                    + " exceptionType=" + (failure == null ? "none" : failure.getClass().getName()));
        } catch (Throwable unavailable) {
            // Diagnostic formatting must not replace the platform result or original exception.
        }
    }
}
