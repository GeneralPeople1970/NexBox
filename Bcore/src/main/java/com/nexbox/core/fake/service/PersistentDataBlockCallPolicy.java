package com.nexbox.core.fake.service;

import java.util.Arrays;

final class PersistentDataBlockCallPolicy {
    enum GuestCall {
        SYNTHETIC,
        REJECT_MUTATION,
        REJECT_FRP,
        UNSUPPORTED
    }

    private PersistentDataBlockCallPolicy() { }

    static GuestCall classifyGuestCall(String method, String returnType, String... parameterTypes) {
        switch (method) {
            case "write":
                return matches(returnType, parameterTypes, "int", "[B")
                        ? GuestCall.SYNTHETIC : GuestCall.UNSUPPORTED;
            case "read":
                return matches(returnType, parameterTypes, "[B")
                        ? GuestCall.SYNTHETIC : GuestCall.UNSUPPORTED;
            case "getDataBlockSize":
                return matches(returnType, parameterTypes, "int")
                        ? GuestCall.SYNTHETIC : GuestCall.UNSUPPORTED;
            case "getMaximumDataBlockSize":
                return matches(returnType, parameterTypes, "long")
                        ? GuestCall.SYNTHETIC : GuestCall.UNSUPPORTED;
            case "getOemUnlockEnabled":
                return matches(returnType, parameterTypes, "boolean")
                        ? GuestCall.SYNTHETIC : GuestCall.UNSUPPORTED;
            case "wipe":
                return matches(returnType, parameterTypes, "void")
                        ? GuestCall.REJECT_MUTATION : GuestCall.UNSUPPORTED;
            case "setOemUnlockEnabled":
                return matches(returnType, parameterTypes, "void", "boolean")
                        ? GuestCall.REJECT_MUTATION : GuestCall.UNSUPPORTED;
            case "hasFrpCredentialHandle":
            case "isFactoryResetProtectionActive":
                return matches(returnType, parameterTypes, "boolean")
                        ? GuestCall.REJECT_FRP : GuestCall.UNSUPPORTED;
            case "getPersistentDataPackageName":
                return matches(returnType, parameterTypes, "java.lang.String")
                        ? GuestCall.REJECT_FRP : GuestCall.UNSUPPORTED;
            case "deactivateFactoryResetProtection":
            case "setFactoryResetProtectionSecret":
                return matches(returnType, parameterTypes, "boolean", "[B")
                        ? GuestCall.REJECT_FRP : GuestCall.UNSUPPORTED;
            default:
                return GuestCall.UNSUPPORTED;
        }
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
            String expectedReturnType, String... expectedParameters) {
        return expectedReturnType.equals(actualReturnType)
                && Arrays.equals(actualParameters, expectedParameters);
    }
}
