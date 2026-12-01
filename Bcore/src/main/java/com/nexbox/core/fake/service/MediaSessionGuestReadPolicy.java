package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.List;

final class MediaSessionGuestReadPolicy {
    private static final String SESSION_MANAGER = "android.media.session.ISessionManager";
    private static final String ACTIVE_SESSIONS_LISTENER =
            "android.media.session.IActiveSessionsListener";
    private static final String MEDIA_KEY_SESSION_LISTENER =
            "android.media.session.IOnMediaKeyEventSessionChangedListener";
    private static final String MEDIA_KEY_DISPATCHED_LISTENER =
            "android.media.session.IOnMediaKeyEventDispatchedListener";
    private static final String SESSION2_TOKENS_LISTENER =
            "android.media.session.ISession2TokensListener";

    enum Decision {
        EMPTY_LIST,
        NULL_VALUE,
        EMPTY_STRING,
        LISTENER_UNAVAILABLE,
        LISTENER_SIGNATURE_UNSUPPORTED,
        UNSUPPORTED,
        NONE
    }

    private MediaSessionGuestReadPolicy() { }

    static Decision classify(Method method) {
        if (method == null) return Decision.NONE;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterTypeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypeNames[index] = parameterTypes[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames);
    }

    static Decision classify(String owner, String name, String returnType,
            String... parameterTypes) {
        if ("getSessions".equals(name)) {
            if (!SESSION_MANAGER.equals(owner) || !List.class.getName().equals(returnType)) {
                return Decision.UNSUPPORTED;
            }
            if (matches(parameterTypes, "android.content.ComponentName", "int")
                    || matches(parameterTypes, "android.content.ComponentName", "int",
                    "java.lang.String")) {
                return Decision.EMPTY_LIST;
            }
            return Decision.UNSUPPORTED;
        }
        if ("getMediaKeyEventSession".equals(name)) {
            return SESSION_MANAGER.equals(owner)
                    && "android.media.session.MediaSession$Token".equals(returnType)
                    && matches(parameterTypes, "java.lang.String")
                    ? Decision.NULL_VALUE : Decision.UNSUPPORTED;
        }
        if ("getMediaKeyEventSessionPackageName".equals(name)) {
            return SESSION_MANAGER.equals(owner) && "java.lang.String".equals(returnType)
                    && matches(parameterTypes, "java.lang.String")
                    ? Decision.EMPTY_STRING : Decision.UNSUPPORTED;
        }
        if (isSessionListenerMethod(name)) {
            if (!SESSION_MANAGER.equals(owner) || !"void".equals(returnType)) {
                return Decision.UNSUPPORTED;
            }
            return hasSupportedListenerSignature(name, parameterTypes)
                    ? Decision.LISTENER_UNAVAILABLE : Decision.LISTENER_SIGNATURE_UNSUPPORTED;
        }
        return Decision.NONE;
    }

    static boolean isHandledName(String methodName) {
        return "getSessions".equals(methodName)
                || "getMediaKeyEventSession".equals(methodName)
                || "getMediaKeyEventSessionPackageName".equals(methodName)
                || isSessionListenerMethod(methodName);
    }

    private static boolean isSessionListenerMethod(String name) {
        switch (name) {
            case "addSessionsListener":
            case "removeSessionsListener":
            case "removeSessionsListenerForPackage":
            case "addOnMediaKeyEventSessionChangedListener":
            case "removeOnMediaKeyEventSessionChangedListener":
            case "addOnMediaKeyEventDispatchedListener":
            case "removeOnMediaKeyEventDispatchedListener":
            case "addSession2TokensListener":
            case "removeSession2TokensListener":
                return true;
            default:
                return false;
        }
    }

    private static boolean hasSupportedListenerSignature(String name, String[] parameters) {
        switch (name) {
            case "addSessionsListener":
                return matches(parameters, ACTIVE_SESSIONS_LISTENER,
                        "android.content.ComponentName", "int")
                        || matches(parameters, ACTIVE_SESSIONS_LISTENER,
                        "android.content.ComponentName", "int", "java.lang.String");
            case "removeSessionsListener":
            case "removeSessionsListenerForPackage":
                return matches(parameters, ACTIVE_SESSIONS_LISTENER);
            case "addOnMediaKeyEventSessionChangedListener":
                return matches(parameters, MEDIA_KEY_SESSION_LISTENER, "java.lang.String");
            case "removeOnMediaKeyEventSessionChangedListener":
                return matches(parameters, MEDIA_KEY_SESSION_LISTENER);
            case "addOnMediaKeyEventDispatchedListener":
            case "removeOnMediaKeyEventDispatchedListener":
                return matches(parameters, MEDIA_KEY_DISPATCHED_LISTENER);
            case "addSession2TokensListener":
                return matches(parameters, SESSION2_TOKENS_LISTENER, "int");
            case "removeSession2TokensListener":
                return matches(parameters, SESSION2_TOKENS_LISTENER);
            default:
                return false;
        }
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
