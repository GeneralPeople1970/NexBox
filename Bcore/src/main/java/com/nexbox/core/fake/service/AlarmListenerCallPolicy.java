package com.nexbox.core.fake.service;

import java.util.Arrays;

final class AlarmListenerCallPolicy {
    enum Decision {
        ALLOW,
        REJECT_REMOTE_LISTENER,
        REJECT_UNSUPPORTED_LISTENER_SIGNATURE
    }

    private static final String PENDING_INTENT = "android.app.PendingIntent";
    private static final String LISTENER = "android.app.IAlarmListener";
    private static final String[] SET_LISTENER = {
            "java.lang.String",
            "int",
            "long",
            "long",
            "long",
            "int",
            PENDING_INTENT,
            LISTENER,
            "java.lang.String",
            "android.os.WorkSource",
            "android.app.AlarmManager$AlarmClockInfo"
    };
    private static final String[] REMOVE_LISTENER = {PENDING_INTENT, LISTENER};

    private AlarmListenerCallPolicy() { }

    static Decision evaluate(String method, String[] parameterTypes, Object[] args,
            boolean listenerIsLocal) {
        int listenerIndex = listenerIndex(method, parameterTypes);
        if (listenerIndex < 0 && hasListenerParameter(parameterTypes)) {
            return Decision.REJECT_UNSUPPORTED_LISTENER_SIGNATURE;
        }
        if (listenerIndex < 0) {
            return Decision.ALLOW;
        }

        if (args == null || args.length != parameterTypes.length) {
            return Decision.REJECT_UNSUPPORTED_LISTENER_SIGNATURE;
        }
        if (args[listenerIndex] == null || listenerIsLocal) return Decision.ALLOW;
        return Decision.REJECT_REMOTE_LISTENER;
    }

    static int listenerIndex(String method, String[] parameterTypes) {
        if ("set".equals(method) && Arrays.equals(parameterTypes, SET_LISTENER)) return 7;
        if ("remove".equals(method) && Arrays.equals(parameterTypes, REMOVE_LISTENER)) return 1;
        return -1;
    }

    private static boolean hasListenerParameter(String[] parameterTypes) {
        if (parameterTypes == null) return false;
        for (String parameterType : parameterTypes) {
            if (LISTENER.equals(parameterType)) return true;
        }
        return false;
    }
}
