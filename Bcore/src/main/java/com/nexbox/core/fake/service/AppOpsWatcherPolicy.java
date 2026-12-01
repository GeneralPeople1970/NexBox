package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class AppOpsWatcherPolicy {
    private AppOpsWatcherPolicy() {
    }

    static boolean isRegistration(String methodName) {
        return methodName != null && methodName.startsWith("startWatching");
    }

    static boolean isRemoval(String methodName) {
        return methodName != null && methodName.startsWith("stopWatching");
    }

    static boolean isSupportedRemoval(Method method) {
        if (method.getReturnType() != void.class) {
            return false;
        }
        String name = method.getName();
        if ("stopWatchingMode".equals(name)) {
            return hasParameters(method, "com.android.internal.app.IAppOpsCallback");
        }
        if ("stopWatchingActive".equals(name)) {
            return hasParameters(method, "com.android.internal.app.IAppOpsActiveCallback");
        }
        if ("stopWatchingStarted".equals(name)) {
            return hasParameters(method, "com.android.internal.app.IAppOpsStartedCallback");
        }
        if ("stopWatchingNoted".equals(name)) {
            return hasParameters(method, "com.android.internal.app.IAppOpsNotedCallback");
        }
        if ("stopWatchingAsyncNoted".equals(name)) {
            return hasParameters(method, String.class.getName(),
                    "com.android.internal.app.IAppOpsAsyncNotedCallback");
        }
        return false;
    }

    private static boolean hasParameters(Method method, String... typeNames) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (parameterTypes.length != typeNames.length) {
            return false;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            if (!typeNames[index].equals(parameterTypes[index].getName())) {
                return false;
            }
        }
        return true;
    }
}
