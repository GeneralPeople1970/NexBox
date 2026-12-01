package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Process;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.SystemCallIdentity;
import android.os.IBinder;
import android.os.IInterface;
import android.telephony.TelephonyManager;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Fixed caller slots from Android 12 through 17 ITelephony contracts, never string-value guessing. */
final class TelephonyCallIdentity {
    private static final class Layout {
        final int caller;
        final int feature;
        Layout(int caller, int feature) { this.caller = caller; this.feature = feature; }
    }
    private static final Layout UNKNOWN = new Layout(-2, -1);
    private static final Map<String, Layout> CONTRACTS = new HashMap<>();
    private static final ConcurrentHashMap<Method, Layout> METHODS = new ConcurrentHashMap<>();
    private static final Set<String> LOGGED_DENIALS = ConcurrentHashMap.newKeySet();
    private static volatile Object sTargetSdkConfiguration;
    private static volatile int sGuestTargetSdk = -1;

    static {
        add("dial(java.lang.String)", -1, -1);
        add("call(java.lang.String,java.lang.String)", 0, -1);
        add("isRadioOn(java.lang.String)", 0, -1);
        add("isRadioOnWithFeature(java.lang.String,java.lang.String)", 0, 1);
        add("isRadioOnForSubscriber(int,java.lang.String)", 1, -1);
        add("isRadioOnForSubscriberWithFeature(int,java.lang.String,java.lang.String)", 1, 2);
        add("setCallComposerStatus(int,int)", -1, -1);
        add("getCallComposerStatus(int)", -1, -1);
        add("supplyPinForSubscriber(int,java.lang.String)", -1, -1);
        add("supplyPukForSubscriber(int,java.lang.String,java.lang.String)", -1, -1);
        add("supplyPinReportResultForSubscriber(int,java.lang.String)", -1, -1);
        add("supplyPukReportResultForSubscriber(int,java.lang.String,java.lang.String)", -1, -1);
        add("handlePinMmi(java.lang.String)", -1, -1);
        add("handleUssdRequest(int,java.lang.String,android.os.ResultReceiver)", -1, -1);
        add("handlePinMmiForSubscriber(int,java.lang.String)", -1, -1);
        add("toggleRadioOnOff()", -1, -1);
        add("toggleRadioOnOffForSubscriber(int)", -1, -1);
        add("setRadio(boolean)", -1, -1);
        add("setRadioForSubscriber(int,boolean)", -1, -1);
        add("setRadioPower(boolean)", -1, -1);
        add("updateServiceLocation()", -1, -1);
        add("updateServiceLocationWithPackageName(java.lang.String)", 0, -1);
        add("enableLocationUpdates()", -1, -1);
        add("disableLocationUpdates()", -1, -1);
        add("enableDataConnectivity()", -1, -1);
        add("disableDataConnectivity()", -1, -1);
        add("isDataConnectivityPossible(int)", -1, -1);
        add("getCellLocation(java.lang.String,java.lang.String)", 0, 1);
        add("getNetworkCountryIsoForPhone(int)", -1, -1);
        add("getNeighboringCellInfo(java.lang.String,java.lang.String)", 0, 1);
        add("getCallState()", -1, -1);
        add("getCallStateForSubscription(int,java.lang.String,java.lang.String)", 1, 2);
        add("getNaiForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getNaiForSubscriber(int,java.lang.String)", 1, -1);
        add("getGroupIdLevel2ForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getGroupIdLevel2ForSubscriber(int,java.lang.String)", 1, -1);
        add("getImsPrivateUserIdentity(int,java.lang.String,java.lang.String)", 1, 2);
        add("getImsPublicUserIdentities(int,java.lang.String)", 1, -1);
        add("getImsPublicUserIdentities(int,java.lang.String,java.lang.String)", 1, 2);
        add("getImsPcscfAddresses(int,java.lang.String)", 1, -1);
        add("getImsPcscfAddresses(int,java.lang.String,java.lang.String)", 1, 2);
        add("getIccSimChallengeResponse(int,int,int,java.lang.String,java.lang.String,java.lang.String)", 4, 5);
        add("getDataActivity()", -1, -1);
        add("getDataActivityForSubId(int)", -1, -1);
        add("getDataState()", -1, -1);
        add("getDataStateForSubId(int)", -1, -1);
        add("getActivePhoneType()", -1, -1);
        add("getActivePhoneTypeForSlot(int)", -1, -1);
        add("getCdmaEriIconIndex(java.lang.String,java.lang.String)", 0, 1);
        add("getCdmaEriIconIndexForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getCdmaEriIconMode(java.lang.String,java.lang.String)", 0, 1);
        add("getCdmaEriIconModeForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getCdmaEriText(java.lang.String,java.lang.String)", 0, 1);
        add("getCdmaEriTextForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("needsOtaServiceProvisioning()", -1, -1);
        add("setVoiceMailNumber(int,java.lang.String,java.lang.String)", -1, -1);
        add("setVoiceActivationState(int,int)", -1, -1);
        add("setDataActivationState(int,int)", -1, -1);
        add("getVoiceActivationState(int,java.lang.String)", 1, -1);
        add("getDataActivationState(int,java.lang.String)", 1, -1);
        add("getVoiceMessageCountForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("isConcurrentVoiceAndDataAllowed(int)", -1, -1);
        add("getVisualVoicemailSettings(java.lang.String,int)", 0, -1);
        add("getVisualVoicemailPackageName(java.lang.String,java.lang.String,int)", 0, 1);
        add("enableVisualVoicemailSmsFilter(java.lang.String,int,android.telephony.VisualVoicemailSmsFilterSettings)", 0, -1);
        add("disableVisualVoicemailSmsFilter(java.lang.String,int)", 0, -1);
        add("getVisualVoicemailSmsFilterSettings(java.lang.String,int)", 0, -1);
        add("getActiveVisualVoicemailSmsFilterSettings(int)", -1, -1);
        add("sendVisualVoicemailSmsForSubscriber(java.lang.String,java.lang.String,int,java.lang.String,int,java.lang.String,android.app.PendingIntent)", 0, 1);
        add("sendDialerSpecialCode(java.lang.String,java.lang.String)", 0, -1);
        add("getNetworkTypeForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getDataNetworkType(java.lang.String,java.lang.String)", 0, 1);
        add("getDataNetworkTypeForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getVoiceNetworkTypeForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("hasIccCard()", -1, -1);
        add("hasIccCardUsingSlotIndex(int)", -1, -1);
        add("getLteOnCdmaMode(java.lang.String,java.lang.String)", 0, 1);
        add("getLteOnCdmaModeForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getAllCellInfo(java.lang.String,java.lang.String)", 0, 1);
        add("requestCellInfoUpdate(int,android.telephony.ICellInfoCallback,java.lang.String,java.lang.String)", 2, 3);
        add("requestCellInfoUpdateWithWorkSource(int,android.telephony.ICellInfoCallback,java.lang.String,java.lang.String,android.os.WorkSource)", 2, 3);
        add("setCellInfoListRate(int)", -1, -1);
        add("iccOpenLogicalChannelBySlot(int,java.lang.String,java.lang.String,int)", 1, -1);
        add("iccOpenLogicalChannel(int,java.lang.String,java.lang.String,int)", 1, -1);
        add("iccCloseLogicalChannelBySlot(int,int)", -1, -1);
        add("iccCloseLogicalChannel(int,int)", -1, -1);
        add("iccTransmitApduLogicalChannelBySlot(int,int,int,int,int,int,int,java.lang.String)", -1, -1);
        add("iccTransmitApduLogicalChannel(int,int,int,int,int,int,int,java.lang.String)", -1, -1);
        add("iccTransmitApduBasicChannelBySlot(int,java.lang.String,int,int,int,int,int,java.lang.String)", 1, -1);
        add("iccTransmitApduBasicChannel(int,java.lang.String,int,int,int,int,int,java.lang.String)", 1, -1);
        add("iccExchangeSimIO(int,int,int,int,int,int,java.lang.String)", -1, -1);
        add("sendEnvelopeWithStatus(int,java.lang.String)", -1, -1);
        add("nvReadItem(int)", -1, -1);
        add("nvWriteItem(int,java.lang.String)", -1, -1);
        add("nvWriteCdmaPrl(byte[])", -1, -1);
        add("resetModemConfig(int)", -1, -1);
        add("rebootModem(int)", -1, -1);
        add("getAllowedNetworkTypesBitmask(int)", -1, -1);
        add("isTetheringApnRequiredForSubscriber(int)", -1, -1);
        add("enableIms(int)", -1, -1);
        add("disableIms(int)", -1, -1);
        add("resetIms(int)", -1, -1);
        add("registerMmTelFeatureCallback(int,com.android.ims.internal.IImsServiceFeatureCallback)", -1, -1);
        add("unregisterImsFeatureCallback(com.android.ims.internal.IImsServiceFeatureCallback)", -1, -1);
        add("getImsRegistration(int,int)", -1, -1);
        add("getImsConfig(int,int)", -1, -1);
        add("setBoundImsServiceOverride(int,boolean,int[],java.lang.String)", -1, -1);
        add("clearCarrierImsServiceOverride(int)", -1, -1);
        add("getBoundImsServicePackage(int,boolean,int)", -1, -1);
        add("getImsMmTelFeatureState(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("setNetworkSelectionModeAutomatic(int)", -1, -1);
        add("getCellNetworkScanResults(int,java.lang.String,java.lang.String)", 1, 2);
        add("requestNetworkScan(int,android.telephony.NetworkScanRequest,android.os.Messenger,android.os.IBinder,java.lang.String,java.lang.String)", 4, 5);
        add("stopNetworkScan(int,int)", -1, -1);
        add("setNetworkSelectionModeManual(int,com.android.internal.telephony.OperatorInfo,boolean)", -1, -1);
        add("getAllowedNetworkTypesForReason(int,int)", -1, -1);
        add("setAllowedNetworkTypesForReason(int,int,long)", -1, -1);
        add("getDataEnabled(int)", -1, -1);
        add("isUserDataEnabled(int)", -1, -1);
        add("isDataEnabled(int)", -1, -1);
        add("setDataEnabledForReason(int,int,boolean)", -1, -1);
        add("isDataEnabledForReason(int,int)", -1, -1);
        add("isManualNetworkSelectionAllowed(int)", -1, -1);
        add("setAlwaysReportSignalStrength(int,boolean)", -1, -1);
        add("getPcscfAddress(java.lang.String,java.lang.String,java.lang.String)", 1, 2);
        add("setImsRegistrationState(boolean)", -1, -1);
        add("getCdmaMdn(int)", -1, -1);
        add("getCdmaMin(int)", -1, -1);
        add("requestNumberVerification(android.telephony.PhoneNumberRange,long,com.android.internal.telephony.INumberVerificationCallback,java.lang.String)", 3, -1);
        add("getCarrierPrivilegeStatus(int)", -1, -1);
        add("getCarrierPrivilegeStatusForUid(int,int)", -1, -1);
        add("checkCarrierPrivilegesForPackage(int,java.lang.String)", -1, -1);
        add("checkCarrierPrivilegesForPackageAnyPhone(java.lang.String)", -1, -1);
        add("getCarrierPackageNamesForIntentAndPhone(android.content.Intent,int)", -1, -1);
        add("setLine1NumberForDisplayForSubscriber(int,java.lang.String,java.lang.String)", -1, -1);
        add("getLine1NumberForDisplay(int,java.lang.String,java.lang.String)", 1, 2);
        add("getLine1AlphaTagForDisplay(int,java.lang.String,java.lang.String)", 1, 2);
        add("getMergedSubscriberIds(int,java.lang.String,java.lang.String)", 1, 2);
        add("getMergedImsisFromGroup(int,java.lang.String)", 1, -1);
        add("setOperatorBrandOverride(int,java.lang.String)", -1, -1);
        add("setRoamingOverride(int,java.util.List,java.util.List,java.util.List,java.util.List)", -1, -1);
        add("invokeOemRilRequestRaw(byte[],byte[])", -1, -1);
        add("needMobileRadioShutdown()", -1, -1);
        add("shutdownMobileRadios()", -1, -1);
        add("getRadioAccessFamily(int,java.lang.String)", 1, -1);
        add("uploadCallComposerPicture(int,java.lang.String,java.lang.String,android.os.ParcelFileDescriptor,android.os.ResultReceiver)", 1, -1);
        add("enableVideoCalling(boolean)", -1, -1);
        add("isVideoCallingEnabled(java.lang.String,java.lang.String)", 0, 1);
        add("canChangeDtmfToneLength(int,java.lang.String,java.lang.String)", 1, 2);
        add("isWorldPhone(int,java.lang.String,java.lang.String)", 1, 2);
        add("isTtyModeSupported()", -1, -1);
        add("isRttSupported(int)", -1, -1);
        add("isHearingAidCompatibilitySupported()", -1, -1);
        add("isImsRegistered(int)", -1, -1);
        add("isWifiCallingAvailable(int)", -1, -1);
        add("isVideoTelephonyAvailable(int)", -1, -1);
        add("getImsRegTechnologyForMmTel(int)", -1, -1);
        add("getDeviceId(java.lang.String)", 0, -1);
        add("getDeviceIdWithFeature(java.lang.String,java.lang.String)", 0, 1);
        add("getImeiForSlot(int,java.lang.String,java.lang.String)", 1, 2);
        add("getTypeAllocationCodeForSlot(int)", -1, -1);
        add("getMeidForSlot(int,java.lang.String,java.lang.String)", 1, 2);
        add("getManufacturerCodeForSlot(int)", -1, -1);
        add("getDeviceSoftwareVersionForSlot(int,java.lang.String,java.lang.String)", 1, 2);
        add("getSubIdForPhoneAccount(android.telecom.PhoneAccount)", -1, -1);
        add("getSubIdForPhoneAccountHandle(android.telecom.PhoneAccountHandle,java.lang.String,java.lang.String)", 1, 2);
        add("getPhoneAccountHandleForSubscriptionId(int)", -1, -1);
        add("factoryReset(int)", -1, -1);
        add("getSimLocaleForSubscriber(int)", -1, -1);
        add("requestModemActivityInfo(android.os.ResultReceiver)", -1, -1);
        add("getServiceStateForSubscriber(int,java.lang.String,java.lang.String)", 1, 2);
        add("getVoicemailRingtoneUri(android.telecom.PhoneAccountHandle)", -1, -1);
        add("setVoicemailRingtoneUri(java.lang.String,android.telecom.PhoneAccountHandle,android.net.Uri)", 0, -1);
        add("isVoicemailVibrationEnabled(android.telecom.PhoneAccountHandle)", -1, -1);
        add("setVoicemailVibrationEnabled(java.lang.String,android.telecom.PhoneAccountHandle,boolean)", 0, -1);
        add("getPackagesWithCarrierPrivileges(int)", -1, -1);
        add("getPackagesWithCarrierPrivilegesForAllPhones()", -1, -1);
        add("getAidForAppType(int,int)", -1, -1);
        add("getEsn(int)", -1, -1);
        add("getCdmaPrlVersion(int)", -1, -1);
        add("getTelephonyHistograms()", -1, -1);
        add("setAllowedCarriers(android.telephony.CarrierRestrictionRules)", -1, -1);
        add("getAllowedCarriers()", -1, -1);
        add("getSubscriptionCarrierId(int)", -1, -1);
        add("getSubscriptionCarrierName(int)", -1, -1);
        add("getSubscriptionSpecificCarrierId(int)", -1, -1);
        add("getSubscriptionSpecificCarrierName(int)", -1, -1);
        add("getCarrierIdFromMccMnc(int,java.lang.String,boolean)", -1, -1);
        add("carrierActionSetRadioEnabled(int,boolean)", -1, -1);
        add("carrierActionReportDefaultNetworkStatus(int,boolean)", -1, -1);
        add("carrierActionResetAll(int)", -1, -1);
        add("getCallForwarding(int,int,com.android.internal.telephony.ICallForwardingInfoCallback)", -1, -1);
        add("setCallForwarding(int,android.telephony.CallForwardingInfo,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getCallWaitingStatus(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("setCallWaitingStatus(int,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getClientRequestStats(java.lang.String,java.lang.String,int)", 0, 1);
        add("setSimPowerStateForSlot(int,int)", -1, -1);
        add("setSimPowerStateForSlotWithCallback(int,int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getForbiddenPlmns(int,int,java.lang.String,java.lang.String)", 2, 3);
        add("setForbiddenPlmns(int,int,java.util.List,java.lang.String,java.lang.String)", 3, 4);
        add("getEmergencyCallbackMode(int)", -1, -1);
        add("getSignalStrength(int)", -1, -1);
        add("getCardIdForDefaultEuicc(int,java.lang.String)", 1, -1);
        add("getUiccCardsInfo(java.lang.String)", 0, -1);
        add("getUiccSlotsInfo()", -1, -1);
        add("switchSlots(int[])", -1, -1);
        add("isDataRoamingEnabled(int)", -1, -1);
        add("setDataRoamingEnabled(int,boolean)", -1, -1);
        add("getCdmaRoamingMode(int)", -1, -1);
        add("setCdmaRoamingMode(int,int)", -1, -1);
        add("getCdmaSubscriptionMode(int)", -1, -1);
        add("setCdmaSubscriptionMode(int,int)", -1, -1);
        add("setCarrierTestOverride(int,java.lang.String,java.lang.String,java.lang.String,java.lang.String,java.lang.String,java.lang.String,java.lang.String,java.lang.String,java.lang.String)", -1, -1);
        add("getCarrierIdListVersion(int)", -1, -1);
        add("refreshUiccProfile(int)", -1, -1);
        add("getNumberOfModemsWithSimultaneousDataConnections(int,java.lang.String,java.lang.String)", 1, 2);
        add("getNetworkSelectionMode(int)", -1, -1);
        add("isInEmergencySmsMode()", -1, -1);
        add("getRadioPowerState(int,java.lang.String,java.lang.String)", 1, 2);
        add("registerImsRegistrationCallback(int,android.telephony.ims.aidl.IImsRegistrationCallback)", -1, -1);
        add("unregisterImsRegistrationCallback(int,android.telephony.ims.aidl.IImsRegistrationCallback)", -1, -1);
        add("getImsMmTelRegistrationState(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getImsMmTelRegistrationTransportType(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("registerMmTelCapabilityCallback(int,android.telephony.ims.aidl.IImsCapabilityCallback)", -1, -1);
        add("unregisterMmTelCapabilityCallback(int,android.telephony.ims.aidl.IImsCapabilityCallback)", -1, -1);
        add("isCapable(int,int,int)", -1, -1);
        add("isAvailable(int,int,int)", -1, -1);
        add("isMmTelCapabilitySupported(int,com.android.internal.telephony.IIntegerConsumer,int,int)", -1, -1);
        add("isAdvancedCallingSettingEnabled(int)", -1, -1);
        add("setAdvancedCallingSettingEnabled(int,boolean)", -1, -1);
        add("isVtSettingEnabled(int)", -1, -1);
        add("setVtSettingEnabled(int,boolean)", -1, -1);
        add("isVoWiFiSettingEnabled(int)", -1, -1);
        add("setVoWiFiSettingEnabled(int,boolean)", -1, -1);
        add("isCrossSimCallingEnabledByUser(int)", -1, -1);
        add("setCrossSimCallingEnabled(int,boolean)", -1, -1);
        add("isVoWiFiRoamingSettingEnabled(int)", -1, -1);
        add("setVoWiFiRoamingSettingEnabled(int,boolean)", -1, -1);
        add("setVoWiFiNonPersistent(int,boolean,int)", -1, -1);
        add("getVoWiFiModeSetting(int)", -1, -1);
        add("setVoWiFiModeSetting(int,int)", -1, -1);
        add("getVoWiFiRoamingModeSetting(int)", -1, -1);
        add("setVoWiFiRoamingModeSetting(int,int)", -1, -1);
        add("setRttCapabilitySetting(int,boolean)", -1, -1);
        add("isTtyOverVolteEnabled(int)", -1, -1);
        add("getEmergencyNumberList(java.lang.String,java.lang.String)", 0, 1);
        add("isEmergencyNumber(java.lang.String,boolean)", -1, -1);
        add("getCertsFromCarrierPrivilegeAccessRules(int)", -1, -1);
        add("registerImsProvisioningChangedCallback(int,android.telephony.ims.aidl.IImsConfigCallback)", -1, -1);
        add("unregisterImsProvisioningChangedCallback(int,android.telephony.ims.aidl.IImsConfigCallback)", -1, -1);
        add("setImsProvisioningStatusForCapability(int,int,int,boolean)", -1, -1);
        add("getImsProvisioningStatusForCapability(int,int,int)", -1, -1);
        add("getRcsProvisioningStatusForCapability(int,int)", -1, -1);
        add("setRcsProvisioningStatusForCapability(int,int,boolean)", -1, -1);
        add("isMmTelCapabilityProvisionedInCache(int,int,int)", -1, -1);
        add("cacheMmTelCapabilityProvisioning(int,int,int,boolean)", -1, -1);
        add("getImsProvisioningInt(int,int)", -1, -1);
        add("getImsProvisioningString(int,int)", -1, -1);
        add("setImsProvisioningInt(int,int,int)", -1, -1);
        add("setImsProvisioningString(int,int,java.lang.String)", -1, -1);
        add("startEmergencyCallbackMode()", -1, -1);
        add("updateEmergencyNumberListTestMode(int,android.telephony.emergency.EmergencyNumber)", -1, -1);
        add("getEmergencyNumberListTestMode()", -1, -1);
        add("getEmergencyNumberDbVersion(int)", -1, -1);
        add("notifyOtaEmergencyNumberDbInstalled()", -1, -1);
        add("updateOtaEmergencyNumberDbFilePath(android.os.ParcelFileDescriptor)", -1, -1);
        add("resetOtaEmergencyNumberDbFilePath()", -1, -1);
        add("enableModemForSlot(int,boolean)", -1, -1);
        add("setMultiSimCarrierRestriction(boolean)", -1, -1);
        add("isMultiSimSupported(java.lang.String,java.lang.String)", 0, 1);
        add("switchMultiSimConfig(int)", -1, -1);
        add("doesSwitchMultiSimConfigTriggerReboot(int,java.lang.String,java.lang.String)", 1, 2);
        add("getSlotsMapping()", -1, -1);
        add("getRadioHalVersion()", -1, -1);
        add("getCurrentPackageName()", -1, -1);
        add("isApplicationOnUicc(int,int)", -1, -1);
        add("isModemEnabledForSlot(int,java.lang.String,java.lang.String)", 1, 2);
        add("isDataEnabledForApn(int,int,java.lang.String)", 2, -1);
        add("isApnMetered(int,int)", -1, -1);
        add("setSystemSelectionChannels(java.util.List,int,com.android.internal.telephony.IBooleanConsumer)", -1, -1);
        add("getSystemSelectionChannels(int)", -1, -1);
        add("isMvnoMatched(int,int,java.lang.String)", -1, -1);
        add("enqueueSmsPickResult(java.lang.String,java.lang.String,com.android.internal.telephony.IIntegerConsumer)", 0, 1);
        add("getMmsUserAgent(int)", -1, -1);
        add("getMmsUAProfUrl(int)", -1, -1);
        add("setMobileDataPolicyEnabled(int,int,boolean)", -1, -1);
        add("isMobileDataPolicyEnabled(int,int)", -1, -1);
        add("setCepEnabled(boolean)", -1, -1);
        add("notifyRcsAutoConfigurationReceived(int,byte[],boolean)", -1, -1);
        add("isIccLockEnabled(int)", -1, -1);
        add("setIccLockEnabled(int,boolean,java.lang.String)", -1, -1);
        add("changeIccLockPassword(int,java.lang.String,java.lang.String)", -1, -1);
        add("requestUserActivityNotification()", -1, -1);
        add("userActivity()", -1, -1);
        add("getManualNetworkSelectionPlmn(int)", -1, -1);
        add("canConnectTo5GInDsdsMode()", -1, -1);
        add("getEquivalentHomePlmns(int,java.lang.String,java.lang.String)", 1, 2);
        add("setNrDualConnectivityState(int,int)", -1, -1);
        add("isNrDualConnectivityEnabled(int)", -1, -1);
        add("isRadioInterfaceCapabilitySupported(java.lang.String)", -1, -1);
        add("sendThermalMitigationRequest(int,android.telephony.ThermalMitigationRequest,java.lang.String)", 2, -1);
        add("bootstrapAuthenticationRequest(int,int,android.net.Uri,android.telephony.gba.UaSecurityProtocolIdentifier,boolean,android.telephony.IBootstrapAuthenticationCallback)", -1, -1);
        add("setBoundGbaServiceOverride(int,java.lang.String)", -1, -1);
        add("getBoundGbaService(int)", -1, -1);
        add("setGbaReleaseTimeOverride(int,int)", -1, -1);
        add("getGbaReleaseTime(int)", -1, -1);
        add("setRcsClientConfiguration(int,android.telephony.ims.RcsClientConfiguration)", -1, -1);
        add("isRcsVolteSingleRegistrationCapable(int)", -1, -1);
        add("registerRcsProvisioningCallback(int,android.telephony.ims.aidl.IRcsConfigCallback)", -1, -1);
        add("unregisterRcsProvisioningCallback(int,android.telephony.ims.aidl.IRcsConfigCallback)", -1, -1);
        add("triggerRcsReconfiguration(int)", -1, -1);
        add("setRcsSingleRegistrationTestModeEnabled(boolean)", -1, -1);
        add("getRcsSingleRegistrationTestModeEnabled()", -1, -1);
        add("setDeviceSingleRegistrationEnabledOverride(java.lang.String)", -1, -1);
        add("getDeviceSingleRegistrationEnabled()", -1, -1);
        add("setCarrierSingleRegistrationEnabledOverride(int,java.lang.String)", -1, -1);
        add("sendDeviceToDeviceMessage(int,int)", -1, -1);
        add("setActiveDeviceToDeviceTransport(java.lang.String)", -1, -1);
        add("setDeviceToDeviceForceEnabled(boolean)", -1, -1);
        add("getCarrierSingleRegistrationEnabled(int)", -1, -1);
        add("setImsFeatureValidationOverride(int,java.lang.String)", -1, -1);
        add("getImsFeatureValidationOverride(int)", -1, -1);
        add("getMobileProvisioningUrl()", -1, -1);
        add("removeContactFromEab(int,java.lang.String)", -1, -1);
        add("getContactFromEab(java.lang.String)", -1, -1);
        add("getCapabilityFromEab(java.lang.String)", -1, -1);
        add("getDeviceUceEnabled()", -1, -1);
        add("setDeviceUceEnabled(boolean)", -1, -1);
        add("addUceRegistrationOverrideShell(int,java.util.List)", -1, -1);
        add("removeUceRegistrationOverrideShell(int,java.util.List)", -1, -1);
        add("clearUceRegistrationOverrideShell(int)", -1, -1);
        add("getLatestRcsContactUceCapabilityShell(int)", -1, -1);
        add("getLastUcePidfXmlShell(int)", -1, -1);
        add("removeUceRequestDisallowedStatus(int)", -1, -1);
        add("setCapabilitiesRequestTimeout(int,long)", -1, -1);
        add("setSignalStrengthUpdateRequest(int,android.telephony.SignalStrengthUpdateRequest,java.lang.String)", 2, -1);
        add("clearSignalStrengthUpdateRequest(int,android.telephony.SignalStrengthUpdateRequest,java.lang.String)", 2, -1);
        add("getPhoneCapability()", -1, -1);
        add("prepareForUnattendedReboot()", -1, -1);
        add("getSlicingConfig(android.os.ResultReceiver)", -1, -1);
        add("setVoNrEnabled(int,boolean)", -1, -1);
        add("isVoNrEnabled(int)", -1, -1);
        add("enableDataConnectivity(java.lang.String)", 0, -1);
        add("disableDataConnectivity(java.lang.String)", 0, -1);
        add("iccOpenLogicalChannel(com.android.internal.telephony.IccLogicalChannelRequest)", -1, -1);
        add("iccCloseLogicalChannel(com.android.internal.telephony.IccLogicalChannelRequest)", -1, -1);
        add("iccTransmitApduLogicalChannelByPort(int,int,int,int,int,int,int,int,java.lang.String)", -1, -1);
        add("iccTransmitApduBasicChannelByPort(int,int,java.lang.String,int,int,int,int,int,java.lang.String)", 2, -1);
        add("requestNetworkScan(int,boolean,android.telephony.NetworkScanRequest,android.os.Messenger,android.os.IBinder,java.lang.String,java.lang.String)", 5, 6);
        add("setDataEnabledForReason(int,int,boolean,java.lang.String)", 3, -1);
        add("factoryReset(int,java.lang.String)", 1, -1);
        add("getServiceStateForSubscriber(int,boolean,boolean,java.lang.String,java.lang.String)", 3, 4);
        add("getUiccSlotsInfo(java.lang.String)", 0, -1);
        add("setSimSlotMapping(java.util.List)", -1, -1);
        add("registerFeatureProvisioningChangedCallback(int,android.telephony.ims.aidl.IFeatureProvisioningCallback)", -1, -1);
        add("unregisterFeatureProvisioningChangedCallback(int,android.telephony.ims.aidl.IFeatureProvisioningCallback)", -1, -1);
        add("getRcsProvisioningStatusForCapability(int,int,int)", -1, -1);
        add("setRcsProvisioningStatusForCapability(int,int,int,boolean)", -1, -1);
        add("getSlotsMapping(java.lang.String)", 0, -1);
        add("registerImsStateCallback(int,int,com.android.internal.telephony.IImsStateCallback,java.lang.String)", 3, -1);
        add("unregisterImsStateCallback(com.android.internal.telephony.IImsStateCallback)", -1, -1);
        add("getLastKnownCellIdentity(int,java.lang.String,java.lang.String)", 1, 2);
        add("isUsingNewDataStack()", -1, -1);
        add("setModemService(java.lang.String)", -1, -1);
        add("getModemService()", -1, -1);
        add("isProvisioningRequiredForCapability(int,int,int)", -1, -1);
        add("isRcsProvisioningRequiredForCapability(int,int,int)", -1, -1);
        add("setVoiceServiceStateOverride(int,boolean,java.lang.String)", 2, -1);
        add("getCarrierServicePackageNameForLogicalSlot(int)", -1, -1);
        add("setRemovableEsimAsDefaultEuicc(boolean,java.lang.String)", 1, -1);
        add("isRemovableEsimDefaultEuicc(java.lang.String)", 0, -1);
        add("requestRadioPowerOffForReason(int,int)", -1, -1);
        add("clearRadioPowerOffForReason(int,int)", -1, -1);
        add("getRadioPowerOffReasons(int,java.lang.String,java.lang.String)", 1, 2);
        add("setCellInfoListRate(int,int)", -1, -1);
        add("getPrimaryImei(java.lang.String,java.lang.String)", 0, 1);
        add("setCarrierServicePackageOverride(int,java.lang.String,java.lang.String)", 2, -1);
        add("getHalVersion(int)", -1, -1);
        add("showSwitchToManagedProfileDialog()", -1, -1);
        add("isPremiumCapabilityAvailableForPurchase(int,int)", -1, -1);
        add("purchasePremiumCapability(int,com.android.internal.telephony.IIntegerConsumer,int)", -1, -1);
        add("getDefaultRespondViaMessageApplication(int,boolean)", -1, -1);
        add("getSimStateForSlotIndex(int)", -1, -1);
        add("persistEmergencyCallDiagnosticData(java.lang.String,boolean,long,boolean,boolean)", -1, -1);
        add("setNullCipherAndIntegrityEnabled(boolean)", -1, -1);
        add("isNullCipherAndIntegrityPreferenceEnabled()", -1, -1);
        add("getCellBroadcastIdRanges(int)", -1, -1);
        add("setCellBroadcastIdRanges(int,java.util.List,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("isDomainSelectionSupported()", -1, -1);
        add("getCarrierRestrictionStatus(com.android.internal.telephony.IIntegerConsumer,java.lang.String)", -1, -1);
        add("requestSatelliteEnabled(int,boolean,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestIsSatelliteEnabled(int,android.os.ResultReceiver)", -1, -1);
        add("requestIsDemoModeEnabled(int,android.os.ResultReceiver)", -1, -1);
        add("requestIsSatelliteSupported(int,android.os.ResultReceiver)", -1, -1);
        add("requestSatelliteCapabilities(int,android.os.ResultReceiver)", -1, -1);
        add("startSatelliteTransmissionUpdates(int,com.android.internal.telephony.IIntegerConsumer,android.telephony.satellite.ISatelliteTransmissionUpdateCallback)", -1, -1);
        add("stopSatelliteTransmissionUpdates(int,com.android.internal.telephony.IIntegerConsumer,android.telephony.satellite.ISatelliteTransmissionUpdateCallback)", -1, -1);
        add("provisionSatelliteService(int,java.lang.String,byte[],com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("deprovisionSatelliteService(int,java.lang.String,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("registerForSatelliteProvisionStateChanged(int,android.telephony.satellite.ISatelliteProvisionStateCallback)", -1, -1);
        add("unregisterForSatelliteProvisionStateChanged(int,android.telephony.satellite.ISatelliteProvisionStateCallback)", -1, -1);
        add("requestIsSatelliteProvisioned(int,android.os.ResultReceiver)", -1, -1);
        add("registerForSatelliteModemStateChanged(int,android.telephony.satellite.ISatelliteStateCallback)", -1, -1);
        add("unregisterForSatelliteModemStateChanged(int,android.telephony.satellite.ISatelliteStateCallback)", -1, -1);
        add("registerForSatelliteDatagram(int,android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("unregisterForSatelliteDatagram(int,android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("pollPendingSatelliteDatagrams(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("sendSatelliteDatagram(int,int,android.telephony.satellite.SatelliteDatagram,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestIsSatelliteCommunicationAllowedForCurrentLocation(int,android.os.ResultReceiver)", -1, -1);
        add("requestTimeForNextSatelliteVisibility(int,android.os.ResultReceiver)", -1, -1);
        add("onDeviceAlignedWithSatellite(int,boolean)", -1, -1);
        add("setSatelliteServicePackageName(java.lang.String)", -1, -1);
        add("setSatelliteGatewayServicePackageName(java.lang.String)", -1, -1);
        add("setSatelliteListeningTimeoutDuration(long)", -1, -1);
        add("setSatellitePointingUiClassName(java.lang.String,java.lang.String)", -1, -1);
        add("setSatelliteDeviceAlignedTimeoutDuration(long)", -1, -1);
        add("getShaIdFromAllowList(java.lang.String,int)", -1, -1);
        add("getServiceStateForSlot(int,boolean,boolean,java.lang.String,java.lang.String)", 3, 4);
        add("registerImsEmergencyRegistrationCallback(int,android.telephony.ims.aidl.IImsRegistrationCallback)", -1, -1);
        add("unregisterImsEmergencyRegistrationCallback(int,android.telephony.ims.aidl.IImsRegistrationCallback)", -1, -1);
        add("requestSatelliteEnabled(int,boolean,boolean,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestIsEmergencyModeEnabled(int,android.os.ResultReceiver)", -1, -1);
        add("registerForSatelliteModemStateChanged(int,android.telephony.satellite.ISatelliteModemStateCallback)", -1, -1);
        add("unregisterForModemStateChanged(int,android.telephony.satellite.ISatelliteModemStateCallback)", -1, -1);
        add("registerForIncomingDatagram(int,android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("unregisterForIncomingDatagram(int,android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("pollPendingDatagrams(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("sendDatagram(int,int,android.telephony.satellite.SatelliteDatagram,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestIsCommunicationAllowedForCurrentLocation(int,android.os.ResultReceiver)", -1, -1);
        add("setDeviceAlignedWithSatellite(int,boolean)", -1, -1);
        add("setDatagramControllerTimeoutDuration(boolean,int,long)", -1, -1);
        add("setSatelliteControllerTimeoutDuration(boolean,int,long)", -1, -1);
        add("setEmergencyCallToSatelliteHandoverType(int,int)", -1, -1);
        add("setCountryCodes(boolean,java.util.List,java.util.Map,java.lang.String,long)", -1, -1);
        add("setSatelliteAccessControlOverlayConfigs(boolean,boolean,java.lang.String,long,java.util.List)", -1, -1);
        add("setOemEnabledSatelliteProvisionStatus(boolean,boolean)", -1, -1);
        add("addAttachRestrictionForCarrier(int,int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("removeAttachRestrictionForCarrier(int,int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getAttachRestrictionReasonsForCarrier(int)", -1, -1);
        add("requestNtnSignalStrength(int,android.os.ResultReceiver)", -1, -1);
        add("registerForNtnSignalStrengthChanged(int,android.telephony.satellite.INtnSignalStrengthCallback)", -1, -1);
        add("unregisterForNtnSignalStrengthChanged(int,android.telephony.satellite.INtnSignalStrengthCallback)", -1, -1);
        add("registerForCapabilitiesChanged(int,android.telephony.satellite.ISatelliteCapabilitiesCallback)", -1, -1);
        add("unregisterForCapabilitiesChanged(int,android.telephony.satellite.ISatelliteCapabilitiesCallback)", -1, -1);
        add("setShouldSendDatagramToModemInDemoMode(boolean)", -1, -1);
        add("setDomainSelectionServiceOverride(android.content.ComponentName)", -1, -1);
        add("clearDomainSelectionServiceOverride()", -1, -1);
        add("isAospDomainSelectionService()", -1, -1);
        add("setEnableCellularIdentifierDisclosureNotifications(boolean)", -1, -1);
        add("isCellularIdentifierDisclosureNotificationsEnabled()", -1, -1);
        add("setNullCipherNotificationsEnabled(boolean)", -1, -1);
        add("isNullCipherNotificationsEnabled()", -1, -1);
        add("getSatellitePlmnsForCarrier(int)", -1, -1);
        add("registerForSatelliteSupportedStateChanged(int,android.telephony.satellite.ISatelliteSupportedStateCallback)", -1, -1);
        add("unregisterForSatelliteSupportedStateChanged(int,android.telephony.satellite.ISatelliteSupportedStateCallback)", -1, -1);
        add("registerForCommunicationAllowedStateChanged(int,android.telephony.satellite.ISatelliteCommunicationAllowedStateCallback)", -1, -1);
        add("unregisterForCommunicationAllowedStateChanged(int,android.telephony.satellite.ISatelliteCommunicationAllowedStateCallback)", -1, -1);
        add("setDatagramControllerBooleanConfig(boolean,int,boolean)", -1, -1);
        add("setIsSatelliteCommunicationAllowedForCurrentLocationCache(java.lang.String)", -1, -1);
        add("requestSatelliteSessionStats(int,android.os.ResultReceiver)", -1, -1);
        add("setBoundImsServiceOverride(int,int,boolean,int[],java.lang.String)", -1, -1);
        add("requestSatelliteEnabled(boolean,boolean,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestIsSatelliteEnabled(android.os.ResultReceiver)", -1, -1);
        add("requestIsDemoModeEnabled(android.os.ResultReceiver)", -1, -1);
        add("requestIsEmergencyModeEnabled(android.os.ResultReceiver)", -1, -1);
        add("requestIsSatelliteSupported(android.os.ResultReceiver)", -1, -1);
        add("requestSatelliteCapabilities(android.os.ResultReceiver)", -1, -1);
        add("startSatelliteTransmissionUpdates(com.android.internal.telephony.IIntegerConsumer,android.telephony.satellite.ISatelliteTransmissionUpdateCallback)", -1, -1);
        add("stopSatelliteTransmissionUpdates(com.android.internal.telephony.IIntegerConsumer,android.telephony.satellite.ISatelliteTransmissionUpdateCallback)", -1, -1);
        add("provisionSatelliteService(java.lang.String,byte[],com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("deprovisionSatelliteService(java.lang.String,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("registerForSatelliteProvisionStateChanged(android.telephony.satellite.ISatelliteProvisionStateCallback)", -1, -1);
        add("unregisterForSatelliteProvisionStateChanged(android.telephony.satellite.ISatelliteProvisionStateCallback)", -1, -1);
        add("requestIsSatelliteProvisioned(android.os.ResultReceiver)", -1, -1);
        add("registerForSatelliteModemStateChanged(android.telephony.satellite.ISatelliteModemStateCallback)", -1, -1);
        add("unregisterForModemStateChanged(android.telephony.satellite.ISatelliteModemStateCallback)", -1, -1);
        add("registerForIncomingDatagram(android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("unregisterForIncomingDatagram(android.telephony.satellite.ISatelliteDatagramCallback)", -1, -1);
        add("pollPendingDatagrams(com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("sendDatagram(int,android.telephony.satellite.SatelliteDatagram,boolean,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("getSatelliteDisallowedReasons()", -1, -1);
        add("registerForSatelliteDisallowedReasonsChanged(android.telephony.satellite.ISatelliteDisallowedReasonsCallback)", -1, -1);
        add("unregisterForSatelliteDisallowedReasonsChanged(android.telephony.satellite.ISatelliteDisallowedReasonsCallback)", -1, -1);
        add("requestSatelliteAccessConfigurationForCurrentLocation(android.os.ResultReceiver)", -1, -1);
        add("requestTimeForNextSatelliteVisibility(android.os.ResultReceiver)", -1, -1);
        add("requestSelectedNbIotSatelliteSubscriptionId(android.os.ResultReceiver)", -1, -1);
        add("registerForSelectedNbIotSatelliteSubscriptionChanged(android.telephony.satellite.ISelectedNbIotSatelliteSubscriptionCallback)", -1, -1);
        add("unregisterForSelectedNbIotSatelliteSubscriptionChanged(android.telephony.satellite.ISelectedNbIotSatelliteSubscriptionCallback)", -1, -1);
        add("setDeviceAlignedWithSatellite(boolean)", -1, -1);
        add("setSatelliteServicePackageName(java.lang.String,java.lang.String)", -1, -1);
        add("setSatelliteIgnoreCellularServiceState(boolean)", -1, -1);
        add("setSupportDisableSatelliteWhileEnableInProgress(boolean,boolean)", -1, -1);
        add("setSatelliteAccessControlOverlayConfigs(boolean,boolean,java.lang.String,long,java.util.List,java.lang.String)", -1, -1);
        add("setSatelliteAccessAllowedForSubscriptions(java.lang.String)", -1, -1);
        add("setTnScanningSupport(boolean,boolean,boolean)", -1, -1);
        add("overrideConfigDataVersion(boolean,int)", -1, -1);
        add("requestNtnSignalStrength(android.os.ResultReceiver)", -1, -1);
        add("registerForNtnSignalStrengthChanged(android.telephony.satellite.INtnSignalStrengthCallback)", -1, -1);
        add("unregisterForNtnSignalStrengthChanged(android.telephony.satellite.INtnSignalStrengthCallback)", -1, -1);
        add("registerForCapabilitiesChanged(android.telephony.satellite.ISatelliteCapabilitiesCallback)", -1, -1);
        add("unregisterForCapabilitiesChanged(android.telephony.satellite.ISatelliteCapabilitiesCallback)", -1, -1);
        add("registerForSatelliteSupportedStateChanged(com.android.internal.telephony.IBooleanConsumer)", -1, -1);
        add("unregisterForSatelliteSupportedStateChanged(com.android.internal.telephony.IBooleanConsumer)", -1, -1);
        add("registerForCommunicationAccessStateChanged(int,android.telephony.satellite.ISatelliteCommunicationAccessStateCallback)", -1, -1);
        add("unregisterForCommunicationAccessStateChanged(int,android.telephony.satellite.ISatelliteCommunicationAccessStateCallback)", -1, -1);
        add("requestSatelliteSubscriberProvisionStatus(android.os.ResultReceiver)", -1, -1);
        add("requestSatelliteDisplayName(android.os.ResultReceiver)", -1, -1);
        add("provisionSatellite(java.util.List,android.os.ResultReceiver)", -1, -1);
        add("setSatelliteSubscriberIdListChangedIntentComponent(java.lang.String)", -1, -1);
        add("setTestEuiccUiComponent(android.content.ComponentName)", -1, -1);
        add("getTestEuiccUiComponent()", -1, -1);
        add("overrideCarrierRoamingNtnEligibilityChanged(boolean,boolean)", -1, -1);
        add("deprovisionSatellite(java.util.List,android.os.ResultReceiver)", -1, -1);
        add("setNtnSmsSupported(boolean)", -1, -1);
        add("getCarrierIdFromIdentifier(android.service.carrier.CarrierIdentifier)", -1, -1);
        add("getSatelliteDataOptimizedApps()", -1, -1);
        add("getSatelliteDataSupportMode(int)", -1, -1);
        add("setSatelliteIgnorePlmnListFromStorage(boolean)", -1, -1);
        add("setAllowedNetworkTypesForReason(int,int,long,java.lang.String)", 3, -1);
        add("getCurrentTtyMode()", -1, -1);
        add("requestEnableSatellite(int,android.telephony.satellite.EnableRequestAttributes,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("requestEnableSatelliteStatus(int,int,android.os.ResultReceiver)", -1, -1);
        add("requestEntitlementRefresh(int,com.android.internal.telephony.IIntegerConsumer)", -1, -1);
        add("setCtsMode(boolean)", -1, -1);
        add("setEmergencyCallToSatelliteHandoverType(int,int,int)", -1, -1);
        add("setSatelliteAccessAllowedForSubscriptions(boolean,java.lang.String)", -1, -1);
        add("getSupportedNetworkAlertCategories()", -1, -1);
        add("overrideSatelliteEntilementStatusResponseForCtsTest(java.lang.String,boolean)", -1, -1);
        add("overrideSatelliteEntilementQueryConditions(boolean,boolean)", -1, -1);
        add("setMaxAllowedSatelliteDataModeForCtsTest(int)", -1, -1);
        add("uncapMaxAllowedSatelliteDataMode()", -1, -1);
        add("getPlmnSatelliteConfig(int,java.lang.String)", -1, -1);
        add("isInCarrierRoamingNtnMode(int)", -1, -1);
        add("getSimAutoPinManagementEnrollmentStatus(int)", -1, -1);
        add("enrollSimInAutoPinManagement(int,java.lang.String,android.os.ResultReceiver)", -1, -1);
        add("unenrollSimFromAutoPinManagement(int,android.os.ResultReceiver)", -1, -1);
        add("getAutoManagedPinForSim(int,android.os.ResultReceiver)", -1, -1);
        add("notifyEntitlementStatusChanged(int,java.util.List,long)", -1, -1);
        add("getCarrierRoamingNtnAvailableServices(int)", -1, -1);
        add("requestPointingUiAppLaunchIntent(android.telephony.satellite.PointingUiAppLaunchIntentAttributes,android.os.ResultReceiver)", -1, -1);
        add("isSatelliteAttachSupported(int)", -1, -1);
        add("isSatelliteEntitlementSupported(int)", -1, -1);
        add("getSatelliteEntitlementServerUrl(int)", -1, -1);
        add("getSatelliteNtnConnectType(int)", -1, -1);
    }

    private TelephonyCallIdentity() { }

    static void requireSyntheticIdentifierDeclaration(Method method) throws Throwable {
        if (TelephonyPermissionPolicy.isSubscriberIdentifierReadName(method.getName())
                && !TelephonyPermissionPolicy.isSubscriberIdentifierReadSignature(method)) {
            recordDenied(method, "unsupported_sensitive_signature");
            throw new UnsupportedOperationException("Unsupported subscriber identifier signature");
        }
        if (TelephonyPermissionPolicy.identifierDeclarationPermissions(method.getName()).isEmpty()) return;
        String name = method.getName();
        if (!hasSyntheticIdentifierDeclaration(name)) {
            recordDenied(method, "guest_identifier_permission_not_declared");
            throw new SecurityException("The guest did not declare an identifier permission");
        }
    }

    static boolean isIdentifierMethod(String name) {
        return TelephonyPermissionPolicy.isIdentifierMethod(name)
                || "getActiveSubscriptionInfoForIccId".equals(name);
    }

    static boolean hasSyntheticIdentifierDeclaration(String method) throws Throwable {
        return hasGuestDeclaration(TelephonyPermissionPolicy.subscriptionIccIdPermissions(method));
    }

    private static boolean hasGuestDeclaration(Set<String> permissions) throws Throwable {
        VirtualUserQueries.current();
        for (String permission : permissions) {
            if (GuestPermissionChecks.isDeclared(permission)) return true;
        }
        return false;
    }

    static void requirePhoneStateAccess(Method method, boolean allowBasicPhoneState) throws Throwable {
        Set<String> permissions = TelephonyPermissionPolicy.phoneStateDeclarationPermissions(
                allowBasicPhoneState, android.os.Build.VERSION.SDK_INT);
        if (hasAnyHostPermission(permissions)) return;
        recordDenied(method, hasAnyGuestDeclaration(permissions)
                ? "host_permission_or_appop_denied" : "guest_permission_not_declared");
        throw new SecurityException("Host phone-state permission or AppOps denied");
    }

    static void requireSensitiveReadAccess(Method method) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return;
        if (BActivityThread.getAppConfig() == null) {
            throw new SecurityException("A bound guest telephony identity is required");
        }
        TelephonyPermissionPolicy.SensitiveRead contract =
                TelephonyPermissionPolicy.sensitiveRead(method);
        if (contract == null) {
            recordDenied(method, "unsupported_sensitive_signature");
            throw new UnsupportedOperationException("Unsupported sensitive telephony signature: "
                    + TelephonyCallIdentity.signature(method));
        }
        Set<String> permissions = TelephonyPermissionPolicy.sensitiveReadPermissions(contract);
        if (hasAnyHostPermission(permissions)) return;
        recordDenied(method, hasAnyGuestDeclaration(permissions)
                ? "host_permission_or_appop_denied" : "guest_permission_not_declared");
        throw new SecurityException("Guest declaration and host telephony permission are required");
    }

    static boolean hasPhoneNumberAccess(Method method) throws Throwable {
        return phoneNumberAccess(method) == PhoneNumberAccess.GRANTED;
    }

    enum PhoneNumberAccess { GRANTED, DENIED, LEGACY_APP_OP_REVOKED }

    static PhoneNumberAccess phoneNumberAccess(Method method) throws Throwable {
        boolean hasDeclaredPermission = false;
        boolean hasLegacyPhoneStateAppOpDenial = false;
        String name = method.getName();
        Set<String> permissions = TelephonyPermissionPolicy.phoneNumberDeclarationPermissions(
                name, getGuestTargetSdk());
        for (String permission : permissions) {
            if (!isGuestPermissionDeclared(permission)) continue;
            hasDeclaredPermission = true;
            int result = checkHostPermission(permission);
            if (result == androidx.core.content.PermissionChecker.PERMISSION_GRANTED) {
                return PhoneNumberAccess.GRANTED;
            }
            if (TelephonyPermissionPolicy.READ_PHONE_STATE.equals(permission)
                    && result == androidx.core.content.PermissionChecker.PERMISSION_DENIED_APP_OP) {
                hasLegacyPhoneStateAppOpDenial = true;
            }
        }
        if (hasDeclaredPermission) {
            recordDenied(method, hasLegacyPhoneStateAppOpDenial
                    ? "legacy_phone_state_appop_revoked" : "host_permission_or_appop_denied");
        } else {
            recordDenied(method, "guest_phone_number_permission_not_declared");
        }
        return hasLegacyPhoneStateAppOpDenial
                ? PhoneNumberAccess.LEGACY_APP_OP_REVOKED : PhoneNumberAccess.DENIED;
    }

    static void requireGuestDeclaration(Method method, String permission) throws Throwable {
        VirtualUserQueries.current();
        if (GuestPermissionChecks.isDeclared(permission)) return;
        recordDenied(method, "guest_permission_not_declared");
        throw new SecurityException("The guest did not declare the required permission");
    }

    static void requireHostPermissionAccess(Method method, String permission) throws Throwable {
        boolean declared = isGuestPermissionDeclared(permission);
        if (declared && checkHostPermission(permission)
                == androidx.core.content.PermissionChecker.PERMISSION_GRANTED) return;
        recordDenied(method, declared ? "host_permission_or_appop_denied" : "guest_permission_not_declared");
        throw new SecurityException("Guest permission, host permission or AppOps denied");
    }

    static void requireHostPermissionAccessAny(Method method, Set<String> permissions)
            throws Throwable {
        if (hasAnyHostPermission(permissions)) return;
        recordDenied(method, hasAnyGuestDeclaration(permissions)
                ? "host_permission_or_appop_denied" : "guest_permission_not_declared");
        throw new SecurityException("Guest permission, host permission or AppOps denied");
    }

    static void requireUiccCardsInfoAccess(Method method) throws Throwable {
        if (!TelephonyPermissionPolicy.isUiccCardsInfoSignature(method)) {
            throw new UnsupportedOperationException("Unsupported UICC card-info signature");
        }
        Set<String> permissions = TelephonyPermissionPolicy.uiccCardsInfoPermissions();
        if (hasAnyHostPermission(permissions)) return;
        recordDenied(method, hasAnyGuestDeclaration(permissions)
                ? "host_permission_or_appop_denied" : "guest_permission_not_declared");
        throw new SecurityException("Guest UICC declaration and host permission are required");
    }

    static void requireUiccSlotsInfoAccess(Method method) throws Throwable {
        if (!TelephonyPermissionPolicy.isUiccSlotsInfoSignature(method)) {
            throw new UnsupportedOperationException("Unsupported UICC slot-info signature");
        }
        requireHostPermissionAccessAny(method,
                TelephonyPermissionPolicy.uiccSlotsInfoPermissions());
    }

    private static boolean hasAnyHostPermission(String... permissions) throws Throwable {
        for (String permission : permissions) {
            if (isGuestPermissionDeclared(permission)
                    && checkHostPermission(permission)
                    == androidx.core.content.PermissionChecker.PERMISSION_GRANTED) return true;
        }
        return false;
    }

    private static boolean hasAnyHostPermission(Set<String> permissions) throws Throwable {
        for (String permission : permissions) {
            if (isGuestPermissionDeclared(permission)
                    && checkHostPermission(permission)
                    == androidx.core.content.PermissionChecker.PERMISSION_GRANTED) return true;
        }
        return false;
    }

    private static boolean hasAnyGuestDeclaration(String... permissions) throws Throwable {
        for (String permission : permissions) if (isGuestPermissionDeclared(permission)) return true;
        return false;
    }

    private static boolean hasAnyGuestDeclaration(Set<String> permissions) throws Throwable {
        for (String permission : permissions) if (isGuestPermissionDeclared(permission)) return true;
        return false;
    }

    private static boolean isGuestPermissionDeclared(String permission) throws Throwable {
        VirtualUserQueries.current();
        return GuestPermissionChecks.isDeclared(permission);
    }

    private static int checkHostPermission(String permission) throws Throwable {
        Context context = NexBoxCore.getContext();
        String hostPackage = NexBoxCore.getHostPkg();
        int hostUid = NexBoxCore.getHostUid();
        if (context == null || hostPackage == null || hostPackage.isEmpty()
                || !hostPackage.equals(context.getPackageName()) || hostUid <= 0) {
            throw new IllegalStateException("Host permission context is unavailable");
        }
        return GuestPermissionAccess.checkHostPermission(context, permission, Process.myPid(),
                hostUid, hostPackage);
    }

    private static int getGuestTargetSdk() throws Throwable {
        com.nexbox.core.entity.AppConfig configuration = BActivityThread.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || configuration == null
                || configuration.packageName == null || configuration.packageName.isEmpty()) {
            throw new SecurityException("A bound guest package is required");
        }
        VirtualUserQueries.current();
        if (sTargetSdkConfiguration == configuration && sGuestTargetSdk >= 0) return sGuestTargetSdk;
        int targetSdk = GuestPermissionChecks.guestTargetSdk();
        sGuestTargetSdk = targetSdk;
        sTargetSdkConfiguration = configuration;
        return targetSdk;
    }

    private static void recordDenied(Method method, String reason) {
        try {
            String key = method.getName() + ':' + reason;
            if (LOGGED_DENIALS.size() < 128 && LOGGED_DENIALS.add(key)) {
                ServiceContractDiagnostics.record("Telephony", method.getName(), "rejected", reason);
            }
        } catch (Throwable ignored) {
        }
    }

    static void recordAccessDenied(Method method, String reason) {
        recordDenied(method, reason);
    }

    static void requireDeclaration(Method method) throws Throwable {
        if (method.getDeclaringClass() == Object.class || "asBinder".equals(method.getName())) return;
        if (METHODS.computeIfAbsent(method, TelephonyCallIdentity::resolve) == UNKNOWN) {
            if ("getUiccCardsInfo".equals(method.getName())
                    || "getUiccSlotsInfo".equals(method.getName())) {
                throw new UnsupportedOperationException("Unsupported UICC information signature");
            }
            return;
        }
        switch (method.getName()) {
            case "getUiccCardsInfo":
                requireUiccCardsInfoAccess(method);
                break;
            case "getUiccSlotsInfo":
                requireUiccSlotsInfoAccess(method);
                break;
            case "getDeviceSoftwareVersionForSlot": case "getDataNetworkType":
            case "getDataNetworkTypeForSubscriber": case "getVoiceNetworkTypeForSubscriber":
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    GuestPermissionChecks.requireDeclaredAny("android.permission.READ_PHONE_STATE",
                            "android.permission.READ_BASIC_PHONE_STATE");
                } else {
                    GuestPermissionChecks.requireDeclaredAny("android.permission.READ_PHONE_STATE");
                }
                break;
            case "getNetworkTypeForSubscriber": case "getCallStateForSubscription":
            case "getLine1AlphaTagForDisplay": case "getServiceStateForSubscriber": case "getServiceStateForSlot":
                GuestPermissionChecks.requireDeclaredAny("android.permission.READ_PHONE_STATE");
                break;
            case "getAllCellInfo": case "getCellLocation": case "getNeighboringCellInfo":
            case "requestCellInfoUpdate": case "requestCellInfoUpdateWithWorkSource":
                GuestPermissionChecks.requireDeclaredAny("android.permission.ACCESS_FINE_LOCATION");
                break;
            default:
                // Other platform operations retain their own permission/carrier privilege checks.
        }
    }

    static void installFrameworkCache(Object proxy, IBinder binder) {
        try {
            Field cache = staticField("sITelephony", "com.android.internal.telephony.ITelephony", true);
            if (cache == null) return; // This platform has no static TelephonyManager service cache.
            Field lockField = staticField("sCacheLock", "java.lang.Object", false);
            Field deathField = staticField("sServiceDeath", null, false);
            Object cacheLock = lockField.get(null);
            Object death = deathField.get(null);
            if (cacheLock == null || !(death instanceof IBinder.DeathRecipient)
                    || !cache.getType().isInstance(proxy)) {
                throw new IllegalStateException("Unexpected TelephonyManager cache contract");
            }
            synchronized (cacheLock) {
                Object old = cache.get(null);
                IBinder oldBinder = getCachedTelephonyBinder(old);
                if (!binder.equals(oldBinder)) binder.linkToDeath((IBinder.DeathRecipient) death, 0);
                cache.set(null, proxy);
                if (!binder.isBinderAlive()) {
                    if (cache.get(null) == proxy) cache.set(null, null);
                    throw new IllegalStateException("Telephony service died during cache installation");
                }
                if (cache.get(null) != proxy) throw new IllegalStateException("Telephony cache write was not retained");
                if (oldBinder != null && !binder.equals(oldBinder)) {
                    try { oldBinder.unlinkToDeath((IBinder.DeathRecipient) death, 0); }
                    catch (java.util.NoSuchElementException alreadyRemoved) { }
                }
            }
        } catch (ReflectiveOperationException | android.os.RemoteException failure) {
            throw new IllegalStateException("Cannot install TelephonyManager service cache", failure);
        }
    }

    private static IBinder getCachedTelephonyBinder(Object cachedService) {
        if (!(cachedService instanceof IInterface)) return null;
        if (Proxy.isProxyClass(cachedService.getClass())) {
            InvocationHandler handler = Proxy.getInvocationHandler(cachedService);
            if (handler instanceof ITelephonyManagerProxy) {
                IBinder binder = ((ITelephonyManagerProxy) handler).getPlatformServiceBinder();
                if (binder != null) return binder;
            }
        }
        return ((IInterface) cachedService).asBinder();
    }

    static boolean isFrameworkCacheInstalled(Object proxy) {
        try {
            Field cache = staticField("sITelephony", "com.android.internal.telephony.ITelephony", true);
            return cache == null || cache.get(null) == proxy;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            ServiceContractDiagnostics.record("Telephony", "cache", "unavailable", failure.getClass().getSimpleName());
            return false;
        }
    }

    static void requireForwardedGuestDeclaration(Method method) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return;
        if (BActivityThread.getAppConfig() == null) {
            throw new SecurityException("A bound guest telephony identity is required");
        }
        String name = method.getName();
        if (TelephonyPermissionPolicy.isCarrierPrivilegeOperationName(name)) {
            recordDenied(method, "guest_carrier_privilege_backend_unavailable");
            throw new SecurityException("Guest carrier-privilege telephony operations are unavailable");
        }
        if (TelephonyPermissionPolicy.isSensitiveReadName(name)) {
            requireSensitiveReadAccess(method);
            return;
        }
        if (!TelephonyPermissionPolicy.identifierDeclarationPermissions(name).isEmpty()) {
            requireSyntheticIdentifierDeclaration(method);
            Set<String> permissions = TelephonyPermissionPolicy.identifierDeclarationPermissions(name);
            if (!hasAnyHostPermission(permissions)) {
                recordDenied(method, "host_permission_or_appop_denied");
                throw new SecurityException("Host identifier permission or AppOps denied");
            }
            return;
        }
        if (TelephonyPermissionPolicy.isPhoneNumberReadName(name)) {
            if (!TelephonyPermissionPolicy.isPhoneNumberReadSignature(method)) {
                recordDenied(method, "unsupported_phone_number_signature");
                throw new UnsupportedOperationException("Unsupported phone-number signature");
            }
            PhoneNumberAccess access = phoneNumberAccess(method);
            if (access != PhoneNumberAccess.GRANTED) {
                throw new SecurityException("Guest phone-number permission or host AppOps denied");
            }
            return;
        }
        Set<String> phoneStatePermissions =
                TelephonyPermissionPolicy.forwardedPhoneStateDeclarationPermissions(
                        name, android.os.Build.VERSION.SDK_INT);
        if (!phoneStatePermissions.isEmpty()) {
            GuestPermissionChecks.requireDeclaredAny(phoneStatePermissions.toArray(new String[0]));
            return;
        }
    }

    private static Field staticField(String name, String expectedType, boolean optional)
            throws ReflectiveOperationException {
        Field result = null;
        try { result = TelephonyManager.class.getDeclaredField(name); }
        catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            for (Field field : HiddenApiBypass.getStaticFields(TelephonyManager.class)) {
                if (name.equals(field.getName())) { result = field; break; }
            }
        }
        if (result == null) {
            if (optional) return null;
            throw new NoSuchFieldException("TelephonyManager." + name);
        }
        if (result.getDeclaringClass() != TelephonyManager.class || !Modifier.isStatic(result.getModifiers())
                || expectedType != null && !expectedType.equals(result.getType().getName())) {
            throw new IllegalStateException("Unexpected TelephonyManager static field type");
        }
        result.setAccessible(true);
        return result;
    }

    private static void add(String signature, int caller, int feature) {
        CONTRACTS.put(signature, new Layout(caller, feature));
    }

    private static Layout resolve(Method method) {
        StringBuilder signature = new StringBuilder(method.getName()).append('(');
        Class<?>[] types = method.getParameterTypes();
        for (int index = 0; index < types.length; index++) {
            if (index != 0) signature.append(',');
            signature.append(types[index].getTypeName().replace('$', '.'));
        }
        return CONTRACTS.getOrDefault(signature.append(')').toString(), UNKNOWN);
    }

    private static String signature(Method method) {
        StringBuilder value = new StringBuilder(method.getName()).append('(');
        Class<?>[] parameters = method.getParameterTypes();
        for (int index = 0; index < parameters.length; index++) {
            if (index != 0) value.append(',');
            value.append(parameters[index].getTypeName());
        }
        return value.append("):").append(method.getReturnType().getTypeName()).toString();
    }

    static Object[] map(Method method, Object[] args) {
        if (!NexBoxCore.get().isGuestProcess() || BActivityThread.getAppConfig() == null) return args;
        if (method.getDeclaringClass() == Object.class || "asBinder".equals(method.getName())) return args;
        Layout layout = METHODS.computeIfAbsent(method, TelephonyCallIdentity::resolve);
        if (layout == UNKNOWN) {
            ServiceContractDiagnostics.record("Telephony", method.getName(), "identityUnchanged", "unmapped_signature");
            return args;
        }
        if (layout.caller < 0 || args == null || args.length != method.getParameterTypes().length) return args;
        Object caller = args[layout.caller];
        String guest = BActivityThread.getAppPackageName();
        if (!(caller instanceof String) || guest == null || !guest.equals(caller)) return args;
        return SystemCallIdentity.packageArguments(args, layout.caller, layout.feature,
                "telephony." + method.getName());
    }
}
