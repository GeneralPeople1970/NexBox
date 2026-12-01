package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

/** Framework host binding precedes provider attachment and guest code execution. */
final class PackageManagerBootstrapPolicy {
    private PackageManagerBootstrapPolicy() { }

    static boolean allows(Method method, Object[] arguments, String hostPackage, int hostUserId,
            boolean guestProcess, boolean guestAttached, boolean mainThread, boolean selfCall) {
        if (method == null || !allowsIdentity(arguments, hostPackage, hostUserId,
                guestProcess, guestAttached, mainThread, selfCall)) return false;
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) names[index] = types[index].getName();
        if (!isHostApplicationQuery(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names)) return false;
        return types[1] == int.class ? arguments[1] instanceof Integer
                : arguments[1] instanceof Long;
    }

    static boolean allowsIdentity(Object[] arguments, String hostPackage, int hostUserId,
            boolean guestProcess, boolean guestAttached, boolean mainThread, boolean selfCall) {
        return guestProcess && !guestAttached && mainThread && selfCall
                && arguments != null && arguments.length == 3 && hostPackage != null
                && !hostPackage.isEmpty() && hostPackage.equals(arguments[0])
                && hostUserId >= 0 && arguments[2] instanceof Integer
                && (Integer) arguments[2] == hostUserId;
    }

    static boolean isHostApplicationQuery(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return "android.content.pm.IPackageManager".equals(declaringClass)
                && "getApplicationInfo".equals(methodName)
                && "android.content.pm.ApplicationInfo".equals(returnType)
                && parameterTypes != null && parameterTypes.length == 3
                && "java.lang.String".equals(parameterTypes[0])
                && ("int".equals(parameterTypes[1]) || "long".equals(parameterTypes[1]))
                && "int".equals(parameterTypes[2]);
    }
}
