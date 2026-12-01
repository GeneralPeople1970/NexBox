package com.nexbox.core.fake.service;

final class MediaCommunicationGuestPolicy {
    private static final String SERVICE = "android.media.IMediaCommunicationService";
    private static final String SESSION_CALLBACK =
            "android.media.IMediaCommunicationServiceCallback";
    private static final String SESSION_TOKEN_SLICE = "android.media.MediaParceledListSlice";

    enum Decision {
        EMPTY_SESSION_LIST,
        SESSION_PUBLISH_UNAVAILABLE,
        CALLBACK_REGISTRATION_UNAVAILABLE,
        CALLBACK_OWNER_UNAVAILABLE,
        REJECT_UNSUPPORTED_SIGNATURE,
        NONE
    }

    private MediaCommunicationGuestPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isSensitiveName(methodName)) return Decision.NONE;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "notifySession2Created":
                return matches(returnType, parameterTypes, "void", "android.media.Session2Token")
                        ? Decision.SESSION_PUBLISH_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSession2Tokens":
                return matches(returnType, parameterTypes, SESSION_TOKEN_SLICE, "int")
                        ? Decision.EMPTY_SESSION_LIST : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "registerCallback":
                return matches(returnType, parameterTypes, "void", SESSION_CALLBACK,
                        "java.lang.String")
                        ? Decision.CALLBACK_REGISTRATION_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unregisterCallback":
                return matches(returnType, parameterTypes, "void", SESSION_CALLBACK)
                        ? Decision.CALLBACK_OWNER_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isSensitiveName(String methodName) {
        return "notifySession2Created".equals(methodName)
                || "getSession2Tokens".equals(methodName)
                || "registerCallback".equals(methodName)
                || "unregisterCallback".equals(methodName);
    }

    private static boolean matches(String returnType, String[] actual,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
