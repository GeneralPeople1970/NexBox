package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Arrays;

final class StorageStatsCallPolicy {
    private static final String STRING = "java.lang.String";

    private StorageStatsCallPolicy() { }

    static boolean isDeviceGlobalQuery(Method method) {
        if (method == null || !types(method, STRING, STRING)) return false;
        switch (method.getName()) {
            case "isQuotaSupported":
            case "isReservedSupported":
                return method.getReturnType() == boolean.class;
            case "getTotalBytes":
            case "getFreeBytes":
                return method.getReturnType() == long.class;
            default:
                return false;
        }
    }

    static Object[] mapDeviceGlobalQueryArguments(
            Method method, Object[] args, String guestPackage, String hostPackage) {
        if (!isDeviceGlobalQuery(method) || args == null || args.length != 2
                || !(args[0] instanceof String) || !(args[1] instanceof String)
                || guestPackage == null || guestPackage.isEmpty()
                || hostPackage == null || hostPackage.isEmpty()) {
            throw new IllegalArgumentException("Invalid device-global storage query");
        }
        String suppliedPackage = (String) args[1];
        if (!guestPackage.equals(suppliedPackage) && !hostPackage.equals(suppliedPackage)) {
            throw new SecurityException("Storage query package does not match the guest");
        }
        Object[] mapped = args.clone();
        mapped[1] = hostPackage;
        return mapped;
    }

    private static boolean types(Method method, String... expected) {
        return Arrays.equals(Arrays.stream(method.getParameterTypes())
                .map(Class::getName).toArray(String[]::new), expected);
    }
}
