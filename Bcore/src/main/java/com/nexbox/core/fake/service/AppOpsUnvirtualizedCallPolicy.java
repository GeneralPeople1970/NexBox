package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.util.ArrayMap;

import java.lang.reflect.Method;

final class AppOpsUnvirtualizedCallPolicy {
    enum Kind {
        NONE,
        BATCH_NOTE,
        PROXY_NOTE,
        PROXY_START,
        PROXY_FINISH,
        UNSUPPORTED
    }

    private AppOpsUnvirtualizedCallPolicy() {
    }

    static Kind classify(Method method) {
        String name = method.getName();
        if ("noteOperationsInBatch".equals(name)) {
            return signature(method, void.class, ArrayMap.class)
                    ? Kind.BATCH_NOTE : Kind.UNSUPPORTED;
        }
        if ("noteProxyOperationWithState".equals(name)) {
            return signature(method, "android.app.SyncNotedAppOp", int.class,
                    "android.content.AttributionSourceState", boolean.class, String.class,
                    boolean.class, boolean.class) ? Kind.PROXY_NOTE : Kind.UNSUPPORTED;
        }
        if ("startProxyOperationWithState".equals(name)) {
            return signature(method, "android.app.SyncNotedAppOp", IBinder.class, int.class,
                    "android.content.AttributionSourceState", boolean.class, boolean.class,
                    String.class, boolean.class, boolean.class, int.class, int.class, int.class)
                    ? Kind.PROXY_START : Kind.UNSUPPORTED;
        }
        if ("finishProxyOperationWithState".equals(name)) {
            return signature(method, "void", IBinder.class, int.class,
                    "android.content.AttributionSourceState", boolean.class)
                    ? Kind.PROXY_FINISH : Kind.UNSUPPORTED;
        }
        if (name.startsWith("noteProxyOperation")
                || name.startsWith("startProxyOperation")
                || name.startsWith("finishProxyOperation")) {
            return Kind.UNSUPPORTED;
        }
        return Kind.NONE;
    }

    private static boolean signature(Method method, Class<?> result, Class<?>... parameters) {
        return result.equals(method.getReturnType())
                && java.util.Arrays.equals(method.getParameterTypes(), parameters);
    }

    private static boolean signature(Method method, String result, Object... parameters) {
        if (!result.equals(method.getReturnType().getName())) {
            return false;
        }
        Class<?>[] actual = method.getParameterTypes();
        if (actual.length != parameters.length) {
            return false;
        }
        for (int index = 0; index < parameters.length; index++) {
            Object expected = parameters[index];
            String expectedName = expected instanceof Class
                    ? ((Class<?>) expected).getName() : (String) expected;
            if (!expectedName.equals(actual[index].getName())) {
                return false;
            }
        }
        return true;
    }
}
