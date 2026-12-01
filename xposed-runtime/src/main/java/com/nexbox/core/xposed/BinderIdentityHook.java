package com.nexbox.core.xposed;

import android.os.Binder;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.function.Supplier;

import de.robv.android.xposed.XposedBridge;

/** Capture a live incoming identity at the Java entry called by the native Binder transport. */
public final class BinderIdentityHook {
    private static boolean installed;

    private BinderIdentityHook() { }

    public static synchronized void install(Method dispatch, Supplier<AutoCloseable> identity) {
        if (installed) return;
        if (dispatch.getDeclaringClass() != Binder.class || !"execTransact".equals(dispatch.getName())
                || dispatch.getReturnType() != boolean.class || Modifier.isNative(dispatch.getModifiers())
                || Modifier.isStatic(dispatch.getModifiers()) || identity == null
                || !Arrays.equals(dispatch.getParameterTypes(),
                        new Class<?>[]{int.class, long.class, long.class, int.class})) {
            throw new IllegalArgumentException("Unexpected Binder dispatch boundary");
        }
        if (!NativeBridge.initializeGuest()) throw new IllegalStateException(NativeBridge.getError());
        XposedBridge.hookMethod(dispatch, new XposedBridge.Interceptor(Integer.MAX_VALUE) {
            @Override public Object intercept(Member target, Object receiver, Object[] args,
                    XposedBridge.OriginalCall next) throws Throwable {
                try (AutoCloseable ignored = identity.get()) {
                    return next.invoke(receiver, args);
                }
            }
        });
        installed = true;
    }
}
