package com.nexbox.core.fake.service;

final class ProviderAcquisitionSignaturePolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String CONTENT_PROVIDER_HOLDER = "android.app.ContentProviderHolder";
    private static final String APPLICATION_THREAD = "android.app.IApplicationThread";
    private static final String STRING = "java.lang.String";
    private static final String INT = "int";
    private static final String BOOLEAN = "boolean";

    private ProviderAcquisitionSignaturePolicy() { }

    static int authorityIndex(String declaringClass, String methodName, String returnType,
            String[] parameterTypes) {
        if (!ACTIVITY_MANAGER.equals(declaringClass)
                || !"getContentProvider".equals(methodName)
                || !CONTENT_PROVIDER_HOLDER.equals(returnType)
                || parameterTypes == null) return -1;
        int authorityIndex = parameterTypes.length == 4 ? 1 : parameterTypes.length == 5 ? 2 : -1;
        if (authorityIndex < 0
                || !APPLICATION_THREAD.equals(parameterTypes[0])
                || !STRING.equals(parameterTypes[authorityIndex])
                || !INT.equals(parameterTypes[authorityIndex + 1])
                || !BOOLEAN.equals(parameterTypes[authorityIndex + 2])
                || authorityIndex == 2 && !STRING.equals(parameterTypes[1])) {
            return -1;
        }
        return authorityIndex;
    }

    static boolean hasArguments(Class<?>[] parameterTypes, Object[] args, int authorityIndex) {
        if (parameterTypes == null || args == null || args.length != parameterTypes.length
                || authorityIndex < 0 || authorityIndex + 2 >= parameterTypes.length
                || parameterTypes.length != 4 && parameterTypes.length != 5) {
            return false;
        }
        if (args[0] == null || !parameterTypes[0].isInstance(args[0])
                || !(args[authorityIndex] instanceof String)
                || ((String) args[authorityIndex]).isEmpty()
                || !(args[authorityIndex + 1] instanceof Integer)
                || !(args[authorityIndex + 2] instanceof Boolean)) {
            return false;
        }
        return authorityIndex != 2 || args[1] instanceof String
                && !((String) args[1]).isEmpty();
    }

    static boolean rejectGuestUnknownSignature(int authorityIndex) {
        return authorityIndex < 0;
    }
}
