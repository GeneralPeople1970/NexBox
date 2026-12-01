package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

import com.nexbox.core.core.system.user.BUserHandle;

final class LegacyPackagePermissionRationalePolicy {
    private static final String STRING = "java.lang.String";

    private LegacyPackagePermissionRationalePolicy() { }

    static boolean isSupportedSignature(Method method) {
        if (method == null || !"shouldShowRequestPermissionRationale".equals(method.getName())
                || method.getReturnType() != boolean.class) {
            return false;
        }
        Class<?>[] parameters = method.getParameterTypes();
        return parameters.length == 3 && STRING.equals(parameters[0].getName())
                && STRING.equals(parameters[1].getName()) && parameters[2] == int.class;
    }

    static Object[] mapArguments(Method method, Object[] args, String guestPackage, String hostPackage,
            int guestUserId, int hostUserId) {
        if (!isSupportedSignature(method) || args == null || args.length != 3
                || !(args[0] instanceof String) || !(args[1] instanceof String)
                || !(args[2] instanceof Integer) || guestPackage == null || guestPackage.isEmpty()
                || hostPackage == null || hostPackage.isEmpty() || guestUserId < 0 || hostUserId < 0) {
            throw new IllegalArgumentException("Invalid legacy permission rationale query");
        }
        if (!guestPackage.equals(args[1])) {
            throw new SecurityException("Permission rationale query package does not match the guest");
        }
        int requestedUserId = (Integer) args[2];
        if (requestedUserId != guestUserId && requestedUserId != hostUserId
                && requestedUserId != BUserHandle.USER_CURRENT) {
            throw new SecurityException("Cross-user permission rationale query denied");
        }
        Object[] mapped = args.clone();
        mapped[1] = hostPackage;
        mapped[2] = hostUserId;
        return mapped;
    }
}
