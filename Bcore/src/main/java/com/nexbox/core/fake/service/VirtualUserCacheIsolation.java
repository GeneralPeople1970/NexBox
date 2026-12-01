package com.nexbox.core.fake.service;

import android.os.UserManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Disable only cache objects owned by this boot UserManager, including future instances by name. */
final class VirtualUserCacheIsolation {
    private VirtualUserCacheIsolation() { }

    static void install(Object manager) throws ReflectiveOperationException {
        Class<?> owner = UserManager.class;
        if (!owner.isInstance(manager)) throw new IllegalArgumentException("Expected platform UserManager");
        int disabled = caches(owner, manager);
        Object generated = null;
        for (Field field : fields(owner, false)) {
            if (!"mIpcDataCache".equals(field.getName())) continue;
            if (field.getType() != Object.class) throw new IllegalStateException("Unexpected UserManager cache holder type");
            field.setAccessible(true);
            generated = field.get(manager);
        }
        if (generated != null) {
            Class<?> type = generated.getClass();
            if (!"android.os.UserManagerCache".equals(type.getName()) || type.getClassLoader() != owner.getClassLoader())
                throw new IllegalStateException("Unexpected generated UserManager cache owner");
            disabled += caches(type, generated);
        }
        Slog.d("HookContract", "action=isolateUserCaches stage=configured scope=current_process cacheCount=" + disabled);
    }

    private static int caches(Class<?> owner, Object instance) throws ReflectiveOperationException {
        int count = 0;
        for (boolean isStatic : new boolean[]{true, false}) {
            for (Field field : fields(owner, isStatic)) {
                String name = field.getType().getName();
                boolean config = "android.os.IpcDataCache$Config".equals(name);
                boolean cache = derives(field.getType(), "android.app.PropertyInvalidatedCache");
                if (!config && !cache) continue;
                if (field.getType().getClassLoader() != UserManager.class.getClassLoader())
                    throw new IllegalStateException("Unexpected UserManager cache classloader");
                field.setAccessible(true);
                Object value = field.get(isStatic ? null : instance);
                if (value == null) continue;
                Method disable = method(field.getType(), config ? "disableAllForCurrentProcess" : "disableLocal");
                disable.invoke(value);
                count++;
            }
        }
        return count;
    }

    private static boolean derives(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass())
            if (name.equals(current.getName())) return true;
        return false;
    }

    private static Method method(Class<?> type, String name) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method;
                try { method = current.getDeclaredMethod(name); }
                catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                    method = HiddenApiBypass.getDeclaredMethod(current, name);
                }
                if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class)
                    throw new IllegalStateException("Unexpected process-local cache disable method");
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException trySuperclass) { }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static List<Field> fields(Class<?> owner, boolean isStatic) {
        List<Field> candidates;
        try { candidates = java.util.Arrays.asList(owner.getDeclaredFields()); }
        catch (SecurityException restricted) { candidates = java.util.Collections.emptyList(); }
        // Hidden API filtering can silently remove fields; include only this exact owner's fields.
        ArrayList<Field> result = new ArrayList<>();
        ArrayList<Field> combined = new ArrayList<>(candidates);
        combined.addAll(isStatic ? HiddenApiBypass.getStaticFields(owner) : HiddenApiBypass.getInstanceFields(owner));
        for (Field field : combined) {
            if (field.getDeclaringClass() == owner && Modifier.isStatic(field.getModifiers()) == isStatic
                    && result.stream().noneMatch(prior -> prior.getName().equals(field.getName()))) result.add(field);
        }
        return result;
    }
}
