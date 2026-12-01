package com.nexbox.core.fake.service;

final class LocationHostStatePolicy {
    private static final String SERVICE = "android.location.ILocationManager";
    private static final String CRITERIA = "android.location.Criteria";
    private static final String USER_HANDLE = "android.os.UserHandle";
    private static final String PROVIDER_PROPERTIES = "android.location.provider.ProviderProperties";

    enum Decision {
        LOCATION_ENABLED,
        PROVIDER_ENABLED,
        PROVIDER_LIST,
        BEST_PROVIDER,
        PROVIDER_PROPERTIES,
        BACKGROUND_WHITELIST,
        REJECT_UNSUPPORTED
    }

    private LocationHostStatePolicy() { }

    static boolean isManagedName(String methodName) {
        switch (methodName) {
            case "isLocationEnabled":
            case "isLocationEnabledForUser":
            case "isProviderEnabled":
            case "isProviderEnabledForUser":
            case "hasProvider":
            case "getAllProviders":
            case "getProviders":
            case "getBestProvider":
            case "getProviderProperties":
            case "getBackgroundThrottlingWhitelist":
                return true;
            default:
                return false;
        }
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isManagedName(methodName)) return null;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED;
        switch (methodName) {
            case "isLocationEnabled":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.LOCATION_ENABLED : Decision.REJECT_UNSUPPORTED;
            case "isLocationEnabledForUser":
                return matches(returnType, parameterTypes, "boolean", "int")
                        ? Decision.LOCATION_ENABLED : Decision.REJECT_UNSUPPORTED;
            case "isProviderEnabled":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.PROVIDER_ENABLED : Decision.REJECT_UNSUPPORTED;
            case "isProviderEnabledForUser":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String", "int")
                        ? Decision.PROVIDER_ENABLED : Decision.REJECT_UNSUPPORTED;
            case "hasProvider":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.PROVIDER_ENABLED : Decision.REJECT_UNSUPPORTED;
            case "getAllProviders":
                return matches(returnType, parameterTypes, "java.util.List")
                        ? Decision.PROVIDER_LIST : Decision.REJECT_UNSUPPORTED;
            case "getProviders":
                return matches(returnType, parameterTypes, "java.util.List",
                        CRITERIA, "boolean")
                        ? Decision.PROVIDER_LIST : Decision.REJECT_UNSUPPORTED;
            case "getBestProvider":
                return matches(returnType, parameterTypes, "java.lang.String",
                        CRITERIA, "boolean")
                        ? Decision.BEST_PROVIDER : Decision.REJECT_UNSUPPORTED;
            case "getProviderProperties":
                return matches(returnType, parameterTypes, PROVIDER_PROPERTIES,
                        "java.lang.String")
                        ? Decision.PROVIDER_PROPERTIES : Decision.REJECT_UNSUPPORTED;
            case "getBackgroundThrottlingWhitelist":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;")
                        ? Decision.BACKGROUND_WHITELIST : Decision.REJECT_UNSUPPORTED;
            default:
                return Decision.REJECT_UNSUPPORTED;
        }
    }

    static boolean hasValidArguments(Decision decision, Class<?>[] parameterTypes,
            Object[] arguments) {
        if (decision == null || parameterTypes == null || arguments == null
                || parameterTypes.length != arguments.length) {
            return false;
        }
        switch (decision) {
            case LOCATION_ENABLED:
                if (parameterTypes.length == 0) return arguments.length == 0;
                return parameterTypes.length == 1 && parameterTypes[0] == int.class
                        && arguments[0] instanceof Integer;
            case PROVIDER_ENABLED:
                if (parameterTypes.length == 1) {
                    return parameterTypes[0] == String.class
                            && arguments[0] instanceof String;
                }
                return parameterTypes.length == 2 && parameterTypes[0] == String.class
                        && parameterTypes[1] == int.class
                        && arguments[0] instanceof String
                        && arguments[1] instanceof Integer;
            case PROVIDER_LIST:
            case BEST_PROVIDER:
                if (parameterTypes.length == 0) return arguments.length == 0;
                return parameterTypes.length == 2
                        && CRITERIA.equals(parameterTypes[0].getName())
                        && (arguments[0] == null || parameterTypes[0].isInstance(arguments[0]))
                        && parameterTypes[1] == boolean.class
                        && arguments[1] instanceof Boolean;
            case PROVIDER_PROPERTIES:
                return parameterTypes.length == 1 && parameterTypes[0] == String.class
                        && arguments[0] instanceof String;
            case BACKGROUND_WHITELIST:
                return arguments.length == 0;
            default:
                return false;
        }
    }

    static boolean isCurrentUserArgument(Decision decision, Object[] arguments,
            int hostUserId, int virtualUserId) {
        if (decision != Decision.LOCATION_ENABLED
                && decision != Decision.PROVIDER_ENABLED) return true;
        if (arguments == null || hostUserId < 0 || virtualUserId < 0) return false;
        int userIndex;
        if (decision == Decision.LOCATION_ENABLED) {
            userIndex = arguments.length == 1 ? 0 : -1;
        } else {
            userIndex = arguments.length == 2 ? 1 : -1;
        }
        if (userIndex < 0) return true;
        if (!(arguments[userIndex] instanceof Integer)) return false;
        int requestedUser = (Integer) arguments[userIndex];
        return requestedUser == hostUserId || requestedUser == virtualUserId;
    }

    static boolean hasVirtualLocationBackend(boolean fakeLocationEnabled,
            boolean guestLocationPermission) {
        return fakeLocationEnabled && guestLocationPermission;
    }

    private static boolean matches(String returnType, String[] actual,
            String expectedReturnType, String... expectedParameters) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameters.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameters[index].equals(actual[index])) return false;
        }
        return true;
    }
}
