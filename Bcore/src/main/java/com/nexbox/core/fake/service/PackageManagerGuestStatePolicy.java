package com.nexbox.core.fake.service;

import android.os.RemoteException;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;

import java.lang.reflect.Method;

final class PackageManagerGuestStatePolicy {
    private static final String SERVICE = "android.content.pm.IPackageManager";

    enum Decision {
        ALLOW,
        LOCAL_FALSE,
        LOCAL_NULL,
        LOCAL_INSTALLED,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private PackageManagerGuestStatePolicy() {
    }

    static Decision classify(Method method) {
        if (method == null) return Decision.ALLOW;
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) {
            names[index] = types[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names);
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isManagedMethod(methodName)) return Decision.ALLOW;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "isPackageStoppedForUser":
            case "isPackageSuspendedForUser":
            case "isPackageQuarantinedForUser":
                return matches(returnType, parameterTypes, "boolean",
                        "java.lang.String", "int")
                        ? Decision.LOCAL_FALSE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSuspendedPackageAppExtras":
                return matches(returnType, parameterTypes, "android.os.Bundle",
                        "java.lang.String", "int")
                        ? Decision.LOCAL_NULL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getSuspendingPackage":
                return matches(returnType, parameterTypes, "java.lang.String",
                        "java.lang.String", "int")
                        ? Decision.LOCAL_NULL : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isPackageAvailable":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String", "int")
                        ? Decision.LOCAL_INSTALLED : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static Object localResult(Method method, Object[] arguments)
            throws RemoteException {
        if (method == null || arguments == null
                || arguments.length != method.getParameterTypes().length) {
            throw new SecurityException("Malformed guest package-state query");
        }
        AppConfig owner = BActivityThread.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || owner == null
                || owner.packageName == null || owner.packageName.isEmpty()) {
            throw new SecurityException("Bound guest package identity is required");
        }
        com.nexbox.core.core.system.user.BUserInfo current = VirtualUserQueries.current();
        if (current == null || current.id != owner.userId
                || current.createTime != owner.userGeneration) {
            throw new SecurityException("Guest package-state query has a stale user generation");
        }
        if (!(arguments[0] instanceof String)
                || !owner.packageName.equals(arguments[0])) {
            throw new SecurityException("Guest package-state query must target the current package");
        }
        if (arguments.length == 2
                && (!(arguments[1] instanceof Integer)
                || (Integer) arguments[1] != NexBoxCore.getHostUserId())) {
            throw new SecurityException("Guest package-state query cannot target another Android user");
        }
        if (method.getReturnType() == boolean.class) {
            return "isPackageAvailable".equals(method.getName());
        }
        if (method.getReturnType() == android.os.Bundle.class
                || method.getReturnType() == String.class) {
            return null;
        }
        throw new UnsupportedOperationException("Unsupported guest package-state result type");
    }

    static String reason(String methodName, Decision decision) {
        if (decision == Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            return "unsupported_package_lifecycle_state_signature";
        }
        return "guest_package_lifecycle_state_not_virtualized";
    }

    private static boolean isManagedMethod(String methodName) {
        switch (methodName) {
            case "isPackageStoppedForUser":
            case "isPackageSuspendedForUser":
            case "isPackageQuarantinedForUser":
            case "getSuspendedPackageAppExtras":
            case "getSuspendingPackage":
            case "isPackageAvailable":
                return true;
            default:
                return false;
        }
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType) || actualParameterTypes == null
                || actualParameterTypes.length != parameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actualParameterTypes.length; index++) {
            if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
