package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class AppWidgetCallPolicy {
    private static final String APP_WIDGET_SERVICE =
            "com.android.internal.appwidget.IAppWidgetService";
    static final String EMPTY_ARRAY = "empty_array";
    static final String EMPTY_LIST = "empty_list";
    static final String EMPTY_PARCELLED_LIST_SLICE = "empty_parceled_list_slice";
    static final String VOID = "void";
    static final String BOOLEAN = "boolean";
    static final String INTEGER = "integer";

    private AppWidgetCallPolicy() { }

    static String startListeningResult(String returnType) {
        if ("android.content.pm.ParceledListSlice".equals(returnType)) {
            return EMPTY_PARCELLED_LIST_SLICE;
        }
        if (returnType != null && (returnType.startsWith("[") || returnType.endsWith("[]"))) {
            return EMPTY_ARRAY;
        }
        if ("java.util.List".equals(returnType)) return EMPTY_LIST;
        throw new UnsupportedOperationException("Unsupported AppWidget startListening result type");
    }

    static String bindRemoteViewsResult(String returnType) {
        if ("void".equals(returnType)) return VOID;
        if ("boolean".equals(returnType)) return BOOLEAN;
        if ("int".equals(returnType)) return INTEGER;
        throw new UnsupportedOperationException("Unsupported AppWidget bind result type");
    }

    static boolean returnsWidgetIds(String returnType) {
        return "[I".equals(returnType);
    }

    static boolean isQueryAppWidgetEventsSignature(Method method) {
        if (method == null
                || !"android.content.pm.ParceledListSlice".equals(method.getReturnType().getName())) {
            return false;
        }
        Class<?>[] parameters = method.getParameterTypes();
        return parameters.length == 3
                && String.class.equals(parameters[0])
                && long.class.equals(parameters[1])
                && long.class.equals(parameters[2]);
    }

    static boolean isRequestPinAppWidgetMethod(String methodName) {
        return "requestPinAppWidget".equals(methodName);
    }

    static boolean rejectUnhandledGuestMethod(boolean guestProcess, boolean hasLocalHook) {
        return guestProcess && !hasLocalHook;
    }

    static boolean isRequestPinAppWidgetSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return APP_WIDGET_SERVICE.equals(declaringClass)
                && isRequestPinAppWidgetMethod(methodName)
                && "boolean".equals(returnType)
                && parameterTypes != null
                && parameterTypes.length == 4
                && "java.lang.String".equals(parameterTypes[0])
                && "android.content.ComponentName".equals(parameterTypes[1])
                && "android.os.Bundle".equals(parameterTypes[2])
                && "android.content.IntentSender".equals(parameterTypes[3]);
    }
}
