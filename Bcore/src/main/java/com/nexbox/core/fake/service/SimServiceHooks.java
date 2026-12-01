package com.nexbox.core.fake.service;

import android.telephony.ServiceState;
import android.telephony.SubscriptionInfo;
import android.telephony.TelephonyManager;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.device.DeviceSpoofManager;
import com.nexbox.core.fake.device.SimProfile;

/** Shared read-only SIM view for ITelephony, IPhoneSubInfo and ISub. */
public final class SimServiceHooks {
    public static final Object UNHANDLED = new Object();
    private SimServiceHooks() {}

    public static Object handle(boolean subscriptionService, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && TelephonyPermissionPolicy.isCarrierPrivilegeQueryName(name)) {
            Class<?>[] parameterTypes = method.getParameterTypes();
            String[] parameterNames = new String[parameterTypes.length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterNames[index] = parameterTypes[index].getName();
            }
            if (!TelephonyPermissionPolicy.supportsVirtualCarrierPrivilegeQuery(
                    name, method.getReturnType().getName(), parameterNames)) {
                TelephonyCallIdentity.recordAccessDenied(method, "unsupported_virtual_carrier_signature");
                throw new UnsupportedOperationException(
                        "Unsupported virtual carrier-privilege signature: " + name);
            }
            return TelephonyPermissionPolicy.noCarrierPrivilegeResult(method.getReturnType().getName());
        }
        if (NexBoxCore.get().isGuestProcess()
                && TelephonyPermissionPolicy.isPhoneNumberReadName(name)) {
            if (!TelephonyPermissionPolicy.isPhoneNumberReadSignature(method)) {
                TelephonyCallIdentity.recordAccessDenied(method, "unsupported_phone_number_signature");
                throw new UnsupportedOperationException("Unsupported phone-number signature: " + name);
            }
            boolean virtualSimEnabled = DeviceSpoofManager.isCurrentProcessEnabled()
                    && DeviceSpoofManager.getCurrentProfile().simProfile.enabled;
            if (!virtualSimEnabled) {
                TelephonyCallIdentity.PhoneNumberAccess access =
                        TelephonyCallIdentity.phoneNumberAccess(method);
                if (access == TelephonyCallIdentity.PhoneNumberAccess.LEGACY_APP_OP_REVOKED) return null;
                if (access != TelephonyCallIdentity.PhoneNumberAccess.GRANTED) {
                    throw new SecurityException("Guest phone-number permission or host AppOps denied");
                }
            }
        }
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && DeviceSpoofManager.isCurrentProcessEnabled()) {
            SimProfile profile = DeviceSpoofManager.getCurrentProfile().simProfile;
            if (profile.enabled) {
                if ("getUiccCardsInfo".equals(name)) {
                    TelephonyCallIdentity.requireUiccCardsInfoAccess(method);
                    return Collections.emptyList();
                }
                if ("getUiccSlotsInfo".equals(name)) {
                    TelephonyCallIdentity.requireUiccSlotsInfoAccess(method);
                    return java.lang.reflect.Array.newInstance(
                            method.getReturnType().getComponentType(), 0);
                }
            }
        }
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && TelephonyPermissionPolicy.isSensitiveReadName(name)) {
            TelephonyPermissionPolicy.SensitiveRead contract =
                    TelephonyPermissionPolicy.sensitiveRead(method);
            if (contract == null) {
                TelephonyCallIdentity.recordAccessDenied(method, "unsupported_sensitive_signature");
                throw new UnsupportedOperationException("Unsupported sensitive telephony signature: "
                        + name);
            }
            if (!DeviceSpoofManager.isCurrentProcessEnabled()) return UNHANDLED;
            SimProfile simProfile = DeviceSpoofManager.getCurrentProfile().simProfile;
            if (!simProfile.enabled) return UNHANDLED;
            TelephonyCallIdentity.requireSensitiveReadAccess(method);
            return TelephonyPermissionPolicy.syntheticSensitiveReadResult(contract);
        }
        if (!DeviceSpoofManager.isCurrentProcessEnabled()) return UNHANDLED;
        SimProfile profile = DeviceSpoofManager.getCurrentProfile().simProfile;
        if (!profile.enabled) return UNHANDLED;
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && TelephonyPermissionPolicy.isSharedRadioStateReadName(name)) {
            TelephonyPermissionPolicy.SharedRadioStateRead read =
                    TelephonyPermissionPolicy.sharedRadioStateRead(method);
            if (read == TelephonyPermissionPolicy.SharedRadioStateRead.UNSUPPORTED) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "unsupported_virtual_sim_radio_state_signature");
                throw new UnsupportedOperationException(
                        "Unsupported virtual SIM radio-state signature");
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (!TelephonyPermissionPolicy.hasSharedRadioStateReadArguments(
                    read, args, guestPackage)) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "virtual_sim_radio_state_caller_or_arguments_invalid");
                throw new SecurityException(
                        "Radio-state query must use the current guest identity");
            }
            if (!TelephonyPermissionPolicy.sharedRadioStateReadPermissions(read).isEmpty()) {
                TelephonyCallIdentity.requireHostPermissionAccessAny(method,
                        TelephonyPermissionPolicy.sharedRadioStateReadPermissions(read));
            }
            TelephonyCallIdentity.recordAccessDenied(
                    method, "guest_virtual_sim_radio_state_backend_unavailable");
            throw new SecurityException(
                    "Guest virtual SIM radio state is unavailable");
        }
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && TelephonyPermissionPolicy.isVirtualCallStateQueryName(name)) {
            if (!TelephonyPermissionPolicy.supportsVirtualCallStateQuery(method)) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "unsupported_virtual_call_state_signature");
                throw new UnsupportedOperationException(
                        "Unsupported virtual SIM call-state signature");
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (!TelephonyPermissionPolicy.hasVirtualCallStateQueryArguments(
                    args, guestPackage)) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "virtual_call_state_caller_mismatch");
                throw new SecurityException(
                        "Call-state query must use the current guest package");
            }
            TelephonyCallIdentity.requirePhoneStateAccess(method, false);
            TelephonyCallIdentity.recordAccessDenied(
                    method, "guest_virtual_call_state_backend_unavailable");
            throw new SecurityException(
                    "Guest virtual SIM call state is unavailable");
        }
        if (!subscriptionService && NexBoxCore.get().isGuestProcess()
                && "getServiceStateForSlot".equals(name)) {
            if (!TelephonyPermissionPolicy.isServiceStateForSlotSignature(method)) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "unsupported_virtual_service_state_signature");
                throw new UnsupportedOperationException(
                        "Unsupported virtual SIM service-state signature");
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (!TelephonyPermissionPolicy.hasServiceStateForSlotArguments(args, guestPackage)) {
                TelephonyCallIdentity.recordAccessDenied(
                        method, "virtual_service_state_caller_mismatch");
                throw new SecurityException(
                        "Service-state query must use the current guest package");
            }
            TelephonyCallIdentity.requirePhoneStateAccess(method, false);
            TelephonyCallIdentity.requireHostPermissionAccess(
                    method, "android.permission.ACCESS_COARSE_LOCATION");
            int slotIndex = (Integer) args[0];
            if (!TelephonyPermissionPolicy.isSupportedVirtualSimSlotIndex(slotIndex)) {
                return null;
            }
            return serviceState(profile.cardForSlot(slotIndex));
        }
        if (!subscriptionService && TelephonyPermissionPolicy.isVirtualSimUnmodeledRead(name)) {
            TelephonyCallIdentity.requirePhoneStateAccess(method,
                    TelephonyPermissionPolicy.allowsBasicPhoneState(name, android.os.Build.VERSION.SDK_INT));
            if (method.getReturnType() != String.class) {
                throw new UnsupportedOperationException("Unsupported virtual SIM read signature: " + name);
            }
            return null;
        }
        if (subscriptionService) {
            switch (name) {
                case "getAllSubInfoList": case "getActiveSubscriptionInfoList":
                case "getAllSubInfoCount": case "getActiveSubInfoCount":
                case "getActiveSubscriptionInfo": case "getActiveSubscriptionInfoForSimSlotIndex":
                case "isActiveSubId": case "getSubscriptionProperty":
                    TelephonyCallIdentity.requirePhoneStateAccess(method, false);
                    break;
                case "getAvailableSubscriptionInfoList": case "getActiveSubIdList":
                case "getEnabledSubscriptionId": case "isSubscriptionEnabled":
                case "getPreferredDataSubscriptionId":
                case "getActiveSubscriptionInfoForIccId":
                    TelephonyCallIdentity.requireSyntheticIdentifierDeclaration(method);
                    break;
                case "getSubscriptionInfoListAssociatedWithUser":
                    TelephonyCallIdentity.requireHostPermissionAccess(method,
                            "android.permission.MANAGE_SUBSCRIPTION_USER_ASSOCIATION");
                    break;
                case "isSubscriptionAssociatedWithCallingUser":
                    TelephonyCallIdentity.requirePhoneStateAccess(method, false);
                    break;
                case "isSubscriptionAssociatedWithUser":
                    TelephonyCallIdentity.requireHostPermissionAccess(method,
                            "android.permission.MANAGE_SUBSCRIPTION_USER_ASSOCIATION");
                    break;
            }
        }
        int id = firstInt(args, Integer.MAX_VALUE);
        SimProfile.Card card = profile.cardForSubscription(id);
        if (subscriptionService) {
            if (name.startsWith("set") || name.startsWith("add") || name.startsWith("remove")
                    || name.startsWith("clear") || name.startsWith("create") || name.startsWith("restore")) {
                throw new SecurityException("Virtual SIM profiles are read-only; change them in NexBox settings");
            }
            switch (name) {
                case "getAllSubInfoList": case "getActiveSubscriptionInfoList":
                case "getAvailableSubscriptionInfoList": case "getSubscriptionInfoListAssociatedWithUser":
                    return subscriptions(profile, method);
                case "getAccessibleSubscriptionInfoList": case "getOpportunisticSubscriptions":
                case "getSubscriptionsInGroup": return Collections.emptyList();
                case "getAllSubInfoCount": case "getActiveSubInfoCount": return profile.cards.size();
                case "getActiveSubInfoCountMax": return 2;
                case "getActiveSubIdList": {
                    int[] ids = new int[profile.cards.size()];
                    for (int i = 0; i < ids.length; i++) ids[i] = profile.cards.get(i).subscriptionId;
                    return ids;
                }
                case "getDefaultSubId": case "getDefaultSubIdAsUser": case "getDefaultDataSubId":
                case "getActiveDataSubscriptionId": case "getPreferredDataSubscriptionId": return profile.defaultDataSubId;
                case "getDefaultVoiceSubId": case "getDefaultVoiceSubIdAsUser": return profile.defaultVoiceSubId;
                case "getDefaultSmsSubId": case "getDefaultSmsSubIdAsUser": return profile.defaultSmsSubId;
                case "getActiveSubscriptionInfo": return card == null ? null : subscriptionInfo(card, method);
                case "getActiveSubscriptionInfoForSimSlotIndex": {
                    SimProfile.Card slot = profile.cardForSlot(id);
                    return slot == null ? null : subscriptionInfo(slot, method);
                }
                case "getActiveSubscriptionInfoForIccId": {
                    String iccid = firstString(args);
                    for (SimProfile.Card item : profile.cards) if (item.iccid.equals(iccid)) return subscriptionInfo(item, method);
                    return null;
                }
                case "getSlotIndex": case "getSlotId": case "getPhoneId": return card == null ? -1 : card.slotIndex;
                case "getSubId": case "getSubscriptionId": case "getEnabledSubscriptionId": {
                    SimProfile.Card slot = profile.cardForSlot(id);
                    if (method.getReturnType() == int[].class) return slot == null ? new int[0] : new int[]{slot.subscriptionId};
                    return slot == null ? -1 : slot.subscriptionId;
                }
                case "isActiveSubId": case "isSubscriptionEnabled":
                    return card != null;
                case "isSubscriptionAssociatedWithCallingUser": case "isSubscriptionAssociatedWithUser":
                    return card != null;
                case "canDisablePhysicalSubscription": return false;
                case "getSimStateForSlotIndex": return simState(profile.cardForSlot(id));
                case "getPhoneNumber": case "getPhoneNumberFromFirstAvailableSource": {
                    TelephonyCallIdentity.PhoneNumberAccess access =
                            TelephonyCallIdentity.phoneNumberAccess(method);
                    if (access == TelephonyCallIdentity.PhoneNumberAccess.LEGACY_APP_OP_REVOKED) {
                        return null;
                    }
                    if (access != TelephonyCallIdentity.PhoneNumberAccess.GRANTED) {
                        throw new SecurityException("Host phone-number permission or AppOps denied");
                    }
                    return card == null ? "" : card.e164PhoneNumber();
                }
                case "getSubscriptionProperty": return subscriptionProperty(card, args);
            }
        }
        switch (name) {
            case "getSubscriberId": case "getSubscriberIdForSubscriber":
                TelephonyCallIdentity.requireSyntheticIdentifierDeclaration(method);
                return card == null ? null : card.imsi;
            case "getIccSerialNumber": case "getIccSerialNumberForSubscriber":
                TelephonyCallIdentity.requireSyntheticIdentifierDeclaration(method);
                return card == null ? null : card.iccid;
            case "getLine1Number": case "getLine1NumberForSubscriber": case "getLine1NumberForDisplay":
            case "getMsisdn": case "getMsisdnForSubscriber": {
                TelephonyCallIdentity.PhoneNumberAccess access = TelephonyCallIdentity.phoneNumberAccess(method);
                if (access == TelephonyCallIdentity.PhoneNumberAccess.LEGACY_APP_OP_REVOKED) return null;
                if (access != TelephonyCallIdentity.PhoneNumberAccess.GRANTED) {
                    throw new SecurityException("Host phone-number permission or AppOps denied");
                }
                return card == null || card.e164PhoneNumber().isEmpty() ? null : card.e164PhoneNumber();
            }
            case "getLine1AlphaTag": case "getLine1AlphaTagForSubscriber":
            case "getLine1AlphaTagForDisplay": {
                TelephonyCallIdentity.requirePhoneStateAccess(method, false);
                return card == null ? null : card.home.name;
            }
            case "getSimOperator": case "getSimOperatorNumeric": return card == null ? "" : card.home.numeric();
            case "getSimOperatorName": return card == null ? "" : card.home.name;
            case "getSimCountryIso": case "getSimCountryIsoForSubscriber": return card == null ? "" : card.home.countryIso;
            case "getNetworkOperator": case "getNetworkOperatorForSubscriber": return card == null ? "" : card.network.numeric();
            case "getNetworkOperatorName": return card == null ? "" : card.network.name;
            case "getNetworkCountryIsoForSubscriber": return card == null ? "" : card.network.countryIso;
            case "isNetworkRoaming": return card != null && card.roaming;
            case "getSimOperatorNumericForPhone": case "getSimCountryIsoForPhone":
            case "getNetworkCountryIsoForPhone": case "getNetworkCountryIso": {
                SimProfile.Card slot = profile.cardForSlot(id == Integer.MAX_VALUE ? 0 : id);
                if (slot == null) return "";
                if ("getSimOperatorNumericForPhone".equals(name)) return slot.home.numeric();
                return "getSimCountryIsoForPhone".equals(name) ? slot.home.countryIso : slot.network.countryIso;
            }
            case "hasIccCard": case "hasIccCardUsingSlotIndex": return profile.cardForSlot(id == Integer.MAX_VALUE ? 0 : id) != null;
            case "getSimStateForSlotIndex": case "getSimState": return simState(profile.cardForSlot(id == Integer.MAX_VALUE ? 0 : id));
            case "getSimApplicationStateForSlotIndex": return profile.cardForSlot(id) == null ? TelephonyManager.SIM_STATE_UNKNOWN : 10;
            case "getSimCardStateForSlotIndex": return profile.cardForSlot(id) == null ? TelephonyManager.SIM_STATE_ABSENT : 11;
            case "getActiveModemCount": case "getPhoneCount": return Math.max(1, profile.cards.size());
            case "getSimCarrierId": case "getSubscriptionCarrierId": return -1;
            case "getSimCarrierIdName": case "getSubscriptionCarrierName": return card == null ? null : card.home.name;
            case "getAllCellInfo": case "getNeighboringCellInfo": return Collections.emptyList();
            case "getCellLocation": return null;
            case "getNetworkTypeForSubscriber": case "getDataNetworkTypeForSubscriber":
            case "getVoiceNetworkTypeForSubscriber": {
                TelephonyCallIdentity.requirePhoneStateAccess(method, true);
                return TelephonyManager.NETWORK_TYPE_UNKNOWN;
            }
            case "getServiceStateForSubscriber": {
                TelephonyCallIdentity.requirePhoneStateAccess(method, false);
                return serviceState(card);
            }
            case "setLine1NumberForDisplay": throw new SecurityException("Set a virtual phone number in NexBox settings");
            default: return UNHANDLED;
        }
    }

    private static int simState(SimProfile.Card card) { return card == null ? TelephonyManager.SIM_STATE_ABSENT : TelephonyManager.SIM_STATE_READY; }
    private static int firstInt(Object[] args, int fallback) {
        if (args != null) for (Object arg : args) if (arg instanceof Integer) return (Integer) arg;
        return fallback;
    }
    private static String firstString(Object[] args) {
        if (args != null) for (Object arg : args) if (arg instanceof String) return (String) arg;
        return "";
    }
    private static List<SubscriptionInfo> subscriptions(SimProfile profile, Method method) throws Throwable {
        List<SubscriptionInfo> result = new ArrayList<>();
        boolean exposeIccId = TelephonyCallIdentity.hasSyntheticIdentifierDeclaration(method.getName());
        boolean exposePhoneNumber = TelephonyCallIdentity.hasPhoneNumberAccess(method);
        for (SimProfile.Card card : profile.cards) {
            result.add(SimSubscriptionInfo.create(card, exposeIccId, exposePhoneNumber));
        }
        return result;
    }

    private static SubscriptionInfo subscriptionInfo(SimProfile.Card card, Method method) throws Throwable {
        return SimSubscriptionInfo.create(card,
                TelephonyCallIdentity.hasSyntheticIdentifierDeclaration(method.getName()),
                TelephonyCallIdentity.hasPhoneNumberAccess(method));
    }

    private static String subscriptionProperty(SimProfile.Card card, Object[] args) {
        if (card == null) return null;
        switch (firstString(args)) {
            case "icc_id": case "number":
                throw new SecurityException("Sensitive subscription properties are not directly exposed");
            case "mcc": case "mcc_string": return card.home.mcc;
            case "mnc": case "mnc_string": return card.home.mnc;
            case "iso_country_code": return card.home.countryIso;
            case "carrier_name": case "display_name": return card.home.name;
            case "sim_id": return String.valueOf(card.slotIndex);
            case "data_roaming": return "0";
            default: return null;
        }
    }
    private static ServiceState serviceState(SimProfile.Card card) {
        ServiceState state = new ServiceState();
        // There is no modem registration behind a virtual SIM. Never claim an actual data link.
        try {
            ServiceState.class.getMethod("setStateOutOfService").invoke(state);
            if (card != null) {
                ServiceState.class.getMethod("setOperatorName", String.class, String.class, String.class)
                        .invoke(state, card.network.name, card.network.name, card.network.numeric());
                ServiceState.class.getMethod("setRoaming", boolean.class).invoke(state, card.roaming);
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("Unable to create virtual service state", e); }
        return state;
    }
}
