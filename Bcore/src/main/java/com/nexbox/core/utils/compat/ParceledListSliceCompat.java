package com.nexbox.core.utils.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.nexbox.core.utils.Slog;

import black.android.content.pm.BRParceledListSlice;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

public final class ParceledListSliceCompat {
    private static final Set<String> LOGGED_TYPES = ConcurrentHashMap.newKeySet();
    private ParceledListSliceCompat() { }

    public static boolean isReturnParceledListSlice(Method method) {
        return method != null && BRParceledListSlice.getRealClass().isAssignableFrom(method.getReturnType());
    }

    public static boolean isParceledListSlice(Object value) {
        return value != null && BRParceledListSlice.getRealClass().isInstance(value);
    }

    public static Object create(List<?> list) {
        return create(BRParceledListSlice.getRealClass(), list);
    }

    /** Preserve the interface's exact container type, including API 37 PackageInfoList. */
    public static Object create(Method method, List<?> list) {
        if (method == null) throw new IllegalArgumentException("List result method is required");
        return create(method.getReturnType(), list);
    }

    private static Object create(Class<?> type, List<?> list) {
        if (list == null) throw new IllegalStateException("List service returned null");
        List<?> snapshot = new ArrayList<>(list);
        if (List.class.isAssignableFrom(type) && type.isInstance(snapshot)) return snapshot;
        if (!BRParceledListSlice.getRealClass().isAssignableFrom(type)
                || type.getClassLoader() != BRParceledListSlice.getRealClass().getClassLoader()) {
            throw new UnsupportedOperationException("Unsupported list result type: " + type.getName());
        }
        try {
            Constructor<?> constructor;
            try {
                constructor = type.getDeclaredConstructor(List.class);
                constructor.setAccessible(true);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                constructor = HiddenApiBypass.getDeclaredConstructor(type, List.class);
                constructor.setAccessible(true);
            }
            Object result = constructor.newInstance(snapshot);
            if (!type.isInstance(result)) throw new IllegalStateException("List result type mismatch");
            try {
                if (LOGGED_TYPES.size() < 16 && LOGGED_TYPES.add(type.getName()))
                    Slog.d("ListResult", "action=wrap stage=created returnType=" + type.getName());
            } catch (Throwable ignored) { /* Optional type diagnostics cannot replace the list. */ }
            return result;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot construct list result: " + type.getName(), failure);
        }
    }
}
