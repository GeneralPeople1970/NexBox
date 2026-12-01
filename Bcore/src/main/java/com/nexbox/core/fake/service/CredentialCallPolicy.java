package com.nexbox.core.fake.service;

import java.util.Arrays;

final class CredentialCallPolicy {
    enum Action {
        CALLBACK_ERROR,
        RETURN_EMPTY_LIST,
        RETURN_FALSE,
        REJECT,
        UNSUPPORTED_SIGNATURE
    }

    static final class Decision {
        final Action action;
        final int callbackIndex;
        final String callbackInterface;
        final String errorType;
        final String reason;

        private Decision(Action action, int callbackIndex, String callbackInterface, String errorType,
                String reason) {
            this.action = action;
            this.callbackIndex = callbackIndex;
            this.callbackInterface = callbackInterface;
            this.errorType = errorType;
            this.reason = reason;
        }
    }

    private static final String CANCELLATION_SIGNAL = "android.os.ICancellationSignal";
    private static final String STRING = "java.lang.String";
    private static final String LIST = "java.util.List";

    private static final String GET_REQUEST = "android.credentials.GetCredentialRequest";
    private static final String CREATE_REQUEST = "android.credentials.CreateCredentialRequest";
    private static final String CLEAR_REQUEST = "android.credentials.ClearCredentialStateRequest";
    private static final String REGISTER_DESCRIPTION_REQUEST =
            "android.credentials.RegisterCredentialDescriptionRequest";
    private static final String UNREGISTER_DESCRIPTION_REQUEST =
            "android.credentials.UnregisterCredentialDescriptionRequest";
    private static final String COMPONENT_NAME = "android.content.ComponentName";
    private static final String BINDER = "android.os.IBinder";

    private static final String GET_CALLBACK = "android.credentials.IGetCredentialCallback";
    private static final String PREPARE_CALLBACK = "android.credentials.IPrepareGetCredentialCallback";
    private static final String CANDIDATE_CALLBACK =
            "android.credentials.IGetCandidateCredentialsCallback";
    private static final String CREATE_CALLBACK = "android.credentials.ICreateCredentialCallback";
    private static final String CLEAR_CALLBACK = "android.credentials.IClearCredentialStateCallback";
    private static final String ENABLED_PROVIDERS_CALLBACK =
            "android.credentials.ISetEnabledProvidersCallback";

    private static final String GET_ERROR =
            "android.credentials.GetCredentialException.TYPE_UNKNOWN";
    private static final String CANDIDATE_ERROR =
            "android.credentials.GetCandidateCredentialsException.TYPE_UNKNOWN";
    private static final String CREATE_ERROR =
            "android.credentials.CreateCredentialException.TYPE_UNKNOWN";
    private static final String CLEAR_ERROR =
            "android.credentials.ClearCredentialStateException.TYPE_UNKNOWN";
    private static final String ENABLED_PROVIDERS_ERROR =
            "android.credentials.SetEnabledProvidersException.TYPE_UNKNOWN";

    private CredentialCallPolicy() { }

    static Decision resolveGuestOperation(String method, String returnType, String[] parameterTypes) {
        if (matches(method, returnType, parameterTypes, "executeGetCredential", CANCELLATION_SIGNAL,
                GET_REQUEST, GET_CALLBACK, STRING)) {
            return callbackError(1, GET_CALLBACK, GET_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "executePrepareGetCredential",
                CANCELLATION_SIGNAL, GET_REQUEST, PREPARE_CALLBACK, GET_CALLBACK, STRING)) {
            return callbackError(1, PREPARE_CALLBACK, GET_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "getCandidateCredentials",
                CANCELLATION_SIGNAL, GET_REQUEST, CANDIDATE_CALLBACK, BINDER, STRING)) {
            return callbackError(1, CANDIDATE_CALLBACK, CANDIDATE_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "executeCreateCredential",
                CANCELLATION_SIGNAL, CREATE_REQUEST, CREATE_CALLBACK, STRING)) {
            return callbackError(1, CREATE_CALLBACK, CREATE_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "clearCredentialState",
                CANCELLATION_SIGNAL, CLEAR_REQUEST, CLEAR_CALLBACK, STRING)) {
            return callbackError(1, CLEAR_CALLBACK, CLEAR_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "setEnabledProviders", "void",
                LIST, LIST, "int", ENABLED_PROVIDERS_CALLBACK)) {
            return callbackError(3, ENABLED_PROVIDERS_CALLBACK, ENABLED_PROVIDERS_ERROR);
        }
        if (matches(method, returnType, parameterTypes, "isEnabledCredentialProviderService",
                "boolean", COMPONENT_NAME, STRING)
                || matches(method, returnType, parameterTypes, "isServiceEnabled", "boolean")) {
            return decision(Action.RETURN_FALSE);
        }
        if (matches(method, returnType, parameterTypes, "getCredentialProviderServicesForTesting",
                LIST, "int")
                || matches(method, returnType, parameterTypes, "getCredentialProviderServices",
                        LIST, "int", "int")) {
            return decision(Action.RETURN_EMPTY_LIST);
        }
        if (matches(method, returnType, parameterTypes, "registerCredentialDescription", "void",
                REGISTER_DESCRIPTION_REQUEST, STRING)
                || matches(method, returnType, parameterTypes, "unregisterCredentialDescription", "void",
                        UNREGISTER_DESCRIPTION_REQUEST, STRING)) {
            return decision(Action.REJECT);
        }

        Decision callbackDecision = callbackDecision(parameterTypes);
        return callbackDecision == null
                ? decision(Action.UNSUPPORTED_SIGNATURE)
                : callbackDecision;
    }

    private static Decision callbackDecision(String[] parameterTypes) {
        if (parameterTypes == null) return null;
        for (int index = 0; index < parameterTypes.length; index++) {
            String type = parameterTypes[index];
            if (GET_CALLBACK.equals(type) || PREPARE_CALLBACK.equals(type)) {
                return callbackError(index, type, GET_ERROR, "unsupported_method_signature");
            }
            if (CANDIDATE_CALLBACK.equals(type)) {
                return callbackError(index, type, CANDIDATE_ERROR, "unsupported_method_signature");
            }
            if (CREATE_CALLBACK.equals(type)) {
                return callbackError(index, type, CREATE_ERROR, "unsupported_method_signature");
            }
            if (CLEAR_CALLBACK.equals(type)) {
                return callbackError(index, type, CLEAR_ERROR, "unsupported_method_signature");
            }
            if (ENABLED_PROVIDERS_CALLBACK.equals(type)) {
                return callbackError(index, type, ENABLED_PROVIDERS_ERROR, "unsupported_method_signature");
            }
        }
        return null;
    }

    private static Decision callbackError(int callbackIndex, String callbackInterface, String errorType) {
        return callbackError(callbackIndex, callbackInterface, errorType,
                "guest_credential_backend_unavailable");
    }

    private static Decision callbackError(int callbackIndex, String callbackInterface, String errorType,
            String reason) {
        return new Decision(Action.CALLBACK_ERROR, callbackIndex, callbackInterface, errorType,
                reason);
    }

    private static Decision decision(Action action) {
        String reason = action == Action.UNSUPPORTED_SIGNATURE
                ? "unsupported_method_signature"
                : "guest_credential_backend_unavailable";
        return new Decision(action, -1, null, null, reason);
    }

    private static boolean matches(String method, String returnType, String[] parameterTypes,
            String expectedMethod, String expectedReturnType, String... expectedParameters) {
        return expectedMethod.equals(method)
                && expectedReturnType.equals(returnType)
                && Arrays.equals(expectedParameters, parameterTypes);
    }
}
