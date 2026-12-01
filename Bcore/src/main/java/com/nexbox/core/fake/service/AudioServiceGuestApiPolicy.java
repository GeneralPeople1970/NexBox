package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Collections;

final class AudioServiceGuestApiPolicy {
    enum Decision {
        NONE,
        LOCAL_EMPTY,
        LOCAL_DEFAULT,
        LOCAL_NOOP,
        READ_SYSTEM,
        REJECT,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private static final String AUDIO_SERVICE = "android.media.IAudioService";

    private AudioServiceGuestApiPolicy() {
    }

    static Decision classify(Method method) {
        if (method == null) return Decision.NONE;
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames(method));
    }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isSensitiveMethodName(methodName)) return Decision.NONE;
        if (!AUDIO_SERVICE.equals(declaringClass)) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        switch (methodName) {
            case "getActivePlaybackConfigurations":
            case "getActiveRecordingConfigurations":
                return matches(returnType, parameterTypes, "java.util.List")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "registerPlaybackCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.media.IPlaybackConfigDispatcher")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unregisterPlaybackCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.media.IPlaybackConfigDispatcher")
                        ? Decision.LOCAL_NOOP : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "registerRecordingCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.media.IRecordingConfigDispatcher")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unregisterRecordingCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.media.IRecordingConfigDispatcher")
                        ? Decision.LOCAL_NOOP : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setMicrophoneMute":
                return matches(returnType, parameterTypes, "void", "boolean",
                        "java.lang.String", "int", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setMode":
                return matches(returnType, parameterTypes, "void", "int",
                        "android.os.IBinder", "java.lang.String")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setSpeakerphoneOn":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "boolean", "android.content.AttributionSource")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setCommunicationDevice":
                return matches(returnType, parameterTypes, "boolean", "android.os.IBinder",
                        "android.media.AudioDeviceAttributes", "android.content.AttributionSource")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startBluetoothSco":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder", "int",
                        "android.content.AttributionSource")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startBluetoothScoVirtualCall":
            case "stopBluetoothSco":
                return matches(returnType, parameterTypes, "void", "android.os.IBinder",
                        "android.content.AttributionSource")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setBluetoothScoOn":
                return matches(returnType, parameterTypes, "void", "boolean")
                        ? Decision.REJECT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMode":
                return matches(returnType, parameterTypes, "int")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isMicrophoneMuted":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.READ_SYSTEM : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isSpeakerphoneOn":
            case "isBluetoothScoOn":
                return matches(returnType, parameterTypes, "boolean")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getCommunicationDevice":
                return matches(returnType, parameterTypes,
                        "android.media.AudioDeviceAttributes")
                        ? Decision.LOCAL_DEFAULT : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAvailableCommunicationDevices":
                return matches(returnType, parameterTypes, "java.util.List")
                        ? Decision.LOCAL_EMPTY : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static Object localResult(Method method) {
        if (method == null) throw new IllegalArgumentException("method is required");
        return localResult(method.getName(), method.getReturnType().getName());
    }

    static Object localResult(String methodName, String returnType) {
        if (("getActivePlaybackConfigurations".equals(methodName)
                || "getActiveRecordingConfigurations".equals(methodName)
                || "getAvailableCommunicationDevices".equals(methodName))
                && "java.util.List".equals(returnType)) {
            return Collections.emptyList();
        }
        if ("getMode".equals(methodName) && "int".equals(returnType)) {
            return android.media.AudioManager.MODE_NORMAL;
        }
        if (("isSpeakerphoneOn".equals(methodName) || "isBluetoothScoOn".equals(methodName))
                && "boolean".equals(returnType)) {
            return Boolean.FALSE;
        }
        if ("getCommunicationDevice".equals(methodName)
                && "android.media.AudioDeviceAttributes".equals(returnType)) {
            return null;
        }
        throw new IllegalArgumentException("No local audio result for " + methodName);
    }

    static String reason(String methodName, Decision decision) {
        if (decision == Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            return "unsupported_audio_state_signature";
        }
        if ("registerPlaybackCallback".equals(methodName)
                || "unregisterPlaybackCallback".equals(methodName)
                || "getActivePlaybackConfigurations".equals(methodName)) {
            return "guest_playback_config_backend_unavailable";
        }
        if ("registerRecordingCallback".equals(methodName)
                || "unregisterRecordingCallback".equals(methodName)
                || "getActiveRecordingConfigurations".equals(methodName)) {
            return "guest_recording_config_backend_unavailable";
        }
        if ("isMicrophoneMuted".equals(methodName) && decision == Decision.READ_SYSTEM) {
            return "public_microphone_mute_state_read_only";
        }
        if ("setMicrophoneMute".equals(methodName) || "isMicrophoneMuted".equals(methodName)) {
            return "guest_microphone_mute_state_not_virtualized";
        }
        if ("setMode".equals(methodName) || "getMode".equals(methodName)) {
            return "guest_audio_mode_not_virtualized";
        }
        return "guest_audio_route_backend_unavailable";
    }

    private static boolean isSensitiveMethodName(String methodName) {
        switch (methodName) {
            case "getActivePlaybackConfigurations":
            case "getActiveRecordingConfigurations":
            case "registerPlaybackCallback":
            case "unregisterPlaybackCallback":
            case "registerRecordingCallback":
            case "unregisterRecordingCallback":
            case "setMicrophoneMute":
            case "isMicrophoneMuted":
            case "setMode":
            case "getMode":
            case "setSpeakerphoneOn":
            case "isSpeakerphoneOn":
            case "setCommunicationDevice":
            case "getCommunicationDevice":
            case "getAvailableCommunicationDevices":
            case "startBluetoothSco":
            case "startBluetoothScoVirtualCall":
            case "stopBluetoothSco":
            case "setBluetoothScoOn":
            case "isBluetoothScoOn":
                return true;
            default:
                return isAudioStateMethodFamily(methodName);
        }
    }

    private static boolean isAudioStateMethodFamily(String methodName) {
        if (methodName == null) return false;
        return methodName.startsWith("getActivePlaybackConfiguration")
                || methodName.startsWith("registerPlaybackCallback")
                || methodName.startsWith("unregisterPlaybackCallback")
                || methodName.startsWith("getActiveRecordingConfiguration")
                || methodName.startsWith("registerRecordingCallback")
                || methodName.startsWith("unregisterRecordingCallback")
                || methodName.startsWith("setMicrophoneMute")
                || methodName.startsWith("isMicrophoneMuted")
                || methodName.startsWith("setMode")
                || methodName.startsWith("getMode")
                || methodName.startsWith("setSpeakerphoneOn")
                || methodName.startsWith("isSpeakerphoneOn")
                || methodName.startsWith("setCommunicationDevice")
                || methodName.startsWith("getCommunicationDevice")
                || methodName.startsWith("getAvailableCommunicationDevice")
                || methodName.startsWith("startBluetoothSco")
                || methodName.startsWith("stopBluetoothSco")
                || methodName.startsWith("setBluetoothSco")
                || methodName.startsWith("isBluetoothSco");
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) names[index] = types[index].getName();
        return names;
    }

    private static boolean matches(String actualReturnType, String[] actualParameterTypes,
            String returnType, String... parameterTypes) {
        if (!returnType.equals(actualReturnType) || actualParameterTypes == null
                || actualParameterTypes.length != parameterTypes.length) return false;
        for (int index = 0; index < actualParameterTypes.length; index++) {
            if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
        }
        return true;
    }
}
