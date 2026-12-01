package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

final class VirtualSimTelephonyPropertyPolicy {
    private static final String TELEPHONY_MANAGER = "android.telephony.TelephonyManager";

    enum Value {
        NONE,
        MODEM_COUNT,
        MULTI_SIM_ENABLED,
        NETWORK_OPERATOR,
        NETWORK_OPERATOR_NAME,
        NETWORK_ROAMING,
        SIM_OPERATOR_NUMERIC,
        SIM_OPERATOR_NAME,
        SIM_COUNTRY_ISO,
        CALL_STATE_UNAVAILABLE,
        UNSUPPORTED
    }

    private VirtualSimTelephonyPropertyPolicy() { }

    static boolean isManagedName(String methodName) {
        switch (methodName) {
            case "getPhoneCount":
            case "getActiveModemCount":
            case "getSimCount":
            case "isMultiSimEnabled":
            case "getNetworkOperatorForPhone":
            case "getNetworkOperatorName":
            case "isNetworkRoaming":
            case "getSimOperatorNumericForPhone":
            case "getSimOperatorNameForPhone":
            case "getSimCountryIsoForPhone":
            case "getCallState":
                return true;
            default:
                return false;
        }
    }

    static Value classify(Method method) {
        if (method == null) return Value.NONE;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names);
    }

    static Value classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isManagedName(methodName)) return Value.NONE;
        if (!TELEPHONY_MANAGER.equals(declaringClass)) return Value.UNSUPPORTED;
        switch (methodName) {
            case "getPhoneCount":
            case "getActiveModemCount":
            case "getSimCount":
                return matches(returnType, parameterTypes, "int")
                        ? Value.MODEM_COUNT : Value.UNSUPPORTED;
            case "isMultiSimEnabled":
                return matches(returnType, parameterTypes, "boolean")
                        ? Value.MULTI_SIM_ENABLED : Value.UNSUPPORTED;
            case "getNetworkOperatorForPhone":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Value.NETWORK_OPERATOR : Value.UNSUPPORTED;
            case "getNetworkOperatorName":
                if (matches(returnType, parameterTypes, "java.lang.String")) {
                    return Value.NONE;
                }
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Value.NETWORK_OPERATOR_NAME : Value.UNSUPPORTED;
            case "isNetworkRoaming":
                if (matches(returnType, parameterTypes, "boolean")) {
                    return Value.NONE;
                }
                return matches(returnType, parameterTypes, "boolean", "int")
                        ? Value.NETWORK_ROAMING : Value.UNSUPPORTED;
            case "getSimOperatorNumericForPhone":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Value.SIM_OPERATOR_NUMERIC : Value.UNSUPPORTED;
            case "getSimOperatorNameForPhone":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Value.SIM_OPERATOR_NAME : Value.UNSUPPORTED;
            case "getSimCountryIsoForPhone":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? Value.SIM_COUNTRY_ISO : Value.UNSUPPORTED;
            case "getCallState":
                return matches(returnType, parameterTypes, "int")
                        ? Value.CALL_STATE_UNAVAILABLE : Value.UNSUPPORTED;
            default:
                return Value.UNSUPPORTED;
        }
    }

    static boolean hasPhoneIndexArguments(Object[] arguments) {
        return arguments != null && arguments.length == 1
                && arguments[0] instanceof Integer;
    }

    static boolean usesSubscriptionId(Value value) {
        return value == Value.NETWORK_OPERATOR_NAME || value == Value.NETWORK_ROAMING;
    }

    private static boolean matches(String returnType, String[] actual, String expectedReturn,
            String... expectedParameters) {
        if (!expectedReturn.equals(returnType) || actual == null
                || actual.length != expectedParameters.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameters[index].equals(actual[index])) return false;
        }
        return true;
    }
}
