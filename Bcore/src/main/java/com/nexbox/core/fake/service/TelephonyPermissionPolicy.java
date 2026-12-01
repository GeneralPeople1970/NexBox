package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class TelephonyPermissionPolicy {
    static final String READ_PHONE_STATE = "android.permission.READ_PHONE_STATE";
    static final String READ_BASIC_PHONE_STATE = "android.permission.READ_BASIC_PHONE_STATE";
    static final String READ_PHONE_NUMBERS = "android.permission.READ_PHONE_NUMBERS";
    static final String READ_SMS = "android.permission.READ_SMS";
    static final String ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE";
    static final String MODIFY_PHONE_STATE = "android.permission.MODIFY_PHONE_STATE";
    static final String READ_PRIVILEGED_PHONE_STATE = "android.permission.READ_PRIVILEGED_PHONE_STATE";
    static final String USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER =
            "android.permission.USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER";
    private static final Set<String> BASIC_PHONE_STATE_METHODS = setOf(
            "getDataNetworkType", "getDataNetworkTypeForSubscriber", "getVoiceNetworkTypeForSubscriber",
            "getDeviceSoftwareVersionForSlot");
    private static final Set<String> PHONE_STATE_METHODS = setOf(
            "getAllSubInfoList", "getActiveSubscriptionInfoList", "getAllSubInfoCount",
            "getActiveSubInfoCount", "getActiveSubscriptionInfo",
            "getActiveSubscriptionInfoForSimSlotIndex", "getAccessibleSubscriptionInfoList",
            "getOpportunisticSubscriptions", "getSubscriptionsInGroup", "getSubscriptionProperty",
            "isActiveSubscriptionId", "isSubscriptionAssociatedWithCallingUser",
            "getLine1AlphaTagForDisplay",
            "getLine1AlphaTag", "getLine1AlphaTagForSubscriber", "getServiceStateForSubscriber",
            "getServiceStateForSlot", "getNetworkTypeForSubscriber", "getCallStateForSubscription",
            "getDeviceSvn", "getDeviceSvnUsingSubId",
            "getGroupIdLevel1ForSubscriber", "getVoiceMailNumber",
            "getVoiceMailNumberForSubscriber", "getVoiceMailAlphaTag",
            "getVoiceMailAlphaTagForSubscriber");
    private static final Set<String> VIRTUAL_SIM_UNMODELED_READS = setOf(
            "getDeviceSoftwareVersionForSlot", "getDeviceSvn", "getDeviceSvnUsingSubId",
            "getGroupIdLevel1ForSubscriber", "getVoiceMailNumber",
            "getVoiceMailNumberForSubscriber", "getVoiceMailAlphaTag",
            "getVoiceMailAlphaTagForSubscriber");
    private static final Set<String> CARRIER_PRIVILEGE_OPERATIONS = setOf(
            "iccOpenLogicalChannel", "iccOpenLogicalChannelBySlot", "iccOpenLogicalChannelByPort",
            "iccCloseLogicalChannel", "iccCloseLogicalChannelBySlot", "iccCloseLogicalChannelByPort",
            "iccTransmitApduLogicalChannel", "iccTransmitApduLogicalChannelBySlot",
            "iccTransmitApduLogicalChannelByPort", "iccTransmitApduBasicChannel",
            "iccTransmitApduBasicChannelBySlot", "iccTransmitApduBasicChannelByPort",
            "iccExchangeSimIO", "sendEnvelopeWithStatus", "setLine1NumberForDisplay",
            "setLine1NumberForDisplayForSubscriber", "setOperatorBrandOverride",
            "setRoamingOverride", "setVoiceMailNumber", "setPreferredNetworkTypeToGlobal",
            "setPhoneNumber");

    enum SensitiveRead {
        NAI,
        GROUP_ID_LEVEL2,
        LEGACY_ISIM_IMPI,
        LEGACY_ISIM_IMPU,
        LEGACY_ISIM_DOMAIN,
        LEGACY_ISIM_IST,
        LEGACY_ISIM_PCSCF,
        IMS_PRIVATE_USER_IDENTITY,
        IMS_PUBLIC_USER_IDENTITIES,
        IMS_PCSCF_ADDRESSES,
        SIM_SERVICE_TABLE,
        ICC_SIM_CHALLENGE_RESPONSE,
        LEGACY_ISIM_CHALLENGE_RESPONSE,
        LEGACY_ICC_SIM_CHALLENGE_RESPONSE
    }

    enum SharedRadioStateRead {
        NONE,
        DATA_ACTIVITY,
        DATA_STATE,
        DATA_ENABLED,
        DATA_ENABLED_FOR_REASON,
        DATA_ROAMING_ENABLED,
        RADIO_ON,
        UNSUPPORTED
    }

    private TelephonyPermissionPolicy() { }

    static boolean isIdentifierMethod(String name) {
        switch (name) {
            case "getDeviceId": case "getDeviceIdWithFeature": case "getDeviceIdForPhone":
            case "getImeiForSlot": case "getImei": case "getImeiForSubscriber": case "getPrimaryImei":
            case "getSubscriberId": case "getSubscriberIdWithFeature":
            case "getSubscriberIdForSubscriber": case "getIccSerialNumber":
            case "getIccSerialNumberWithFeature": case "getIccSerialNumberForSubscriber":
            case "getSimSerialNumber":
                return true;
            default: return false;
        }
    }

    static Set<String> identifierDeclarationPermissions(String name) {
        if ("getAvailableSubscriptionInfoList".equals(name)
                || "getActiveSubscriptionInfoForIccId".equals(name)
                || "getActiveSubIdList".equals(name)
                || "getEnabledSubscriptionId".equals(name)
                || "isSubscriptionEnabled".equals(name)
                || "getPreferredDataSubscriptionId".equals(name)) {
            return Collections.singleton(READ_PRIVILEGED_PHONE_STATE);
        }
        if (isIdentifierMethod(name) || "getSubscriptionInfoListAssociatedWithUser".equals(name)) {
            return setOf(READ_PRIVILEGED_PHONE_STATE, USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER);
        }
        return Collections.emptySet();
    }

    static boolean isSubscriberIdentifierReadName(String method) {
        switch (method) {
            case "getSubscriberId": case "getSubscriberIdWithFeature":
            case "getSubscriberIdForSubscriber": case "getIccSerialNumber":
            case "getIccSerialNumberWithFeature": case "getIccSerialNumberForSubscriber":
            case "getSimSerialNumber":
                return true;
            default:
                return false;
        }
    }

    static boolean isSubscriberIdentifierReadSignature(Method method) {
        if (method == null || method.getReturnType() != String.class) return false;
        switch (method.getName()) {
            case "getSubscriberId": case "getIccSerialNumber":
                return types(method, "java.lang.String")
                        || types(method, "java.lang.String", "java.lang.String");
            case "getSubscriberIdWithFeature": case "getIccSerialNumberWithFeature":
                return types(method, "java.lang.String", "java.lang.String");
            case "getSubscriberIdForSubscriber": case "getIccSerialNumberForSubscriber":
                return types(method, "int", "java.lang.String")
                        || types(method, "int", "java.lang.String", "java.lang.String");
            case "getSimSerialNumber":
                return false;
            default:
                return false;
        }
    }

    static Set<String> forwardedPhoneStateDeclarationPermissions(String method, int sdk) {
        if (BASIC_PHONE_STATE_METHODS.contains(method)) {
            return phoneStateDeclarationPermissions(true, sdk);
        }
        if (PHONE_STATE_METHODS.contains(method)) {
            return phoneStateDeclarationPermissions(false, sdk);
        }
        return Collections.emptySet();
    }

    static boolean isVirtualSimUnmodeledRead(String method) {
        return VIRTUAL_SIM_UNMODELED_READS.contains(method);
    }

    static boolean isServiceStateForSlotSignature(Method method) {
        if (method == null) return false;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return isServiceStateForSlotSignature(method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(), names);
    }

    static boolean isServiceStateForSlotSignature(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return "com.android.internal.telephony.ITelephony".equals(declaringClass)
                && "getServiceStateForSlot".equals(methodName)
                && matches(returnType, parameterTypes, "android.telephony.ServiceState",
                        "int", "boolean", "boolean", "java.lang.String",
                        "java.lang.String");
    }

    static boolean hasServiceStateForSlotArguments(Object[] args, String guestPackage) {
        return args != null && args.length == 5
                && args[0] instanceof Integer
                && args[1] instanceof Boolean
                && args[2] instanceof Boolean
                && guestPackage != null && !guestPackage.isEmpty()
                && guestPackage.equals(args[3])
                && (args[4] == null || args[4] instanceof String);
    }

    static boolean isSupportedVirtualSimSlotIndex(int slotIndex) {
        return slotIndex >= 0 && slotIndex <= 1;
    }

    static boolean isVirtualCallStateQueryName(String methodName) {
        return "getCallStateForSubscription".equals(methodName);
    }

    static boolean supportsVirtualCallStateQuery(Method method) {
        return method != null && supportsVirtualCallStateQuery(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), Arrays.stream(method.getParameterTypes())
                        .map(Class::getName).toArray(String[]::new));
    }

    static boolean supportsVirtualCallStateQuery(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        return "com.android.internal.telephony.ITelephony".equals(declaringClass)
                && isVirtualCallStateQueryName(methodName)
                && matches(returnType, parameterTypes, "int", "int", "java.lang.String",
                        "java.lang.String");
    }

    static boolean hasVirtualCallStateQueryArguments(Object[] args, String guestPackage) {
        return args != null && args.length == 3
                && args[0] instanceof Integer
                && guestPackage != null && !guestPackage.isEmpty()
                && guestPackage.equals(args[1])
                && (args[2] == null || args[2] instanceof String);
    }

    static boolean isSharedRadioStateReadName(String methodName) {
        switch (methodName) {
            case "getDataActivityForSubId":
            case "getDataStateForSubId":
            case "isDataEnabled":
            case "isDataEnabledForReason":
            case "isDataRoamingEnabled":
            case "isRadioOnWithFeature":
                return true;
            default:
                return false;
        }
    }

    static SharedRadioStateRead sharedRadioStateRead(Method method) {
        if (method == null) return SharedRadioStateRead.NONE;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterNames[index] = parameterTypes[index].getName();
        }
        return sharedRadioStateRead(method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterNames);
    }

    static SharedRadioStateRead sharedRadioStateRead(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!isSharedRadioStateReadName(methodName)) return SharedRadioStateRead.NONE;
        if (!"com.android.internal.telephony.ITelephony".equals(declaringClass)) {
            return SharedRadioStateRead.UNSUPPORTED;
        }
        switch (methodName) {
            case "getDataActivityForSubId":
                return matches(returnType, parameterTypes, "int", "int")
                        ? SharedRadioStateRead.DATA_ACTIVITY : SharedRadioStateRead.UNSUPPORTED;
            case "getDataStateForSubId":
                return matches(returnType, parameterTypes, "int", "int")
                        ? SharedRadioStateRead.DATA_STATE : SharedRadioStateRead.UNSUPPORTED;
            case "isDataEnabled":
                return matches(returnType, parameterTypes, "boolean", "int")
                        ? SharedRadioStateRead.DATA_ENABLED : SharedRadioStateRead.UNSUPPORTED;
            case "isDataEnabledForReason":
                return matches(returnType, parameterTypes, "boolean", "int", "int")
                        ? SharedRadioStateRead.DATA_ENABLED_FOR_REASON
                        : SharedRadioStateRead.UNSUPPORTED;
            case "isDataRoamingEnabled":
                return matches(returnType, parameterTypes, "boolean", "int")
                        ? SharedRadioStateRead.DATA_ROAMING_ENABLED
                        : SharedRadioStateRead.UNSUPPORTED;
            case "isRadioOnWithFeature":
                return matches(returnType, parameterTypes, "boolean",
                        "java.lang.String", "java.lang.String")
                        ? SharedRadioStateRead.RADIO_ON : SharedRadioStateRead.UNSUPPORTED;
            default:
                return SharedRadioStateRead.UNSUPPORTED;
        }
    }

    static Set<String> sharedRadioStateReadPermissions(SharedRadioStateRead read) {
        switch (read) {
            case DATA_ENABLED:
                return setOf(ACCESS_NETWORK_STATE, READ_PHONE_STATE, READ_BASIC_PHONE_STATE,
                        READ_PRIVILEGED_PHONE_STATE, MODIFY_PHONE_STATE);
            case DATA_ENABLED_FOR_REASON:
                return setOf(ACCESS_NETWORK_STATE, READ_PHONE_STATE,
                        READ_BASIC_PHONE_STATE, MODIFY_PHONE_STATE);
            case DATA_ROAMING_ENABLED:
                return setOf(ACCESS_NETWORK_STATE, READ_PHONE_STATE, READ_BASIC_PHONE_STATE);
            case RADIO_ON:
                return setOf(READ_PHONE_STATE, READ_PRIVILEGED_PHONE_STATE);
            default:
                return Collections.emptySet();
        }
    }

    static boolean hasSharedRadioStateReadArguments(
            SharedRadioStateRead read, Object[] args, String guestPackage) {
        if (args == null) return false;
        switch (read) {
            case DATA_ACTIVITY:
            case DATA_STATE:
            case DATA_ENABLED:
            case DATA_ROAMING_ENABLED:
                return args.length == 1 && args[0] instanceof Integer;
            case DATA_ENABLED_FOR_REASON:
                return args.length == 2 && args[0] instanceof Integer
                        && args[1] instanceof Integer;
            case RADIO_ON:
                return args.length == 2 && guestPackage != null && !guestPackage.isEmpty()
                        && guestPackage.equals(args[0])
                        && (args[1] == null || args[1] instanceof String);
            default:
                return false;
        }
    }

    static boolean isCarrierPrivilegeQueryName(String method) {
        switch (method) {
            case "getCarrierPrivilegeStatus":
            case "getCarrierPrivilegeStatusForUid":
            case "checkCarrierPrivilegesForPackage":
            case "checkCarrierPrivilegesForPackageAnyPhone":
            case "getPackagesWithCarrierPrivileges":
            case "getPackagesWithCarrierPrivilegesForAllPhones":
                return true;
            default:
                return false;
        }
    }

    static boolean isCarrierPrivilegeOperationName(String method) {
        return CARRIER_PRIVILEGE_OPERATIONS.contains(method);
    }

    static boolean supportsVirtualCarrierPrivilegeQuery(
            String name, String returnType, String... parameterTypes) {
        switch (name) {
            case "getCarrierPrivilegeStatus":
                return matches(returnType, parameterTypes, "int", "int");
            case "getCarrierPrivilegeStatusForUid":
                return matches(returnType, parameterTypes, "int", "int", "int");
            case "checkCarrierPrivilegesForPackage":
                return matches(returnType, parameterTypes, "int", "int", "java.lang.String");
            case "checkCarrierPrivilegesForPackageAnyPhone":
                return matches(returnType, parameterTypes, "int", "java.lang.String");
            case "getPackagesWithCarrierPrivileges":
                return matches(returnType, parameterTypes, "java.util.List", "int");
            case "getPackagesWithCarrierPrivilegesForAllPhones":
                return matches(returnType, parameterTypes, "java.util.List");
            default:
                return false;
        }
    }

    static Object noCarrierPrivilegeResult(String returnType) {
        if ("int".equals(returnType)) return 0;
        if ("java.util.List".equals(returnType)) return Collections.emptyList();
        throw new IllegalArgumentException("Unsupported carrier-privilege result type");
    }

    static boolean isUiccCardsInfoSignature(Method method) {
        return method != null && "getUiccCardsInfo".equals(method.getName())
                && List.class.isAssignableFrom(method.getReturnType())
                && method.getParameterTypes().length == 1
                && method.getParameterTypes()[0] == String.class;
    }

    static boolean isUiccSlotsInfoSignature(Method method) {
        return method != null && "getUiccSlotsInfo".equals(method.getName())
                && method.getReturnType().getName().equals("[Landroid.telephony.UiccSlotInfo;")
                && method.getParameterTypes().length == 1
                && method.getParameterTypes()[0] == String.class;
    }

    static Set<String> uiccCardsInfoPermissions() {
        return setOf(READ_BASIC_PHONE_STATE, READ_PRIVILEGED_PHONE_STATE);
    }

    static Set<String> uiccSlotsInfoPermissions() {
        return Collections.singleton(READ_PRIVILEGED_PHONE_STATE);
    }

    static SensitiveRead sensitiveRead(java.lang.reflect.Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterNames[index] = parameterTypes[index].getName();
        }
        return sensitiveRead(method.getName(), method.getReturnType().getName(), parameterNames);
    }

    static SensitiveRead sensitiveRead(String name, String returnType, String... parameterTypes) {
        switch (name) {
            case "getNaiForSubscriber":
                if (matches(returnType, parameterTypes, "java.lang.String",
                        "int", "java.lang.String", "java.lang.String")
                        || matches(returnType, parameterTypes, "java.lang.String",
                                "int", "java.lang.String")) return SensitiveRead.NAI;
                return null;
            case "getGroupIdLevel2ForSubscriber":
                if (matches(returnType, parameterTypes, "java.lang.String",
                        "int", "java.lang.String", "java.lang.String")
                        || matches(returnType, parameterTypes, "java.lang.String",
                                "int", "java.lang.String")) return SensitiveRead.GROUP_ID_LEVEL2;
                return null;
            case "getIsimImpi":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? SensitiveRead.LEGACY_ISIM_IMPI : null;
            case "getIsimImpu":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;", "int")
                        ? SensitiveRead.LEGACY_ISIM_IMPU : null;
            case "getIsimDomain":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? SensitiveRead.LEGACY_ISIM_DOMAIN : null;
            case "getIsimIst":
                return matches(returnType, parameterTypes, "java.lang.String", "int")
                        ? SensitiveRead.LEGACY_ISIM_IST : null;
            case "getIsimPcscf":
                return matches(returnType, parameterTypes, "[Ljava.lang.String;", "int")
                        ? SensitiveRead.LEGACY_ISIM_PCSCF : null;
            case "getImsPrivateUserIdentity":
                return matches(returnType, parameterTypes, "java.lang.String",
                        "int", "java.lang.String", "java.lang.String")
                        ? SensitiveRead.IMS_PRIVATE_USER_IDENTITY : null;
            case "getImsPublicUserIdentities":
                if (matches(returnType, parameterTypes, "java.util.List",
                        "int", "java.lang.String")
                        || matches(returnType, parameterTypes, "java.util.List",
                                "int", "java.lang.String", "java.lang.String")) {
                    return SensitiveRead.IMS_PUBLIC_USER_IDENTITIES;
                }
                return null;
            case "getImsPcscfAddresses":
                if (matches(returnType, parameterTypes, "java.util.List",
                        "int", "java.lang.String")
                        || matches(returnType, parameterTypes, "java.util.List",
                                "int", "java.lang.String", "java.lang.String")) {
                    return SensitiveRead.IMS_PCSCF_ADDRESSES;
                }
                return null;
            case "getSimServiceTable":
                return matches(returnType, parameterTypes, "java.lang.String", "int", "int")
                        ? SensitiveRead.SIM_SERVICE_TABLE : null;
            case "getIccSimChallengeResponse":
                if (matches(returnType, parameterTypes, "java.lang.String",
                        "int", "int", "int", "java.lang.String", "java.lang.String",
                        "java.lang.String")) return SensitiveRead.ICC_SIM_CHALLENGE_RESPONSE;
                if (matches(returnType, parameterTypes, "java.lang.String",
                        "long", "int", "java.lang.String")) {
                    return SensitiveRead.LEGACY_ICC_SIM_CHALLENGE_RESPONSE;
                }
                return null;
            case "getIsimChallengeResponse":
                return matches(returnType, parameterTypes, "java.lang.String", "java.lang.String")
                        ? SensitiveRead.LEGACY_ISIM_CHALLENGE_RESPONSE : null;
            default:
                return null;
        }
    }

    static boolean isSensitiveReadName(String name) {
        switch (name) {
            case "getNai":
            case "getNaiForSubscriber":
            case "getGroupIdLevel2":
            case "getGroupIdLevel2ForSubscriber":
            case "getIsimImpi":
            case "getIsimImpu":
            case "getIsimDomain":
            case "getIsimIst":
            case "getIsimPcscf":
            case "getImsPrivateUserIdentity":
            case "getImsPublicUserIdentities":
            case "getImsPcscfAddresses":
            case "getSimServiceTable":
            case "getIccAuthentication":
            case "getIccSimChallengeResponse":
            case "getIsimChallengeResponse":
                return true;
            default:
                return false;
        }
    }

    static Set<String> sensitiveReadPermissions(SensitiveRead read) {
        switch (read) {
            case NAI:
                return setOf(USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER, READ_PRIVILEGED_PHONE_STATE);
            case GROUP_ID_LEVEL2:
            case LEGACY_ISIM_IMPI:
            case LEGACY_ISIM_IMPU:
            case LEGACY_ISIM_DOMAIN:
            case LEGACY_ISIM_IST:
            case LEGACY_ISIM_PCSCF:
            case IMS_PUBLIC_USER_IDENTITIES:
            case IMS_PCSCF_ADDRESSES:
            case SIM_SERVICE_TABLE:
                return Collections.singleton(READ_PRIVILEGED_PHONE_STATE);
            case IMS_PRIVATE_USER_IDENTITY:
            case ICC_SIM_CHALLENGE_RESPONSE:
                return Collections.singleton(USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER);
            case LEGACY_ISIM_CHALLENGE_RESPONSE:
            case LEGACY_ICC_SIM_CHALLENGE_RESPONSE:
                return Collections.singleton(READ_PRIVILEGED_PHONE_STATE);
            default:
                return Collections.emptySet();
        }
    }

    static Object syntheticSensitiveReadResult(SensitiveRead read) {
        switch (read) {
            case IMS_PUBLIC_USER_IDENTITIES:
            case IMS_PCSCF_ADDRESSES:
                return Collections.emptyList();
            default:
                return null;
        }
    }

    static boolean allowsBasicPhoneState(String method, int sdk) {
        return sdk >= 33 && BASIC_PHONE_STATE_METHODS.contains(method);
    }

    static Set<String> phoneNumberDeclarationPermissions(String method, int targetSdk) {
        if ("getPhoneNumber".equals(method)
                || "getPhoneNumberFromFirstAvailableSource".equals(method)
                || "getLastKnownPhoneNumberFromFirstAvailableSource".equals(method)) {
            return setOf(READ_PHONE_NUMBERS, READ_PRIVILEGED_PHONE_STATE);
        }
        if (targetSdk < 30) return setOf(READ_PHONE_NUMBERS, READ_SMS, READ_PHONE_STATE);
        return setOf(READ_PHONE_NUMBERS, READ_SMS);
    }

    static boolean isPhoneNumberReadName(String method) {
        switch (method) {
            case "getPhoneNumber": case "getPhoneNumberFromFirstAvailableSource":
            case "getLastKnownPhoneNumberFromFirstAvailableSource":
            case "getLine1Number": case "getLine1NumberForSubscriber":
            case "getLine1NumberForDisplay": case "getMsisdn":
            case "getMsisdnForSubscriber":
                return true;
            default:
                return false;
        }
    }

    static boolean isPhoneNumberReadSignature(Method method) {
        if (method == null || method.getReturnType() != String.class) return false;
        switch (method.getName()) {
            case "getPhoneNumber":
                return types(method, "int", "int", "java.lang.String", "java.lang.String");
            case "getPhoneNumberFromFirstAvailableSource":
            case "getLastKnownPhoneNumberFromFirstAvailableSource":
                return types(method, "int", "java.lang.String", "java.lang.String");
            case "getLine1Number": case "getMsisdn":
                return types(method, "java.lang.String")
                        || types(method, "java.lang.String", "java.lang.String");
            case "getLine1NumberForSubscriber": case "getLine1NumberForDisplay":
            case "getMsisdnForSubscriber":
                return types(method, "int", "java.lang.String")
                        || types(method, "int", "java.lang.String", "java.lang.String");
            default:
                return false;
        }
    }

    static Set<String> phoneStateDeclarationPermissions(boolean allowBasic, int sdk) {
        if (allowBasic && sdk >= 33) return setOf(READ_PHONE_STATE, READ_BASIC_PHONE_STATE);
        return Collections.singleton(READ_PHONE_STATE);
    }

    static Set<String> subscriptionIccIdPermissions(String method) {
        if ("getAvailableSubscriptionInfoList".equals(method)
                || "getActiveSubscriptionInfoForIccId".equals(method)) {
            return Collections.singleton(READ_PRIVILEGED_PHONE_STATE);
        }
        if ("getAllSubInfoList".equals(method)
                || "getActiveSubscriptionInfoList".equals(method)
                || "getActiveSubscriptionInfo".equals(method)
                || "getActiveSubscriptionInfoForSimSlotIndex".equals(method)) {
            return setOf(READ_PRIVILEGED_PHONE_STATE, USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER);
        }
        return identifierDeclarationPermissions(method);
    }

    private static Set<String> setOf(String... values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(values)));
    }

    private static boolean types(Method method, String... expected) {
        return Arrays.equals(Arrays.stream(method.getParameterTypes())
                .map(Class::getName).toArray(String[]::new), expected);
    }

    private static boolean matches(String actualReturn, String[] actualParameters,
            String expectedReturn, String... expectedParameters) {
        return expectedReturn.equals(actualReturn) && Arrays.equals(expectedParameters, actualParameters);
    }
}
