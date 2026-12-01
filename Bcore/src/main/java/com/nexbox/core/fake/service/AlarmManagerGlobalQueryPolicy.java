package com.nexbox.core.fake.service;

final class AlarmManagerGlobalQueryPolicy {
    private static final String SERVICE = "android.app.IAlarmManager";

    enum Decision {
        ALLOW,
        REJECT,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private AlarmManagerGlobalQueryPolicy() {
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isGlobalQuery(methodName)) return Decision.ALLOW;
        if (!SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        if ("getNextWakeFromIdleTime".equals(methodName)
                && "long".equals(returnType) && parameterTypes != null
                && parameterTypes.length == 0) {
            return Decision.REJECT;
        }
        if ("getPrioritizedAlarmDelay".equals(methodName)
                && "long".equals(returnType) && parameterTypes != null
                && parameterTypes.length == 0) {
            return Decision.REJECT;
        }
        if ("hasScheduleExactAlarm".equals(methodName)
                && "boolean".equals(returnType) && parameterTypes != null
                && parameterTypes.length == 2
                && "java.lang.String".equals(parameterTypes[0])
                && "int".equals(parameterTypes[1])) {
            return Decision.REJECT;
        }
        return Decision.REJECT_UNSUPPORTED_SIGNATURE;
    }

    static String reason(Decision decision) {
        return decision == Decision.REJECT_UNSUPPORTED_SIGNATURE
                ? "unsupported_global_alarm_query_signature"
                : "guest_global_alarm_state_not_virtualized";
    }

    private static boolean isGlobalQuery(String methodName) {
        return "getNextWakeFromIdleTime".equals(methodName)
                || "getPrioritizedAlarmDelay".equals(methodName)
                || "hasScheduleExactAlarm".equals(methodName);
    }
}
