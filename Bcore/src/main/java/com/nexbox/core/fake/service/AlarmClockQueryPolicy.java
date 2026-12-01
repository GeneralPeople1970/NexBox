package com.nexbox.core.fake.service;

final class AlarmClockQueryPolicy {
    private static final String ALARM_MANAGER = "android.app.IAlarmManager";
    private static final String ALARM_CLOCK_INFO = "android.app.AlarmManager$AlarmClockInfo";

    enum Decision {
        NONE,
        EMPTY,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private AlarmClockQueryPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!"getNextAlarmClock".equals(methodName)) return Decision.NONE;
        if (ALARM_MANAGER.equals(declaringClass)
                && ALARM_CLOCK_INFO.equals(returnType)
                && parameterTypes != null
                && parameterTypes.length == 1
                && "int".equals(parameterTypes[0])) {
            return Decision.EMPTY;
        }
        return Decision.REJECT_UNSUPPORTED_SIGNATURE;
    }
}
