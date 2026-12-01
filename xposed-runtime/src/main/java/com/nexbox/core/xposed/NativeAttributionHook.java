package com.nexbox.core.xposed;

import android.media.AudioTrack;
import android.os.Parcel;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;

import de.robv.android.xposed.XposedBridge;

/** Map AudioTrack JNI arguments; Java wrappers may already be inlined in boot OAT. */
public final class NativeAttributionHook {
    private static boolean installed;
    private static boolean audioRecordInstalled;
    private static boolean mediaRecorderInstalled;

    private NativeAttributionHook() { }

    public static synchronized void install(Method setup, UnaryOperator<Parcel> parcelMapper,
            UnaryOperator<String> packageMapper, IntConsumer result) {
        if (installed) return;
        Class<?>[] types = setup.getParameterTypes();
        boolean legacy = Arrays.equals(types, new Class<?>[]{Object.class, Object.class,
                int[].class, int.class, int.class, int.class, int.class, int.class, int[].class,
                long.class, boolean.class, int.class, Object.class, String.class});
        boolean attributed = Arrays.equals(types, new Class<?>[]{Object.class, Object.class,
                int[].class, int.class, int.class, int.class, int.class, int.class, int[].class,
                Parcel.class, long.class, boolean.class, int.class, Object.class, String.class});
        boolean channelMasks = Arrays.equals(types, new Class<?>[]{Object.class, Object.class,
                int[].class, Object.class, int.class, int.class, int.class, int[].class, Parcel.class,
                long.class, boolean.class, int.class, Object.class, String.class, String.class});
        if (setup.getDeclaringClass() != AudioTrack.class || !"native_setup".equals(setup.getName())
                || setup.getReturnType() != int.class || !Modifier.isNative(setup.getModifiers())
                || Modifier.isStatic(setup.getModifiers()) || (!legacy && !attributed && !channelMasks)
                || parcelMapper == null || packageMapper == null || result == null) {
            throw new IllegalArgumentException("Unexpected AudioTrack native setup signature");
        }
        int parcelIndex = legacy ? -1 : channelMasks ? 8 : 9;
        int packageIndex = channelMasks ? 13 : types.length - 1;
        if (!NativeBridge.initializeGuest()) throw new IllegalStateException(NativeBridge.getError());
        XposedBridge.hookMethod(setup, new XposedBridge.Interceptor(Integer.MAX_VALUE) {
            @Override public Object intercept(Member target, Object receiver, Object[] args,
                    XposedBridge.OriginalCall next) throws Throwable {
                if (args == null || args.length != types.length) return next.invoke(receiver, args);
                Object[] copied = args.clone();
                Parcel original = parcelIndex < 0 ? null : (Parcel) args[parcelIndex];
                Parcel mapped = null;
                try {
                    if (original != null) {
                        mapped = parcelMapper.apply(original);
                        copied[parcelIndex] = mapped;
                    }
                    if (args[packageIndex] instanceof String) {
                        copied[packageIndex] = packageMapper.apply((String) args[packageIndex]);
                    }
                    Object status = next.invoke(receiver, copied);
                    result.accept((Integer) status);
                    return status;
                } finally {
                    if (mapped != null && mapped != original) mapped.recycle();
                }
            }
        });
        installed = true;
    }

    /** Exact AOSP Android 12-16 capture setup contracts, gated by the parcel mapper. */
    public static synchronized void installAudioRecord(Method setup, UnaryOperator<Parcel> parcelMapper,
            IntConsumer result) {
        Class<?>[] current = {Object.class, Object.class, int[].class, Object.class, int.class,
                int.class, int[].class, Parcel.class, long.class, int.class, int.class};
        Class<?>[] legacy = {Object.class, Object.class, int[].class, int.class, int.class,
                int.class, int.class, int[].class, Parcel.class, long.class, int.class};
        if (audioRecordInstalled) return;
        boolean legacyContract = setup != null && Arrays.equals(setup.getParameterTypes(), legacy);
        boolean currentContract = setup != null && Arrays.equals(setup.getParameterTypes(), current);
        if (!legacyContract && !currentContract) {
            throw new IllegalArgumentException("Unexpected AudioRecord native setup signature");
        }
        Class<?>[] expected = legacyContract ? legacy : current;
        validateCaptureSetup(setup, android.media.AudioRecord.class, expected, int.class);
        hookParcelSetup(setup, expected, legacyContract ? 8 : 7, -1, parcelMapper, null, result);
        audioRecordInstalled = true;
    }

    /** Exact Android 37 recorder setup contract; platform recording delivery remains untouched. */
    public static synchronized void installMediaRecorder(Method setup, UnaryOperator<Parcel> parcelMapper,
            UnaryOperator<String> packageMapper) {
        Class<?>[] expected = {Object.class, String.class, Parcel.class};
        if (mediaRecorderInstalled) return;
        validateCaptureSetup(setup, android.media.MediaRecorder.class, expected, void.class);
        hookParcelSetup(setup, expected, 2, 1, parcelMapper, packageMapper, null);
        mediaRecorderInstalled = true;
    }

    private static void validateCaptureSetup(Method setup, Class<?> owner, Class<?>[] expected,
            Class<?> returnType) {
        if (setup == null || setup.getDeclaringClass() != owner || !"native_setup".equals(setup.getName())
                || setup.getReturnType() != returnType || !Modifier.isNative(setup.getModifiers())
                || Modifier.isStatic(setup.getModifiers())
                || !Arrays.equals(setup.getParameterTypes(), expected)) {
            throw new IllegalArgumentException("Unexpected " + owner.getSimpleName() + " native setup signature");
        }
    }

    private static void hookParcelSetup(Method setup, Class<?>[] expected, int parcelIndex, int packageIndex,
            UnaryOperator<Parcel> parcelMapper, UnaryOperator<String> packageMapper, IntConsumer result) {
        if (parcelMapper == null || packageIndex >= 0 && packageMapper == null) {
            throw new IllegalArgumentException("Capture setup mappers are required");
        }
        if (!NativeBridge.initializeGuest()) throw new IllegalStateException(NativeBridge.getError());
        XposedBridge.hookMethod(setup, new XposedBridge.Interceptor(Integer.MAX_VALUE) {
            @Override public Object intercept(Member target, Object receiver, Object[] args,
                    XposedBridge.OriginalCall next) throws Throwable {
                if (args == null || args.length != expected.length) return next.invoke(receiver, args);
                Object[] copied = args.clone();
                Parcel original = (Parcel) args[parcelIndex];
                Parcel mapped = parcelMapper.apply(original);
                try {
                    if (mapped != null) copied[parcelIndex] = mapped;
                    if (packageIndex >= 0 && args[packageIndex] instanceof String) {
                        copied[packageIndex] = packageMapper.apply((String) args[packageIndex]);
                    }
                    Object status = next.invoke(receiver, copied);
                    if (result != null) result.accept((Integer) status);
                    return status;
                } finally {
                    if (mapped != null && mapped != original) mapped.recycle();
                }
            }
        });
    }
}
