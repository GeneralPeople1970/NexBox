package com.nexbox.core.fake.service;

import java.util.Arrays;

final class VibratorCallPolicy {
    private static final String INT = "int";
    private static final String BOOL = "boolean";
    private static final String STRING = "java.lang.String";
    private static final String VIBRATION_ATTRIBUTES = "android.os.VibrationAttributes";
    private static final String COMBINED_VIBRATION = "android.os.CombinedVibration";
    private static final String STATE_LISTENER = "android.os.IVibratorStateListener";

    enum GuestCall {
        NONE,
        VIBRATE,
        ALWAYS_ON,
        VIBRATOR_STATE,
        CANCEL_VIBRATOR_STATE_LISTENER,
        CANCEL_VIBRATION,
        VENDOR_VIBRATION_SESSION,
        HAPTIC_GENERATOR_SESSION,
        UNSUPPORTED
    }

    private VibratorCallPolicy() { }

    static GuestCall classify(String method, String returnType, String... parameterTypes) {
        switch (method) {
            case "getVibratorIds":
                return matches(returnType, parameterTypes, "[I") ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "getVibratorInfo":
                return matches(returnType, parameterTypes, "android.os.VibratorInfo", INT)
                        ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "getCapabilities":
                return matches(returnType, parameterTypes, INT) ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "performHapticFeedback":
                return matches(returnType, parameterTypes, "void",
                        INT, INT, STRING, INT, INT, STRING, INT, INT)
                        ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "performHapticFeedbackForInputDevice":
                return matches(returnType, parameterTypes, "void",
                        INT, INT, STRING, INT, INT, INT, STRING, INT, INT)
                        ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "vibrate":
                return matches(returnType, parameterTypes, "void", INT, INT, STRING,
                        COMBINED_VIBRATION, VIBRATION_ATTRIBUTES, STRING, "android.os.IBinder")
                        ? GuestCall.VIBRATE : GuestCall.UNSUPPORTED;
            case "cancelVibrate":
                return matches(returnType, parameterTypes, "void", INT, "android.os.IBinder")
                        ? GuestCall.CANCEL_VIBRATION : GuestCall.UNSUPPORTED;
            case "setAlwaysOnEffect":
                return matches(returnType, parameterTypes, BOOL, INT, STRING, INT,
                        COMBINED_VIBRATION, VIBRATION_ATTRIBUTES)
                        ? GuestCall.ALWAYS_ON : GuestCall.UNSUPPORTED;
            case "isVibrating":
                return matches(returnType, parameterTypes, BOOL, INT)
                        ? GuestCall.VIBRATOR_STATE : GuestCall.UNSUPPORTED;
            case "registerVibratorStateListener":
                return matches(returnType, parameterTypes, BOOL, INT, STATE_LISTENER)
                        ? GuestCall.VIBRATOR_STATE : GuestCall.UNSUPPORTED;
            case "unregisterVibratorStateListener":
                return matches(returnType, parameterTypes, BOOL, INT, STATE_LISTENER)
                        ? GuestCall.CANCEL_VIBRATOR_STATE_LISTENER : GuestCall.UNSUPPORTED;
            case "startVendorVibrationSession":
                return matches(returnType, parameterTypes, "android.os.ICancellationSignal",
                        INT, INT, STRING, "[I", VIBRATION_ATTRIBUTES, STRING,
                        "android.os.vibrator.IVibrationSessionCallback")
                        ? GuestCall.VENDOR_VIBRATION_SESSION : GuestCall.UNSUPPORTED;
            case "startHapticGeneratorSession":
                return matches(returnType, parameterTypes, "void", INT,
                        "android.os.vibrator.HapticGeneratorSession$Config",
                        "android.os.vibrator.IHapticGeneratorSessionCallback")
                        ? GuestCall.HAPTIC_GENERATOR_SESSION : GuestCall.UNSUPPORTED;
            case "getInterfaceVersion":
                return matches(returnType, parameterTypes, INT) ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            case "getInterfaceHash":
                return matches(returnType, parameterTypes, STRING) ? GuestCall.NONE : GuestCall.UNSUPPORTED;
            default:
                return GuestCall.UNSUPPORTED;
        }
    }

    static String[] requiredPermissions(GuestCall call) {
        switch (call) {
            case VIBRATE:
            case CANCEL_VIBRATION:
                return new String[]{"android.permission.VIBRATE"};
            case ALWAYS_ON:
                return new String[]{"android.permission.VIBRATE_ALWAYS_ON"};
            case VIBRATOR_STATE:
                return new String[]{"android.permission.ACCESS_VIBRATOR_STATE"};
            case VENDOR_VIBRATION_SESSION:
                return new String[]{"android.permission.VIBRATE",
                        "android.permission.VIBRATE_VENDOR_EFFECTS",
                        "android.permission.START_VIBRATION_SESSIONS"};
            case HAPTIC_GENERATOR_SESSION:
                return new String[]{"android.permission.USE_VIBRATOR_HAPTIC_GENERATOR"};
            default:
                return null;
        }
    }

    static int localBinderIndex(GuestCall call) {
        switch (call) {
            case VIBRATE:
                return 6;
            case CANCEL_VIBRATION:
                return 1;
            case VIBRATOR_STATE:
            case CANCEL_VIBRATOR_STATE_LISTENER:
                return 1;
            case VENDOR_VIBRATION_SESSION:
                return 6;
            case HAPTIC_GENERATOR_SESSION:
                return 2;
            default:
                return -1;
        }
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
                                   String expectedReturnType, String... expectedParameters) {
        return actualReturnType != null && actualParameters != null
                && expectedReturnType.equals(actualReturnType)
                && Arrays.equals(actualParameters, expectedParameters);
    }
}
