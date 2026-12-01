package com.nexbox.core.core;


import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Keep;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import dalvik.system.DexFile;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.utils.LocalProviderIdentity;
import com.nexbox.core.utils.GuestProviderIdentity;
import com.nexbox.core.utils.compat.DexFileCompat;

import com.nexbox.core.core.system.JarManager;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.xposed.RuntimeLog;
import com.nexbox.core.xposed.BinderIdentityHook;
import org.lsposed.hiddenapibypass.HiddenApiBypass;
import java.nio.charset.StandardCharsets;


public class NativeCore {
    public static final String TAG = "NativeCore";
    private static final ThreadLocal<Boolean> RESOLVING_CALLER = new ThreadLocal<>();
    private static final AtomicLong LAST_CALLER_LOOKUP_WARNING = new AtomicLong(-10000L);
    private static volatile boolean binderIdentityReady;
    private static final AutoCloseable NO_BINDER_IDENTITY = () -> { };

    static {

        System.loadLibrary("nexbox");
        RuntimeLog.addConfigurationListener(enabled -> setLoggingEnabled(enabled,
                enabled && RuntimeLog.isEnabled(android.util.Log.DEBUG)));
    }

    private static native void setLoggingEnabled(boolean enabled, boolean detailed);

    /** Read-only diagnostic self-test, invoked only by the debug instrumentation service. */
    @Keep
    private static native void diagnosticLogProbe(String marker);

    @Keep
    public static void emitNativeLog(int priority, String tag, byte[] message) {
        RuntimeLog.write(priority, tag, new String(message, StandardCharsets.UTF_8), null);
    }

    public static native void init(int apiLevel);

    public static native void enableIO();

    public static native void addIORule(String targetPath, String relocatePath);

    /** Atomically publish a synced same-directory copy, without replacing an existing file. */
    public static native void publishMediaFile(String temporaryPath, String targetPath) throws IOException;
    /** Returns a private leased descriptor, or negative errno. Closing it releases the lease. */
    public static native int acquireMediaFileLease(String path);
    public static native boolean isMediaFileLeaseHeld(int fd);

    public static native void hideXposed();

    public static native boolean disableHiddenApi();
    
    public static native boolean disableResourceLoading();

    public static native void setSimSpoof(String[] names, String[] values);

    public static native void setDeviceSpoof(
            String manufacturer,
            String brand,
            String model,
            String device,
            String product,
            String fingerprint,
            String serial
    );


    public static synchronized void initializeBinderIdentity() {
        if (binderIdentityReady) return;
        AppConfig config = BActivityThread.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || config == null
                || config.buid < Process.FIRST_APPLICATION_UID) {
            throw new IllegalStateException("A bound guest is required for Binder identity");
        }
        try {
            Method dispatch;
            Class<?>[] parameters = {int.class, long.class, long.class, int.class};
            try {
                dispatch = Binder.class.getDeclaredMethod("execTransact", parameters);
                dispatch.setAccessible(true);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                dispatch = HiddenApiBypass.getDeclaredMethod(Binder.class, "execTransact", parameters);
                dispatch.setAccessible(true);
            }
            BinderIdentityHook.install(dispatch, NativeCore::enterIncomingBinderIdentity);
            configureBinderIdentity(NexBoxCore.getHostUid(), config.buid);
            setBinderSystemProvider(LocalProviderIdentity.isSystemProvider());
            setBinderAsyncUid(GuestProviderIdentity.getUid());
            binderIdentityReady = true;
            Slog.i(TAG, "action=installCallingIdentity stage=installed boundary=Binder.execTransact"
                    + " criticalPath=native_only");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Slog.e(TAG, "action=installCallingIdentity stage=failed reason="
                    + failure.getClass().getSimpleName());
            throw new IllegalStateException("Safe Binder identity dispatch is unavailable", failure);
        }
    }

    // All registry IPC runs with a managed transition frame, before entering onTransact.
    private static AutoCloseable enterIncomingBinderIdentity() {
        if (!binderIdentityReady) return NO_BINDER_IDENTITY;
        long caller = realBinderCallingIdentity();
        int realUid = (int) (caller >>> 32);
        int callerPid = (int) caller;
        if (realUid != NexBoxCore.getHostUid() || callerPid <= 0) return NO_BINDER_IDENTITY;
        AppConfig config = BActivityThread.getAppConfig();
        int mapped = config == null ? realUid : CallingUidPolicy.resolve(realUid, realUid,
                callerPid, Process.myPid(), config.buid, LocalProviderIdentity.isSystemProvider(),
                NativeCore::resolveGuestCallerUid);
        long identity = ((long) callerPid << 32) | (mapped & 0xffffffffL);
        long previous = replaceBinderIncomingIdentity(identity);
        return () -> replaceBinderIncomingIdentity(previous);
    }

    public static void updateBinderAsyncUid(int uid) {
        if (binderIdentityReady) setBinderAsyncUid(uid);
    }

    public static void updateBinderSystemProvider(boolean system) {
        if (binderIdentityReady) setBinderSystemProvider(system);
    }

    private static native void configureBinderIdentity(int hostUid, int guestUid);
    private static native long realBinderCallingIdentity();
    private static native long replaceBinderIncomingIdentity(long identity);
    private static native void setBinderAsyncUid(int uid);
    private static native void setBinderSystemProvider(boolean system);

    private static int resolveGuestCallerUid(int callerPid) {
        if (Boolean.TRUE.equals(RESOLVING_CALLER.get())) return -1;
        RESOLVING_CALLER.set(true);
        try {
            IBActivityManagerService service = BActivityManager.get().getService();
            if (service == null) {
                logCallerLookupFailure(callerPid, "service_unavailable");
                return -1;
            }
            // Read the live registry for each call: caching a PID after process death can map a
            // new caller to the old guest. The server never takes a process-start lock here.
            return service.resolveCallingUid(callerPid);
        } catch (android.os.RemoteException | RuntimeException failure) {
            logCallerLookupFailure(callerPid, failure.getClass().getSimpleName());
            return -1;
        } finally {
            RESOLVING_CALLER.remove();
        }
    }

    private static void logCallerLookupFailure(int callerPid, String error) {
        try {
            long now = SystemClock.uptimeMillis();
            long previous = LAST_CALLER_LOOKUP_WARNING.get();
            if (now - previous < 10000L || !LAST_CALLER_LOOKUP_WARNING.compareAndSet(previous, now)) return;
            Slog.w(TAG, "stage=resolveCallingUid callerPid=" + callerPid + " fallback=realBinderUid error=" + error);
        } catch (RuntimeException ignored) { }
    }

    @Keep
    public static String redirectPath(String path) {
        return IOCore.get().redirectPath(path);
    }

    @Keep
    public static File redirectPath(File path) {
        return IOCore.get().redirectPath(path);
    }

    @Keep
    public static long[] loadEmptyDex() {
        try {
            File emptyJar = JarManager.getInstance().getEmptyJar();
            // Native cookie probing needs this isolated DexFile, not a guest class-loading path.
            // Standard ClassLoader APIs do not expose that handle.
            @SuppressWarnings("deprecation")
            DexFile dexFile = new DexFile(emptyJar);
            List<Long> cookies = DexFileCompat.getCookies(dexFile);
            long[] longs = new long[cookies.size()];
            for (int i = 0; i < cookies.size(); i++) {
                longs[i] = cookies.get(i);
            }
            Slog.d(TAG, "Successfully loaded empty DEX with " + cookies.size() + " cookies");
            return longs;
        } catch (Exception e) {
            Slog.e(TAG, "Failed to load empty DEX", e);
        }
        return new long[]{};
    }
}
