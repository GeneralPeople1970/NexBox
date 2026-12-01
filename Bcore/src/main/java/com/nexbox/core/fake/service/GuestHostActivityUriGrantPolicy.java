package com.nexbox.core.fake.service;

import android.content.Intent;
import android.os.IBinder;
import android.os.Parcelable;

public final class GuestHostActivityUriGrantPolicy {
    private static final int URI_GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;

    private GuestHostActivityUriGrantPolicy() { }

    static int startActivityIntentIndex(String methodName, String returnType,
            String declaringClass, String... parameterTypes) {
        if (!"int".equals(returnType) || parameterTypes == null) return -1;
        if ("android.app.IActivityManager".equals(declaringClass)) {
            if ("startActivity".equals(methodName)
                    && matches(parameterTypes,
                            "android.app.IApplicationThread",
                            "java.lang.String",
                            "android.content.Intent",
                            "java.lang.String",
                            "android.os.IBinder",
                            "java.lang.String",
                            "int",
                            "int",
                            "android.app.ProfilerInfo",
                            "android.os.Bundle")) {
                return 2;
            }
            if ("startActivityWithFeature".equals(methodName)
                    && matches(parameterTypes,
                            "android.app.IApplicationThread",
                            "java.lang.String",
                            "java.lang.String",
                            "android.content.Intent",
                            "java.lang.String",
                            "android.os.IBinder",
                            "java.lang.String",
                            "int",
                            "int",
                            "android.app.ProfilerInfo",
                            "android.os.Bundle")) {
                return 3;
            }
        }
        if ("android.app.IActivityTaskManager".equals(declaringClass)
                && "startActivity".equals(methodName)
                && matches(parameterTypes,
                        "android.app.IApplicationThread",
                        "java.lang.String",
                        "java.lang.String",
                        "android.content.Intent",
                        "java.lang.String",
                        "android.os.IBinder",
                        "java.lang.String",
                        "int",
                        "int",
                        "android.app.ProfilerInfo",
                        "android.os.Bundle")) {
            return 3;
        }
        return -1;
    }

    static boolean supportsStartActivitiesSignature(String methodName, String returnType,
            String declaringClass, String... parameterTypes) {
        return "startActivities".equals(methodName)
                && "int".equals(returnType)
                && "android.app.IActivityTaskManager".equals(declaringClass)
                && matches(parameterTypes,
                        "android.app.IApplicationThread",
                        "java.lang.String",
                        "java.lang.String",
                        "[Landroid.content.Intent;",
                        "[Ljava.lang.String;",
                        "android.os.IBinder",
                        "android.os.Bundle",
                        "int");
    }

    static boolean argumentsMatchStartActivity(Object[] args, int intentIndex, Intent intent) {
        if (args == null || (intentIndex != 2 && intentIndex != 3)
                || args.length != intentIndex + 8 || args[intentIndex] != intent
                || !(args[intentIndex] instanceof Intent)
                || !(args[0] instanceof android.os.IInterface)
                || !(args[1] instanceof String)
                || !(args[intentIndex + 2] instanceof android.os.IBinder)
                && args[intentIndex + 2] != null
                || !(args[intentIndex + 3] instanceof String)
                && args[intentIndex + 3] != null
                || !(args[intentIndex + 4] instanceof Integer)
                || !(args[intentIndex + 5] instanceof Integer)
                || !(args[intentIndex + 6] instanceof android.os.Parcelable)
                && args[intentIndex + 6] != null
                || !(args[intentIndex + 7] instanceof android.os.Bundle)
                && args[intentIndex + 7] != null) {
            return false;
        }
        if (intentIndex == 3 && args[2] != null && !(args[2] instanceof String)) return false;
        return (args[intentIndex + 1] == null || args[intentIndex + 1] instanceof String);
    }

    static boolean argumentsMatchStartActivities(Object[] args, Intent[] intents) {
        return args != null && intents != null && args.length == 8 && args[3] == intents
                && args[4] instanceof String[]
                && ((String[]) args[4]).length == intents.length
                && args[7] instanceof Integer;
    }

    static int startActivitiesIntentIndex(String methodName, String returnType,
            String declaringClass, String... parameterTypes) {
        return supportsStartActivitiesSignature(methodName, returnType, declaringClass,
                parameterTypes) ? 3 : -1;
    }

    static boolean argumentsMatchStartActivities(Object[] args, int intentIndex,
            Intent[] intents) {
        return intentIndex == 3 && args != null && intents != null && args.length == 8
                && args[0] instanceof android.os.IInterface
                && args[1] instanceof String && (args[2] == null || args[2] instanceof String)
                && args[3] == intents
                && args[4] instanceof String[] && ((String[]) args[4]).length == intents.length
                && (args[5] == null || args[5] instanceof android.os.IBinder)
                && (args[6] == null || args[6] instanceof android.os.Bundle)
                && args[7] instanceof Integer;
    }

    static int pendingIntentCreationIntentIndex(String methodName, String returnType,
            String... parameterTypes) {
        if (!"android.content.IIntentSender".equals(returnType)) return -1;
        if ("getIntentSender".equals(methodName)
                && matches(parameterTypes,
                        "int", "java.lang.String", "android.os.IBinder", "java.lang.String", "int",
                        "[Landroid.content.Intent;", "[Ljava.lang.String;", "int", "android.os.Bundle", "int")) {
            return 5;
        }
        if ("getIntentSenderWithFeature".equals(methodName)
                && matches(parameterTypes,
                        "int", "java.lang.String", "java.lang.String", "android.os.IBinder",
                        "java.lang.String", "int", "[Landroid.content.Intent;", "[Ljava.lang.String;",
                        "int", "android.os.Bundle", "int")) {
            return 6;
        }
        return -1;
    }

    static boolean argumentsMatchPendingIntentCreation(Object[] args, int intentIndex) {
        if (args == null || intentIndex < 5 || args.length != intentIndex + 5
                || !(args[0] instanceof Integer) || !(args[1] instanceof String)
                || (args[intentIndex - 3] != null && !(args[intentIndex - 3] instanceof IBinder))
                || (args[intentIndex - 2] != null && !(args[intentIndex - 2] instanceof String))
                || !(args[intentIndex - 1] instanceof Integer)
                || !(args[intentIndex] instanceof Intent[])
                || !(args[intentIndex + 2] instanceof Integer)
                || !(args[intentIndex + 4] instanceof Integer)) {
            return false;
        }
        Intent[] intents = (Intent[]) args[intentIndex];
        if (intents.length == 0) return false;
        for (Intent intent : intents) {
            if (intent == null) return false;
        }
        Object resolvedTypes = args[intentIndex + 1];
        Object options = args[intentIndex + 3];
        return (resolvedTypes == null || resolvedTypes instanceof String[]
                    && ((String[]) resolvedTypes).length == intents.length)
                && (options == null || options instanceof android.os.Bundle);
    }

    static boolean supportsActivityIntentSenderSignature(String methodName, String returnType,
            String declaringClass, String... parameterTypes) {
        return "startActivityIntentSender".equals(methodName)
                && "int".equals(returnType)
                && "android.app.IActivityTaskManager".equals(declaringClass)
                && matches(parameterTypes,
                        "android.app.IApplicationThread",
                        "android.content.IIntentSender",
                        "android.os.IBinder",
                        "android.content.Intent",
                        "java.lang.String",
                        "android.os.IBinder",
                        "java.lang.String",
                        "int",
                        "int",
                        "int",
                        "android.os.Bundle");
    }

    static boolean supportsSendIntentSenderSignature(String methodName, String returnType,
            String declaringClass, String... parameterTypes) {
        return "sendIntentSender".equals(methodName)
                && "int".equals(returnType)
                && "android.app.IActivityManager".equals(declaringClass)
                && matches(parameterTypes,
                        "android.app.IApplicationThread",
                        "android.content.IIntentSender",
                        "android.os.IBinder",
                        "int",
                        "android.content.Intent",
                        "java.lang.String",
                        "android.content.IIntentReceiver",
                        "java.lang.String",
                        "android.os.Bundle");
    }

    static boolean hasActivityIntentSenderUriGrantFlags(Intent fillInIntent, int flagsMask,
            int flagsValues) {
        return fillInIntent != null && hasUriGrantFlags(fillInIntent)
                || hasUriGrantFlags(flagsMask & flagsValues);
    }

    static boolean hasActivityIntentSenderUriGrantFlags(Intent fillInIntent, int flagsMask,
            int flagsValues, boolean savedTargetHasUriGrantFlags) {
        return savedTargetHasUriGrantFlags
                || hasActivityIntentSenderUriGrantFlags(fillInIntent, flagsMask, flagsValues);
    }

    static boolean isCurrentVirtualActivityIntentSender(String classification, int senderType) {
        return "virtual".equals(classification) && senderType == 2;
    }

    static boolean rejectsCurrentVirtualActivityIntentSenderUriGrant(String classification,
            int senderType, Intent fillInIntent, int flagsMask, int flagsValues,
            boolean savedTargetHasUriGrantFlags) {
        return isCurrentVirtualActivityIntentSender(classification, senderType)
                && hasActivityIntentSenderUriGrantFlags(fillInIntent, flagsMask, flagsValues,
                savedTargetHasUriGrantFlags);
    }

    static boolean hasUriGrantFlagsInFillIn(Intent fillInIntent) {
        return fillInIntent != null && hasUriGrantFlags(fillInIntent);
    }

    static boolean argumentsMatchActivityIntentSender(Object[] args) {
        return args != null && args.length == 11
                && args[0] instanceof android.os.IInterface
                && args[1] instanceof android.os.IInterface
                && (args[2] == null || args[2] instanceof android.os.IBinder)
                && (args[3] == null || args[3] instanceof Intent)
                && (args[4] == null || args[4] instanceof String)
                && (args[5] == null || args[5] instanceof android.os.IBinder)
                && (args[6] == null || args[6] instanceof String)
                && args[7] instanceof Integer
                && args[8] instanceof Integer
                && args[9] instanceof Integer
                && (args[10] == null || args[10] instanceof android.os.Bundle);
    }

    static boolean argumentsMatchSendIntentSender(Object[] args) {
        return args != null && args.length == 9
                && args[0] instanceof android.os.IInterface
                && args[1] instanceof android.os.IInterface
                && (args[2] == null || args[2] instanceof android.os.IBinder)
                && args[3] instanceof Integer
                && (args[4] == null || args[4] instanceof Intent)
                && (args[5] == null || args[5] instanceof String)
                && (args[6] == null || args[6] instanceof android.os.IInterface)
                && (args[7] == null || args[7] instanceof String)
                && (args[8] == null || args[8] instanceof android.os.Bundle);
    }

    public static boolean hasUriGrantFlags(int flags) {
        return (flags & URI_GRANT_FLAGS) != 0;
    }

    public static boolean hasUriGrantFlags(Intent intent) {
        return intent == null || hasUriGrantFlags(intent.getFlags());
    }

    static boolean hasUriGrantFlags(Intent[] intents) {
        if (intents == null) return true;
        if (intents.length == 0) return false;
        for (Intent intent : intents) {
            if (hasUriGrantFlags(intent)) return true;
        }
        return false;
    }

    public static boolean hasUriGrantFlagsInPayload(Parcelable[] payload) {
        if (payload == null) return true;
        for (Parcelable item : payload) {
            if (!(item instanceof Intent) || hasUriGrantFlags((Intent) item)) return true;
        }
        return false;
    }

    public static boolean rejectsActivityPendingIntentUriGrant(int senderType, Parcelable[] payload) {
        return senderType == 2 && hasUriGrantFlagsInPayload(payload);
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
