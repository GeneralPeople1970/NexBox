package com.nexbox.core.fake.service;

import android.app.ActivityManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.IBinder;
import android.os.IInterface;

final class ActivityTaskMutationPolicy {
    private static final String ACTIVITY_TASK_MANAGER = "android.app.IActivityTaskManager";
    private static final String APPLICATION_THREAD = "android.app.IApplicationThread";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String TASK_DESCRIPTION =
            "android.app.ActivityManager$TaskDescription";

    private ActivityTaskMutationPolicy() { }

    static boolean isHostTaskMutation(String methodName) {
        return "addAppTask".equals(methodName) || "moveTaskToFront".equals(methodName);
    }

    static boolean supportsHostTaskMutationSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return supportsMoveTaskToFrontSignature(declaringClass, methodName, returnType,
                parameterTypes)
                || supportsAddAppTaskSignature(declaringClass, methodName, returnType,
                parameterTypes);
    }

    static boolean hasHostTaskMutationArguments(String methodName, Class<?>[] parameterTypes,
            Object[] args) {
        if ("moveTaskToFront".equals(methodName)) {
            return hasMoveTaskToFrontArguments(parameterTypes, args);
        }
        if ("addAppTask".equals(methodName)) {
            return hasAddAppTaskArguments(parameterTypes, args);
        }
        return false;
    }

    static boolean supportsMoveTaskToFrontSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_TASK_MANAGER.equals(declaringClass)
                && isHostTaskMutation(methodName)
                && "void".equals(returnType)
                && matches(parameterTypes, APPLICATION_THREAD, "java.lang.String", "int", "int",
                BUNDLE);
    }

    static boolean supportsAddAppTaskSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return ACTIVITY_TASK_MANAGER.equals(declaringClass)
                && "addAppTask".equals(methodName)
                && "int".equals(returnType)
                && matches(parameterTypes, "android.os.IBinder", "android.content.Intent",
                TASK_DESCRIPTION, "android.graphics.Bitmap");
    }

    static boolean hasMoveTaskToFrontArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || parameterTypes.length != 5
                || args == null || args.length != 5) {
            return false;
        }
        if (!String.class.equals(parameterTypes[1])
                || parameterTypes[2] != int.class
                || parameterTypes[3] != int.class
                || !BUNDLE.equals(parameterTypes[4].getName())) {
            return false;
        }
        return args[0] instanceof IInterface
                && args[1] instanceof String
                && args[2] instanceof Integer
                && args[3] instanceof Integer
                && (args[4] == null || parameterTypes[4].isInstance(args[4]));
    }

    static boolean hasAddAppTaskArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || parameterTypes.length != 4
                || args == null || args.length != 4
                || parameterTypes[0] != IBinder.class
                || parameterTypes[1] != Intent.class
                || !TASK_DESCRIPTION.equals(parameterTypes[2].getName())
                || parameterTypes[3] != Bitmap.class) {
            return false;
        }
        return args[0] instanceof IBinder
                && args[1] instanceof Intent
                && (args[2] == null || parameterTypes[2].isInstance(args[2]))
                && parameterTypes[3].isInstance(args[3]);
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
