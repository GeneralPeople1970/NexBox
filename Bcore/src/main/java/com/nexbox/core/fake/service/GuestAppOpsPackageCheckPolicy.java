package com.nexbox.core.fake.service;

import java.util.Arrays;

final class GuestAppOpsPackageCheckPolicy {
    private static final String APP_OPS_SERVICE = "com.android.internal.app.IAppOpsService";

    private GuestAppOpsPackageCheckPolicy() {
    }

    static boolean isSupportedDescriptor(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return APP_OPS_SERVICE.equals(declaringClass)
                && "checkPackage".equals(methodName)
                && "int".equals(returnType)
                && Arrays.equals(new String[]{"int", "java.lang.String"}, parameterTypes);
    }

    static boolean isAllowedHostUidAlias(int requestedUid, int hostUid, boolean installed,
            boolean packageUidMatchesCurrentUser) {
        return requestedUid == hostUid
                && installed
                && packageUidMatchesCurrentUser;
    }

    static boolean packageUidMatchesVirtualUser(int packageUid, int packageAppId,
            int virtualFullUid) {
        return packageUid == packageAppId || packageUid == virtualFullUid;
    }
}
