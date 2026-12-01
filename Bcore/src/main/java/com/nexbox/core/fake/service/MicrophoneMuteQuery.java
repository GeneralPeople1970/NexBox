package com.nexbox.core.fake.service;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** One exact public state read. Never changes the shared microphone or substitutes a default. */
final class MicrophoneMuteQuery {
    private MicrophoneMuteQuery() { }

    static boolean invoke(Object service, Method method, Object[] args) throws Throwable {
        if (AudioServiceGuestApiPolicy.classify(method) != AudioServiceGuestApiPolicy.Decision.READ_SYSTEM
                || args != null && args.length != 0) {
            throw new SecurityException("Unsupported microphone state read");
        }
        Object result;
        try { result = method.invoke(service, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
        if (!(result instanceof Boolean)) throw new IllegalStateException("Microphone state result is unavailable");
        return (Boolean) result;
    }
}
