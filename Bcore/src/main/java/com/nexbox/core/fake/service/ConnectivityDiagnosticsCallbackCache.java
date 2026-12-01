package com.nexbox.core.fake.service;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

final class ConnectivityDiagnosticsCallbackCache {
    private static final String MANAGER_CLASS = "android.net.ConnectivityDiagnosticsManager";
    private static final String CALLBACK_INTERFACE = "android.net.IConnectivityDiagnosticsCallback";
    private static final String CALLBACKS_FIELD = "sCallbacks";

    private ConnectivityDiagnosticsCallbackCache() { }

    static ConnectivityDiagnosticsCachePolicy.CleanupResult removeRejectedRegistration(
            Method method, Object[] args) {
        if (method == null || !"registerConnectivityDiagnosticsCallback".equals(method.getName())
                || args == null) {
            return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
        }
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (parameterTypes.length != args.length || parameterTypes.length == 0
                || !CALLBACK_INTERFACE.equals(parameterTypes[0].getName())) {
            return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
        }
        Object callbackBinder = args[0];
        if (callbackBinder == null) return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
        try {
            ClassLoader loader = ConnectivityDiagnosticsCallbackCache.class.getClassLoader();
            Class<?> manager = Class.forName(MANAGER_CLASS, false, loader);
            if (!MANAGER_CLASS.equals(manager.getName())) {
                return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
            }
            ClassLoader managerLoader = manager.getClassLoader();
            Class<?> callbackType = Class.forName(
                    MANAGER_CLASS + "$ConnectivityDiagnosticsCallback", false, managerLoader);
            Class<?> binderType = Class.forName(
                    MANAGER_CLASS + "$ConnectivityDiagnosticsBinder", false, managerLoader);
            Class<?> callbackInterface = Class.forName(CALLBACK_INTERFACE, false, managerLoader);
            if (callbackType.getDeclaringClass() != manager
                    || !Modifier.isStatic(callbackType.getModifiers())
                    || !Modifier.isAbstract(callbackType.getModifiers())
                    || binderType.getDeclaringClass() != manager
                    || !Modifier.isStatic(binderType.getModifiers())
                    || !callbackInterface.isAssignableFrom(binderType)
                    || callbackBinder.getClass() != binderType) {
                return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
            }

            Field callbacksField = findCallbacksField(manager);
            if (callbacksField.getDeclaringClass() != manager
                    || !CALLBACKS_FIELD.equals(callbacksField.getName())
                    || callbacksField.getType() != Map.class
                    || !Modifier.isPublic(callbacksField.getModifiers())
                    || !Modifier.isStatic(callbacksField.getModifiers())
                    || !Modifier.isFinal(callbacksField.getModifiers())
                    || !hasExpectedGenericTypes(callbacksField, callbackType, binderType)) {
                return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
            }
            Object callbacks = callbacksField.get(null);
            if (callbacks == null || callbacks.getClass() != ConcurrentHashMap.class) {
                return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
            }
            return ConnectivityDiagnosticsCachePolicy.removeCallbackByIdentity(
                    (ConcurrentHashMap<?, ?>) callbacks, callbackType, callbackBinder);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return ConnectivityDiagnosticsCachePolicy.CleanupResult.UNCONFIRMED;
        }
    }

    private static Field findCallbacksField(Class<?> manager) throws NoSuchFieldException {
        try {
            Field field = manager.getDeclaredField(CALLBACKS_FIELD);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException | RuntimeException ordinaryFailure) {
            for (Field candidate : HiddenApiBypass.getStaticFields(manager)) {
                if (!CALLBACKS_FIELD.equals(candidate.getName())) continue;
                candidate.setAccessible(true);
                return candidate;
            }
            throw new NoSuchFieldException(MANAGER_CLASS + "." + CALLBACKS_FIELD);
        }
    }

    private static boolean hasExpectedGenericTypes(Field field, Class<?> callbackType,
            Class<?> binderType) {
        Type genericType = field.getGenericType();
        if (!(genericType instanceof ParameterizedType)) return false;
        ParameterizedType parameterizedType = (ParameterizedType) genericType;
        if (parameterizedType.getRawType() != Map.class) return false;
        Type[] typeArguments = parameterizedType.getActualTypeArguments();
        return typeArguments.length == 2
                && typeArguments[0] == callbackType
                && typeArguments[1] == binderType;
    }
}
