package com.nexbox.core.fake.service;

final class TelephonyCallbackBackendPolicy {
    private static final String ITelephony = "com.android.internal.telephony.ITelephony";
    private static final String INTEGER_CONSUMER =
            "com.android.internal.telephony.IIntegerConsumer";
    private static final String TRANSMISSION_CALLBACK =
            "android.telephony.satellite.ISatelliteTransmissionUpdateCallback";
    private static final String PROVISION_CALLBACK =
            "android.telephony.satellite.ISatelliteProvisionStateCallback";
    private static final String MODEM_CALLBACK =
            "android.telephony.satellite.ISatelliteModemStateCallback";
    private static final String DATAGRAM_CALLBACK =
            "android.telephony.satellite.ISatelliteDatagramCallback";
    private static final String SELECTED_SUBSCRIPTION_CALLBACK =
            "android.telephony.satellite.ISelectedNbIotSatelliteSubscriptionCallback";
    private static final String DISALLOWED_REASONS_CALLBACK =
            "android.telephony.satellite.ISatelliteDisallowedReasonsCallback";
    private static final String NTN_SIGNAL_CALLBACK =
            "android.telephony.satellite.INtnSignalStrengthCallback";
    private static final String CAPABILITIES_CALLBACK =
            "android.telephony.satellite.ISatelliteCapabilitiesCallback";
    private static final String SUPPORTED_STATE_CALLBACK =
            "android.telephony.satellite.ISatelliteSupportedStateCallback";
    private static final String COMMUNICATION_ACCESS_CALLBACK =
            "android.telephony.satellite.ISatelliteCommunicationAccessStateCallback";

    enum Decision {
        REGISTRATION_UNAVAILABLE,
        REMOVAL_LOCAL,
        SIGNATURE_UNSUPPORTED,
        NONE
    }

    private TelephonyCallbackBackendPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isCallbackMethod(methodName)) return Decision.NONE;
        if (!ITelephony.equals(declaringClass)) return Decision.SIGNATURE_UNSUPPORTED;
        switch (methodName) {
            case "startSatelliteTransmissionUpdates":
                return matches(returnType, parameterTypes, "void", INTEGER_CONSUMER,
                        TRANSMISSION_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "stopSatelliteTransmissionUpdates":
                return matches(returnType, parameterTypes, "void", INTEGER_CONSUMER,
                        TRANSMISSION_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForSatelliteProvisionStateChanged":
                return matches(returnType, parameterTypes, "int", PROVISION_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForSatelliteProvisionStateChanged":
                return matches(returnType, parameterTypes, "void", PROVISION_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForSatelliteModemStateChanged":
                return matches(returnType, parameterTypes, "int", MODEM_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForModemStateChanged":
                return matches(returnType, parameterTypes, "void", MODEM_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForIncomingDatagram":
                return matches(returnType, parameterTypes, "int", DATAGRAM_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForIncomingDatagram":
                return matches(returnType, parameterTypes, "void", DATAGRAM_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForSelectedNbIotSatelliteSubscriptionChanged":
                return matches(returnType, parameterTypes, "int", SELECTED_SUBSCRIPTION_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForSelectedNbIotSatelliteSubscriptionChanged":
                return matches(returnType, parameterTypes, "void", SELECTED_SUBSCRIPTION_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForSatelliteDisallowedReasonsChanged":
                return matches(returnType, parameterTypes, "void", DISALLOWED_REASONS_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForSatelliteDisallowedReasonsChanged":
                return matches(returnType, parameterTypes, "void", DISALLOWED_REASONS_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForNtnSignalStrengthChanged":
                return matches(returnType, parameterTypes, "void", NTN_SIGNAL_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForNtnSignalStrengthChanged":
                return matches(returnType, parameterTypes, "void", NTN_SIGNAL_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForCapabilitiesChanged":
                return matches(returnType, parameterTypes, "int", CAPABILITIES_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForCapabilitiesChanged":
                return matches(returnType, parameterTypes, "void", CAPABILITIES_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForSatelliteSupportedStateChanged":
                return matches(returnType, parameterTypes, "int", SUPPORTED_STATE_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForSatelliteSupportedStateChanged":
                return matches(returnType, parameterTypes, "void", SUPPORTED_STATE_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            case "registerForCommunicationAccessStateChanged":
                return matches(returnType, parameterTypes, "int", "int",
                        COMMUNICATION_ACCESS_CALLBACK)
                        ? Decision.REGISTRATION_UNAVAILABLE : Decision.SIGNATURE_UNSUPPORTED;
            case "unregisterForCommunicationAccessStateChanged":
                return matches(returnType, parameterTypes, "void", "int",
                        COMMUNICATION_ACCESS_CALLBACK)
                        ? Decision.REMOVAL_LOCAL : Decision.SIGNATURE_UNSUPPORTED;
            default:
                return Decision.SIGNATURE_UNSUPPORTED;
        }
    }

    static boolean isCallbackMethod(String methodName) {
        if (methodName == null) return false;
        switch (methodName) {
            case "startSatelliteTransmissionUpdates":
            case "stopSatelliteTransmissionUpdates":
            case "registerForSatelliteProvisionStateChanged":
            case "unregisterForSatelliteProvisionStateChanged":
            case "registerForSatelliteModemStateChanged":
            case "unregisterForModemStateChanged":
            case "registerForIncomingDatagram":
            case "unregisterForIncomingDatagram":
            case "registerForSelectedNbIotSatelliteSubscriptionChanged":
            case "unregisterForSelectedNbIotSatelliteSubscriptionChanged":
            case "registerForSatelliteDisallowedReasonsChanged":
            case "unregisterForSatelliteDisallowedReasonsChanged":
            case "registerForNtnSignalStrengthChanged":
            case "unregisterForNtnSignalStrengthChanged":
            case "registerForCapabilitiesChanged":
            case "unregisterForCapabilitiesChanged":
            case "registerForSatelliteSupportedStateChanged":
            case "unregisterForSatelliteSupportedStateChanged":
            case "registerForCommunicationAccessStateChanged":
            case "unregisterForCommunicationAccessStateChanged":
                return true;
            default:
                return false;
        }
    }

    private static boolean matches(String returnType, String[] actual, String expectedReturnType,
            String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
