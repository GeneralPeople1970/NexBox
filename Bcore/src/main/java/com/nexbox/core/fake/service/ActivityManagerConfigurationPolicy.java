package com.nexbox.core.fake.service;

final class ActivityManagerConfigurationPolicy {
    private static final String ACTIVITY_MANAGER = "android.app.IActivityManager";
    private static final String ACTIVITY_TASK_MANAGER = "android.app.IActivityTaskManager";
    private static final String CONFIGURATION = "android.content.res.Configuration";

    private ActivityManagerConfigurationPolicy() { }

    static boolean isConfigurationUpdate(String methodName) {
        return "updateConfiguration".equals(methodName);
    }

    static boolean supportsGlobalUpdateSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return isSupportedInterface(declaringClass)
                && isConfigurationUpdate(methodName)
                && "boolean".equals(returnType)
                && parameterTypes != null
                && parameterTypes.length == 1
                && CONFIGURATION.equals(parameterTypes[0]);
    }

    static boolean hasArguments(Class<?>[] parameterTypes, Object[] args) {
        return parameterTypes != null && parameterTypes.length == 1
                && parameterTypes[0].getName().equals(CONFIGURATION)
                && args != null && args.length == 1
                && (args[0] == null || parameterTypes[0].isInstance(args[0]));
    }

    private static boolean isSupportedInterface(String declaringClass) {
        return ACTIVITY_MANAGER.equals(declaringClass)
                || ACTIVITY_TASK_MANAGER.equals(declaringClass);
    }
}
