package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class AppOpsGuestMethodPolicy {
    enum Kind {
        SHOULD_COLLECT_NOTES,
        PROXY_QUERY,
        VALIDATION_NOOP,
        SERVICE_METADATA,
        UNSUPPORTED
    }

    private static final String APP_OPS_SERVICE = "com.android.internal.app.IAppOpsService";

    private AppOpsGuestMethodPolicy() {
    }

    static Kind classify(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterTypeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypeNames[index] = parameterTypes[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames);
    }

    static Kind classify(String owner, String name, String returnType,
            String... parameterTypes) {
        if (!APP_OPS_SERVICE.equals(owner)) {
            return Kind.UNSUPPORTED;
        }
        if ("shouldCollectNotes".equals(name)) {
            return matches(returnType, parameterTypes, "boolean", "int")
                    ? Kind.SHOULD_COLLECT_NOTES : Kind.UNSUPPORTED;
        }
        if ("isProxying".equals(name)) {
            return matches(returnType, parameterTypes, "boolean", "int", "java.lang.String",
                    "java.lang.String", "int", "java.lang.String")
                    ? Kind.PROXY_QUERY : Kind.UNSUPPORTED;
        }
        if ("collectNoteOpCallsForValidation".equals(name)) {
            return matches(returnType, parameterTypes, "void", "java.lang.String", "int",
                    "java.lang.String", "long")
                    ? Kind.VALIDATION_NOOP : Kind.UNSUPPORTED;
        }
        if ("getInterfaceVersion".equals(name)) {
            return matches(returnType, parameterTypes, "int")
                    ? Kind.SERVICE_METADATA : Kind.UNSUPPORTED;
        }
        if ("getInterfaceHash".equals(name)) {
            return matches(returnType, parameterTypes, "java.lang.String")
                    ? Kind.SERVICE_METADATA : Kind.UNSUPPORTED;
        }
        return Kind.UNSUPPORTED;
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(actualReturnType)
                || actualParameterTypes.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actualParameterTypes.length; index++) {
            if (!expectedParameterTypes[index].equals(actualParameterTypes[index])) {
                return false;
            }
        }
        return true;
    }
}
