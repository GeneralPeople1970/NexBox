package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class TelecomManagerGuestApiPolicy {
    private static final String TELECOM_MANAGER = "android.telecom.TelecomManager";
    private static final String PHONE_ACCOUNT_HANDLE = "android.telecom.PhoneAccountHandle";
    private static final String PHONE_ACCOUNT = "android.telecom.PhoneAccount";
    private static final String STRING = "java.lang.String";
    private static final String USER_HANDLE = "android.os.UserHandle";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String URI = "android.net.Uri";
    private static final String INTENT = "android.content.Intent";
    private static final String CALL_ATTRIBUTES = "android.telecom.CallAttributes";
    private static final String DURATION = "java.time.Duration";
    private static final String EXECUTOR = "java.util.concurrent.Executor";
    private static final String OUTCOME_RECEIVER = "android.os.OutcomeReceiver";
    private static final String CALL_CONTROL_CALLBACK = "android.telecom.CallControlCallback";
    private static final String CALL_EVENT_CALLBACK = "android.telecom.CallEventCallback";

    enum Decision {
        NONE,
        LOCAL_DEFAULT,
        REJECT_QUERY,
        REJECT_MUTATION,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private TelecomManagerGuestApiPolicy() { }

    static boolean isManagedName(String name) {
        switch (name) {
            case "getDefaultOutgoingPhoneAccount":
            case "getUserSelectedOutgoingPhoneAccount":
            case "getSimCallManager":
            case "getSimCallManagerForSubscription":
            case "getConnectionManager":
            case "getPhoneAccountsSupportingScheme":
            case "getCallCapablePhoneAccounts":
            case "getCallCapablePhoneAccountsAcrossProfiles":
            case "getSelfManagedPhoneAccounts":
            case "getOwnSelfManagedPhoneAccounts":
            case "getRegisteredPhoneAccounts":
            case "getPhoneAccountsForPackage":
            case "getPhoneAccount":
            case "getAllPhoneAccountsCount":
            case "getAllPhoneAccounts":
            case "getAllPhoneAccountHandles":
            case "getDefaultPhoneApp":
            case "getDefaultDialerPackage":
            case "getSystemDialerPackage":
            case "isVoiceMailNumber":
            case "getVoiceMailNumber":
            case "hasForegroundServiceDelegation":
            case "getLine1Number":
            case "isInCall":
            case "isInExternalCall":
            case "hasManageOngoingCallsPermission":
            case "isInManagedCall":
            case "getCallState":
            case "isRinging":
            case "isTtySupported":
            case "getCurrentTtyMode":
            case "isIncomingCallPermitted":
            case "isOutgoingCallPermitted":
            case "isInEmergencyCall":
            case "isInSelfManagedCall":
            case "getAdnUriForPhoneAccount":
            case "getCallConnectedIndicatorPreference":
            case "getVoipCallLogIntegrationStatus":
            case "isLocalVoicemailSupported":
            case "isLocalVoicemailEnabled":
            case "getLocalVoicemailTimeout":
            case "setUserSelectedOutgoingPhoneAccount":
            case "setDefaultDialer":
            case "registerPhoneAccount":
            case "unregisterPhoneAccount":
            case "clearPhoneAccounts":
            case "clearAccounts":
            case "clearAccountsForPackage":
            case "enablePhoneAccount":
            case "endCall":
            case "acceptRingingCall":
            case "silenceRinger":
            case "addNewIncomingCall":
            case "addNewIncomingConference":
            case "addNewUnknownCall":
            case "handleMmi":
            case "cancelMissedCallsNotification":
            case "showInCallScreen":
            case "placeCall":
            case "startConference":
            case "acceptHandover":
            case "addCall":
            case "handleCallIntent":
            case "setCallConnectedIndicatorPreference":
            case "setVoipCallLogIntegrationEnabled":
            case "enableLocalVoicemail":
            case "disableLocalVoicemail":
                return true;
            default:
                return false;
        }
    }

    static Decision classify(Method method) {
        if (method == null) return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return classify(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), names);
    }

    static Decision classify(String declaringClass, String name, String returnType,
            String... parameters) {
        if (!isManagedName(name)) return Decision.NONE;
        if (!TELECOM_MANAGER.equals(declaringClass) || parameters == null) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }

        if (isMutation(name)) {
            return supportsMutation(name, returnType, parameters)
                    ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        if (isKnownQuerySignature(name, returnType, parameters)) {
            return "getLocalVoicemailTimeout".equals(name)
                    ? Decision.REJECT_QUERY : Decision.LOCAL_DEFAULT;
        }
        return Decision.REJECT_UNSUPPORTED_SIGNATURE;
    }

    static Object localDefault(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class) return false;
        if (returnType == int.class) return 0;
        if (List.class.isAssignableFrom(returnType)) return Collections.emptyList();
        if (Map.class.isAssignableFrom(returnType)) return Collections.emptyMap();
        return null;
    }

    private static boolean isMutation(String name) {
        switch (name) {
            case "setUserSelectedOutgoingPhoneAccount":
            case "setDefaultDialer":
            case "registerPhoneAccount":
            case "unregisterPhoneAccount":
            case "clearPhoneAccounts":
            case "clearAccounts":
            case "clearAccountsForPackage":
            case "enablePhoneAccount":
            case "endCall":
            case "acceptRingingCall":
            case "silenceRinger":
            case "addNewIncomingCall":
            case "addNewIncomingConference":
            case "addNewUnknownCall":
            case "handleMmi":
            case "cancelMissedCallsNotification":
            case "showInCallScreen":
            case "placeCall":
            case "startConference":
            case "acceptHandover":
            case "addCall":
            case "handleCallIntent":
            case "setCallConnectedIndicatorPreference":
            case "setVoipCallLogIntegrationEnabled":
            case "enableLocalVoicemail":
            case "disableLocalVoicemail":
                return true;
            default:
                return false;
        }
    }

    private static boolean supportsMutation(String name, String result, String... parameters) {
        switch (name) {
            case "setUserSelectedOutgoingPhoneAccount":
            case "unregisterPhoneAccount":
                return matches(result, parameters, "void", PHONE_ACCOUNT_HANDLE);
            case "setDefaultDialer":
                return matches(result, parameters, "boolean", STRING);
            case "registerPhoneAccount":
                return matches(result, parameters, "void", PHONE_ACCOUNT);
            case "clearPhoneAccounts":
            case "clearAccounts":
            case "cancelMissedCallsNotification":
                return matches(result, parameters, "void");
            case "clearAccountsForPackage":
                return matches(result, parameters, "void", STRING);
            case "enablePhoneAccount":
                return matches(result, parameters, "void", PHONE_ACCOUNT_HANDLE, "boolean");
            case "endCall":
                return matches(result, parameters, "boolean");
            case "acceptRingingCall":
                return matches(result, parameters, "void")
                        || matches(result, parameters, "void", "int");
            case "silenceRinger":
            case "showInCallScreen":
                return matches(result, parameters, "void", "boolean")
                        || ("silenceRinger".equals(name)
                        && matches(result, parameters, "void"));
            case "addNewIncomingCall":
            case "addNewIncomingConference":
            case "addNewUnknownCall":
                return matches(result, parameters, "void", PHONE_ACCOUNT_HANDLE, BUNDLE);
            case "handleMmi":
                return matches(result, parameters, "boolean", STRING)
                        || matches(result, parameters, "boolean", STRING, PHONE_ACCOUNT_HANDLE);
            case "placeCall":
                return matches(result, parameters, "void", URI, BUNDLE);
            case "startConference":
                return matches(result, parameters, "void", "java.util.List", BUNDLE);
            case "acceptHandover":
                return matches(result, parameters, "void", URI, "int", PHONE_ACCOUNT_HANDLE);
            case "addCall":
                return matches(result, parameters, "void", CALL_ATTRIBUTES, EXECUTOR,
                        OUTCOME_RECEIVER, CALL_CONTROL_CALLBACK, CALL_EVENT_CALLBACK);
            case "handleCallIntent":
                return matches(result, parameters, "void", INTENT, STRING);
            case "setCallConnectedIndicatorPreference":
                return matches(result, parameters, "void", "int");
            case "setVoipCallLogIntegrationEnabled":
                return matches(result, parameters, "void", STRING, "boolean");
            case "enableLocalVoicemail":
                return matches(result, parameters, "void", PHONE_ACCOUNT_HANDLE, DURATION);
            case "disableLocalVoicemail":
                return matches(result, parameters, "void", PHONE_ACCOUNT_HANDLE);
            default:
                return false;
        }
    }

    private static boolean isKnownQuerySignature(String name, String result,
            String... parameters) {
        switch (name) {
            case "getDefaultOutgoingPhoneAccount":
                return matches(result, parameters, PHONE_ACCOUNT_HANDLE, STRING);
            case "getUserSelectedOutgoingPhoneAccount":
            case "getConnectionManager":
                return matches(result, parameters, PHONE_ACCOUNT_HANDLE);
            case "getSimCallManager":
                return matches(result, parameters, PHONE_ACCOUNT_HANDLE)
                        || matches(result, parameters, PHONE_ACCOUNT_HANDLE, "int");
            case "getSimCallManagerForSubscription":
                return matches(result, parameters, PHONE_ACCOUNT_HANDLE, "int");
            case "getPhoneAccountsSupportingScheme":
                return matches(result, parameters, "java.util.List", STRING);
            case "getCallCapablePhoneAccounts":
            case "getCallCapablePhoneAccountsAcrossProfiles":
                return matches(result, parameters, "java.util.List")
                        || matches(result, parameters, "java.util.List", "boolean");
            case "getSelfManagedPhoneAccounts":
            case "getOwnSelfManagedPhoneAccounts":
            case "getRegisteredPhoneAccounts":
            case "getPhoneAccountsForPackage":
            case "getAllPhoneAccounts":
            case "getAllPhoneAccountHandles":
                return matches(result, parameters, "java.util.List");
            case "getPhoneAccount":
                return matches(result, parameters, PHONE_ACCOUNT, PHONE_ACCOUNT_HANDLE);
            case "getAllPhoneAccountsCount":
                return matches(result, parameters, "int");
            case "getDefaultPhoneApp":
                return matches(result, parameters, "android.content.ComponentName");
            case "getDefaultDialerPackage":
                return matches(result, parameters, STRING)
                        || matches(result, parameters, STRING, USER_HANDLE);
            case "getSystemDialerPackage":
            case "getVoiceMailNumber":
            case "getLine1Number":
                return matches(result, parameters, STRING,
                        "getSystemDialerPackage".equals(name) ? new String[]{} :
                                new String[]{PHONE_ACCOUNT_HANDLE});
            case "isVoiceMailNumber":
                return matches(result, parameters, "boolean", PHONE_ACCOUNT_HANDLE, STRING);
            case "hasForegroundServiceDelegation":
                return matches(result, parameters, "boolean", PHONE_ACCOUNT_HANDLE);
            case "isInCall":
            case "isInExternalCall":
            case "hasManageOngoingCallsPermission":
            case "isInManagedCall":
            case "isRinging":
            case "isTtySupported":
            case "isInEmergencyCall":
            case "isLocalVoicemailSupported":
                return matches(result, parameters, "boolean");
            case "getCallState":
            case "getCurrentTtyMode":
            case "getCallConnectedIndicatorPreference":
                return matches(result, parameters, "int");
            case "isIncomingCallPermitted":
            case "isOutgoingCallPermitted":
            case "isLocalVoicemailEnabled":
                return matches(result, parameters, "boolean", PHONE_ACCOUNT_HANDLE);
            case "isInSelfManagedCall":
                return matches(result, parameters, "boolean", STRING, USER_HANDLE);
            case "getAdnUriForPhoneAccount":
                return matches(result, parameters, "android.net.Uri", PHONE_ACCOUNT_HANDLE);
            case "getVoipCallLogIntegrationStatus":
                return matches(result, parameters, "java.util.Map");
            case "getLocalVoicemailTimeout":
                return matches(result, parameters, DURATION, PHONE_ACCOUNT_HANDLE);
            default:
                return false;
        }
    }

    private static boolean matches(String result, String[] actual, String expectedResult,
            String... expectedParameters) {
        return expectedResult.equals(result) && actual != null
                && Arrays.equals(expectedParameters, actual);
    }
}
