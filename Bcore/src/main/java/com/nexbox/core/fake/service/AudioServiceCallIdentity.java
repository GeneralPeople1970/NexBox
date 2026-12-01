package com.nexbox.core.fake.service;

import android.media.AudioManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.SystemCallIdentity;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

final class AudioServiceCallIdentity {
    private static volatile Field serviceCache;
    private AudioServiceCallIdentity() { }

    static Object[] map(Method method, Object[] args) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess() || BActivityThread.getAppConfig() == null) return args;
        String name = method.getName();
        if ("setMicrophoneMute".equals(name)
                && matches(method, boolean.class, String.class, int.class, String.class)) {
            Object[] mapped = SystemCallIdentity.packageArguments(args, 1, 3, "audio.setMicrophoneMute");
            if (mapped == args) return args;
            GuestPermissionChecks.requireDeclaredAny("android.permission.MODIFY_AUDIO_SETTINGS");
            int requestedUser = (Integer) args[2];
            if (requestedUser != BActivityThread.getUserId() && requestedUser != NexBoxCore.getHostUserId()) {
                throw new SecurityException("Microphone request targets another Android user");
            }
            mapped[2] = NexBoxCore.getHostUserId();
            return mapped;
        }
        if ("setMode".equals(name) && matches(method, int.class, android.os.IBinder.class, String.class)) {
            Object[] mapped = SystemCallIdentity.packageArguments(args, 2, -1, "audio.setMode");
            if (mapped != args) GuestPermissionChecks.requireDeclaredAny("android.permission.MODIFY_AUDIO_SETTINGS");
            return mapped;
        }
        // Vendor ForUser contracts are not inferred by position; their values remain unchanged.
        return args;
    }

    static void installCache(Object proxy) {
        try {
            Field field;
            try { field = AudioManager.class.getDeclaredField("sService"); }
            catch (NoSuchFieldException | SecurityException ordinaryFailure) {
                field = null;
                for (Field candidate : HiddenApiBypass.getStaticFields(AudioManager.class)) {
                    if ("sService".equals(candidate.getName())) { field = candidate; break; }
                }
                if (field == null) throw new NoSuchFieldException("AudioManager.sService");
            }
            if (field.getDeclaringClass() != AudioManager.class
                    || !java.lang.reflect.Modifier.isStatic(field.getModifiers())
                    || !"android.media.IAudioService".equals(field.getType().getName())) {
                throw new IllegalStateException("Unexpected AudioManager service cache");
            }
            field.setAccessible(true);
            field.set(null, proxy);
            if (field.get(null) != proxy) throw new IllegalStateException("Audio service cache did not update");
            serviceCache = field;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot update AudioManager service cache", failure);
        }
    }

    static boolean hasCache(Object proxy) {
        Field field = serviceCache;
        if (field == null) return false;
        try { return field.get(null) == proxy; }
        catch (IllegalAccessException failure) { return false; }
    }

    private static boolean matches(Method method, Class<?>... types) {
        return Arrays.equals(method.getParameterTypes(), types);
    }
}
