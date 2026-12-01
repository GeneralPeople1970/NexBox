package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Arrays;

final class AutofillCallPolicy {
    enum Action {
        ADD_CLIENT,
        DISABLED_QUERY,
        INTERFACE_METADATA,
        LOCAL_NOOP,
        NO_SESSION,
        RESTORE_SESSION,
        SETUP_REJECTED,
        UNSUPPORTED
    }

    private static final String BINDER = "android.os.IBinder";
    private static final String COMPONENT_NAME = "android.content.ComponentName";
    private static final String RESULT_RECEIVER = "com.android.internal.os.IResultReceiver";

    private static final String[] START_SESSION = {
            BINDER,
            BINDER,
            "android.view.autofill.AutofillId",
            "android.graphics.Rect",
            "android.view.autofill.AutofillValue",
            "int",
            "boolean",
            "int",
            COMPONENT_NAME,
            "boolean",
            RESULT_RECEIVER
    };

    private static final String[] ADD_CLIENT = {
            "android.view.autofill.IAutoFillManagerClient",
            COMPONENT_NAME,
            "int",
            RESULT_RECEIVER,
            "boolean"
    };

    private static final String[] REMOVE_CLIENT = {
            "android.view.autofill.IAutoFillManagerClient",
            "int"
    };

    private static final String[] RESTORE_SESSION = {
            "int",
            BINDER,
            BINDER,
            RESULT_RECEIVER
    };

    private AutofillCallPolicy() { }

    static Action action(Method method) {
        return action(method.getName(), method.getReturnType().getName(), parameterTypeNames(method));
    }

    static Action action(String name, String returnType, String[] parameterTypes) {

        if (matches(name, returnType, parameterTypes, "asBinder", BINDER)) {
            return Action.INTERFACE_METADATA;
        }
        if (matches(name, returnType, parameterTypes, "getInterfaceVersion", "int")
                || matches(name, returnType, parameterTypes, "getInterfaceHash", "java.lang.String")) {
            return Action.INTERFACE_METADATA;
        }
        if (matches(name, returnType, parameterTypes, "startSession", "void", START_SESSION)) {
            return Action.NO_SESSION;
        }
        if (matches(name, returnType, parameterTypes, "restoreSession", "void", RESTORE_SESSION)) {
            return Action.RESTORE_SESSION;
        }
        if (matches(name, returnType, parameterTypes, "addClient", "void", ADD_CLIENT)) {
            return Action.ADD_CLIENT;
        }
        if (matches(name, returnType, parameterTypes, "removeClient", "void", REMOVE_CLIENT)) {
            return Action.LOCAL_NOOP;
        }
        if (isLocalCleanup(name, returnType, parameterTypes)) {
            return Action.LOCAL_NOOP;
        }
        if (isDisabledQuery(name, returnType, parameterTypes)) {
            return Action.DISABLED_QUERY;
        }
        if (isRejectedSetup(name, returnType, parameterTypes)) {
            return Action.SETUP_REJECTED;
        }
        if (isLocalSessionUpdate(name, returnType, parameterTypes)) {
            return Action.LOCAL_NOOP;
        }
        return Action.UNSUPPORTED;
    }

    static int resultReceiverIndex(String method, String returnType, String[] parameterTypes) {
        if (matches(method, returnType, parameterTypes, "startSession", "void", START_SESSION)) {
            return 10;
        }
        if (matches(method, returnType, parameterTypes, "restoreSession", "void", RESTORE_SESSION)) {
            return 3;
        }
        if (matches(method, returnType, parameterTypes, "addClient", "void", ADD_CLIENT)) {
            return 3;
        }
        return -1;
    }

    static int resultReceiverIndex(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        for (int index = 0; index < parameterTypes.length; index++) {
            if (RESULT_RECEIVER.equals(parameterTypes[index].getName())) return index;
        }
        return -1;
    }

    static int noSessionId() {
        return Integer.MAX_VALUE;
    }

    private static boolean isDisabledQuery(String name, String returnType, String[] parameterTypes) {
        return matches(name, returnType, parameterTypes,
                        "getFillEventHistory", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "isServiceSupported", "void", "int", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "isServiceEnabled", "void", "int", "java.lang.String", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getUserData", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getUserDataId", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "isFieldClassificationEnabled", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getAutofillServiceComponentName", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getAvailableFieldClassificationAlgorithms", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getDefaultFieldClassificationAlgorithm", "void", RESULT_RECEIVER)
                || matches(name, returnType, parameterTypes,
                        "getNoiseInjectionMasterSeed", "void", RESULT_RECEIVER);
    }

    private static boolean isRejectedSetup(String name, String returnType, String[] parameterTypes) {
        return matches(name, returnType, parameterTypes, "setAugmentedAutofillWhitelist",
                "void", "java.util.List", "java.util.List", RESULT_RECEIVER);
    }

    private static boolean isLocalCleanup(String name, String returnType, String[] parameterTypes) {
        return matches(name, returnType, parameterTypes, "cancelSession", "void", "int", "int")
                || matches(name, returnType, parameterTypes,
                        "finishSession", "void", "int", "int", "int");
    }

    private static boolean isLocalSessionUpdate(String name, String returnType, String[] parameterTypes) {
        return matches(name, returnType, parameterTypes,
                        "updateSession", "void", "int", "android.view.autofill.AutofillId",
                        "android.graphics.Rect", "android.view.autofill.AutofillValue",
                        "int", "int", "int")
                || matches(name, returnType, parameterTypes,
                        "setAutofillFailure", "void", "int", "java.util.List", "boolean", "int")
                || matches(name, returnType, parameterTypes,
                        "setViewAutofilled", "void", "int",
                        "android.view.autofill.AutofillId", "int")
                || matches(name, returnType, parameterTypes,
                        "setAuthenticationResult", "void", "android.os.Bundle",
                        "int", "int", "int")
                || matches(name, returnType, parameterTypes,
                        "setHasCallback", "void", "int", "int", "boolean")
                || matches(name, returnType, parameterTypes,
                        "setAutofillIdsAttemptedForRefill", "void", "int", "java.util.List", "int")
                || matches(name, returnType, parameterTypes,
                        "notifyNotExpiringResponseDuringAuth", "void", "int", "int")
                || matches(name, returnType, parameterTypes,
                        "notifyViewEnteredIgnoredDuringAuthCount", "void", "int", "int")
                || matches(name, returnType, parameterTypes,
                        "notifyImeAnimationStart", "void", "int", "long", "int")
                || matches(name, returnType, parameterTypes,
                        "notifyImeAnimationEnd", "void", "int", "long", "int")
                || matches(name, returnType, parameterTypes,
                        "onPendingSaveUi", "void", "int", BINDER)
                || matches(name, returnType, parameterTypes,
                        "disableOwnedAutofillServices", "void", "int")
                || matches(name, returnType, parameterTypes,
                        "setUserData", "void", "android.service.autofill.UserData")
                || matches(name, returnType, parameterTypes,
                        "autofillRemoteApp", "void", BINDER, "int",
                        "android.view.autofill.AutofillId",
                        "android.view.autofill.AutofillValue", "int")
                || matches(name, returnType, parameterTypes,
                        "notifySystemInlineSuggestions", "void", "int", "java.util.List", "int");
    }

    private static boolean matches(
            String method, String returnType, String[] parameterTypes,
            String expectedMethod, String expectedReturnType, String... expectedParameterTypes) {
        return expectedMethod.equals(method)
                && expectedReturnType.equals(returnType)
                && Arrays.equals(expectedParameterTypes, parameterTypes);
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }
}
