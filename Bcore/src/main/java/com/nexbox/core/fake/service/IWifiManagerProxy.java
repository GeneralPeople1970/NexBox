package com.nexbox.core.fake.service;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.net.wifi.BRWifiInfo;
import black.android.net.wifi.BRWifiSsid;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.device.DeviceSpoofManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import com.nexbox.core.utils.SystemCallIdentity;
import com.nexbox.core.utils.Slog;


public class IWifiManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IWifiManagerProxy";
    private Object cachedManager;

    public IWifiManagerProxy() {
        super(BRServiceManager.get().getService(Context.WIFI_SERVICE));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        if ("asBinder".equals(method.getName())
                && WifiManagerRawIpcPolicy.exposeWrapperBinder(guestProcess)) {
            return this;
        }
        if (guestProcess) {
            WifiGuestStatePolicy.Decision guestStateDecision =
                    WifiGuestStatePolicy.classify(method);
            if (guestStateDecision == WifiGuestStatePolicy.Decision.LOCAL_DEFAULT
                    || guestStateDecision == WifiGuestStatePolicy.Decision.LOCAL_EMPTY) {
                ServiceContractDiagnostics.record("Wifi", method.getName(), "defaulted",
                        WifiGuestStatePolicy.reason(method.getName(), guestStateDecision));
                return WifiGuestStatePolicy.localResult(method);
            }
            if (guestStateDecision == WifiGuestStatePolicy.Decision.REJECT
                    || guestStateDecision
                            == WifiGuestStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        WifiGuestStatePolicy.reason(method.getName(), guestStateDecision));
                throw new SecurityException(
                        "Wi-Fi configuration state is unavailable to this guest");
            }
            WifiHotspotStatePolicy.Decision decision = WifiHotspotStatePolicy.classify(method);
            if (decision == WifiHotspotStatePolicy.Decision.LOCAL_DEFAULT) {
                ServiceContractDiagnostics.record("Wifi", method.getName(), "defaulted",
                        "guest_hotspot_state_not_virtualized");
                return WifiHotspotStatePolicy.localDefault(method);
            }
            if (decision == WifiHotspotStatePolicy.Decision.REJECT
                    || decision == WifiHotspotStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                boolean networkMutation = WifiHotspotStatePolicy.isNetworkMutationName(
                        method.getName());
                String reason;
                if (networkMutation) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_network_mutation_unavailable"
                            : "unsupported_wifi_network_mutation_signature";
                } else if (WifiHotspotStatePolicy.isDppCredentialSharingName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_dpp_wifi_credential_transfer_unavailable"
                            : "unsupported_dpp_wifi_signature";
                } else if (WifiHotspotStatePolicy.isPasspointIconQueryName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_passpoint_icon_broadcast_backend_unavailable"
                            : "unsupported_passpoint_icon_signature";
                } else if (WifiHotspotStatePolicy.isSubscriptionProvisioningName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_subscription_provisioning_backend_unavailable"
                            : "unsupported_wifi_subscription_provisioning_signature";
                } else if (WifiHotspotStatePolicy.isGlobalCallerHistoryName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_caller_history_backend_unavailable"
                            : "unsupported_wifi_caller_history_signature";
                } else if (WifiHotspotStatePolicy.isDiagnosticCaptureName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_diagnostic_capture_backend_unavailable"
                            : "unsupported_wifi_diagnostic_capture_signature";
                } else if (WifiHotspotStatePolicy.isGlobalPolicyStateName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_global_policy_state_backend_unavailable"
                            : "unsupported_wifi_global_policy_state_signature";
                } else if (WifiHotspotStatePolicy.isSensitiveNetworkDataName(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_sensitive_network_data_unavailable"
                            : "unsupported_wifi_sensitive_network_data_signature";
                    if (WifiHotspotStatePolicy.isMloTwtMethod(method.getName())) {
                        reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                                ? "guest_wifi_mlo_twt_backend_unavailable"
                                : "unsupported_wifi_mlo_twt_signature";
                    }
                } else if (WifiHotspotStatePolicy.isQosPolicyMutationName(method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_qos_policy_backend_unavailable"
                            : "unsupported_wifi_qos_policy_signature";
                } else if (WifiHotspotStatePolicy.isTdlsMethod(method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_tdls_backend_unavailable"
                            : "unsupported_wifi_tdls_signature";
                } else if (WifiHotspotStatePolicy.isInterfaceImpactMethod(
                        method.getName())) {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_wifi_interface_impact_backend_unavailable"
                            : "unsupported_wifi_interface_impact_signature";
                } else {
                    reason = decision == WifiHotspotStatePolicy.Decision.REJECT
                            ? "guest_hotspot_credentials_or_state_unavailable"
                            : "unknown_hotspot_signature";
                }
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected", reason);
                throw new SecurityException("Wi-Fi host state is unavailable to this guest");
            }
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (WifiManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Wifi", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Wi-Fi transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    protected Object getWho() {
        return getServiceInterface(Context.WIFI_SERVICE, "android.net.wifi.IWifiManager");
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.WIFI_SERVICE);
        // API 31–37 cache WifiManager per Context. An instance created before the
        // service-cache replacement keeps its original IWifiManager otherwise.
        cachedManager = NexBoxCore.getContext().getSystemService(Context.WIFI_SERVICE);
        if (cachedManager != null) {
            try {
                FrameworkMemberAccess.Member.WIFI_MANAGER_SERVICE.write(cachedManager, proxyInvocation);
                if (FrameworkMemberAccess.Member.WIFI_MANAGER_SERVICE.read(cachedManager) != proxyInvocation) {
                    throw new IllegalStateException("WifiManager cache read-back failed");
                }
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update WifiManager service cache", failure);
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        if (!isServiceCacheReplaced(Context.WIFI_SERVICE)) return true;
        try {
            return cachedManager != null
                    && FrameworkMemberAccess.Member.WIFI_MANAGER_SERVICE.read(cachedManager) != getProxyInvocation();
        } catch (ReflectiveOperationException failure) { return true; }
    }

    @ProxyMethods({
            "getWifiActivityEnergyInfoAsync",
            "getChannelData",
            "registerSubsystemRestartCallback",
            "unregisterSubsystemRestartCallback",
            "addWifiStateChangedListener",
            "removeWifiStateChangedListener",
            "addWifiNetworkStateChangedListener",
            "removeWifiNetworkStateChangedListener",
            "registerDriverCountryCodeChangedListener",
            "unregisterDriverCountryCodeChangedListener",
            "addOnWifiUsabilityStatsListener",
            "removeOnWifiUsabilityStatsListener",
            "registerSuggestionConnectionStatusListener",
            "unregisterSuggestionConnectionStatusListener",
            "addSuggestionUserApprovalStatusListener",
            "removeSuggestionUserApprovalStatusListener",
            "startLocalOnlyHotspot",
            "stopLocalOnlyHotspot",
            "registerLocalOnlyHotspotSoftApCallback",
            "unregisterLocalOnlyHotspotSoftApCallback",
            "startWatchLocalOnlyHotspot",
            "stopWatchLocalOnlyHotspot",
            "startTetheredHotspotRequest",
            "registerNetworkRequestMatchCallback",
            "unregisterNetworkRequestMatchCallback",
            "registerCoexCallback",
            "unregisterCoexCallback",
            "registerSoftApCallback",
            "unregisterSoftApCallback",
            "addRestrictAutoJoinToSubIdCallback",
            "removeRestrictAutoJoinToSubIdCallback",
            "addWifiLowLatencyLockListener",
            "removeWifiLowLatencyLockListener",
            "registerTrafficStateCallback",
            "unregisterTrafficStateCallback",
            "addWifiVerboseLoggingStatusChangedListener",
            "removeWifiVerboseLoggingStatusChangedListener",
            "addLocalOnlyDisconnectionStatusListener",
            "removeLocalOnlyDisconnectionStatusListener",
            "addLocalOnlyConnectionStatusListener",
            "removeLocalOnlyConnectionStatusListener",
            "setExternalPnoScanRequest",
            "clearExternalPnoScanRequest",
            "setWifiConnectedNetworkScorer",
            "clearWifiConnectedNetworkScorer"})
    public static class GuestAsyncCallbacks extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);

            String methodName = method.getName();
            if (WifiAsyncCallbackPolicy.isRegistrationName(methodName)) {
                if (!WifiAsyncCallbackPolicy.isKnownRegistrationSignature(method)) {
                    ServiceContractDiagnostics.record("Wifi", methodName, "rejected",
                            "unknown_callback_registration_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest Wi-Fi callback registration signature");
                }
                ServiceContractDiagnostics.record("Wifi", methodName, "rejected",
                        "virtual_callback_backend_unavailable");
                throw new UnsupportedOperationException(
                        "Guest Wi-Fi callback registration requires a virtual relay");
            }
            if (WifiAsyncCallbackPolicy.isCleanupName(methodName)) {
                if (!WifiAsyncCallbackPolicy.isKnownCleanupSignature(method)) {
                    ServiceContractDiagnostics.record("Wifi", methodName, "rejected",
                            "unknown_callback_cleanup_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest Wi-Fi callback cleanup signature");
                }
                if (WifiAsyncCallbackPolicy.isGuestLocalNoOpCleanup(method)) {
                    ServiceContractDiagnostics.record("Wifi", methodName, "defaulted",
                            "stopLocalOnlyHotspot".equals(methodName)
                                    || "stopWatchLocalOnlyHotspot".equals(methodName)
                                    ? "guest_hotspot_session_not_virtualized"
                                    : "guest_callback_owner_not_tracked");
                    return null;
                }
                if (!WifiAsyncCallbackPolicy.isLocalCleanupCallback(method, args)) {
                    ServiceContractDiagnostics.record("Wifi", methodName, "rejected",
                            "callback_not_local");
                    throw new SecurityException(
                            "Wi-Fi callback cleanup must target a local callback");
                }
                ServiceContractDiagnostics.record("Wifi", methodName, "defaulted",
                        "guest_callback_owner_not_tracked");
                return null;
            }
            ServiceContractDiagnostics.record("Wifi", methodName, "unsupported",
                    "unknown_async_callback_method");
            throw new UnsupportedOperationException(
                    "Unsupported guest Wi-Fi callback method");
        }
    }

    @ProxyMethod("registerScanResultsCallback")
    public static class RegisterScanResultsCallback extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            requireScanResultsCallbackSignature(method);
            if (WifiCallPolicy.shouldRejectGuestScanResultsRegistration(method.getName(), true)) {
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "virtual_callback_backend_unavailable");
                throw new UnsupportedOperationException(
                        "Guest Wi-Fi scan-results callbacks require a virtual relay");
            }
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
            requireLocalScanResultsCallback(method, args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("unregisterScanResultsCallback")
    public static class UnregisterScanResultsCallback extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            requireScanResultsCallbackSignature(method);
            requireLocalScanResultsCallback(method, args);
            ServiceContractDiagnostics.record("Wifi", method.getName(), "defaulted",
                    "guest_callback_owner_not_tracked");
            return null;
        }
    }

    @ProxyMethod("setWifiEnabled")
    public static class SetWifiEnabled extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestSetWifiEnabledSignature(method);
                WifiCallIdentity.requireSetWifiEnabledArguments(method, args);
                WifiCallIdentity.requireSetWifiEnabledCaller(method, args);
                WifiCallIdentity.requireHostPermission(WifiCallIdentity.CHANGE_WIFI_STATE);
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "guest_wifi_radio_control_not_virtualized");
                return false;
            }
            WifiCallIdentity.requireSetWifiEnabledSignature(method);
            WifiCallIdentity.requireSetWifiEnabledCaller(method, args);
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.CHANGE_WIFI_STATE);
            if (!WifiCallIdentity.guestMayToggleWifi()) return false;
            return method.invoke(who, WifiCallIdentity.setWifiEnabledArguments(method, args));
        }
    }

    @ProxyMethod("startScan")
    public static class StartScan extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestHostObservationCall(method, args);
                WifiCallIdentity.requireHostPermission(WifiCallIdentity.CHANGE_WIFI_STATE);
                WifiCallIdentity.requireLocationAccess();
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "guest_wifi_scan_backend_unavailable");
                return false;
            }
            WifiCallIdentity.requireStartScanSignature(method);
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.CHANGE_WIFI_STATE);
            WifiCallIdentity.requireLocationAccess();
            Object[] mapped = callerIdentity(method, args);
            try {
                Object result = method.invoke(who, mapped);
                Slog.dLazy("SystemIdentity", () -> "action=wifi.startScan stage=returned result=" + result);
                return result;
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                Slog.dLazy("SystemIdentity", () -> "action=wifi.startScan stage=failed reason="
                        + cause.getClass().getSimpleName());
                throw cause;
            }
        }
    }

    @ProxyMethod("getScanResults")
    public static class GetScanResults extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestHostObservationCall(method, args);
                WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
                WifiCallIdentity.requireLocationAccess();
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "guest_wifi_scan_results_backend_unavailable");
                throw new SecurityException("Guest Wi-Fi scan results are unavailable");
            }
            WifiCallIdentity.requireScanResultsSignature(method);
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
            WifiCallIdentity.requireLocationAccess();
            return method.invoke(who, callerIdentity(method, args));
        }
    }

    @ProxyMethod("getDhcpInfo")
    public static class GetDhcpInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestHostObservationCall(method, args);
                WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "guest_wifi_dhcp_info_backend_unavailable");
                throw new SecurityException("Guest Wi-Fi DHCP information is unavailable");
            }
            WifiCallIdentity.requireDhcpInfoSignature(method);
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
            return method.invoke(who, callerIdentity(method, args));
        }
    }

    private static void requireScanResultsCallbackSignature(Method method) {
        String[] typeNames = parameterTypeNames(method);
        if (!WifiCallPolicy.isScanResultsCallbackSignature(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), typeNames)) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "unsupported",
                    "unknown_scan_results_callback_signature");
            throw new UnsupportedOperationException("Unsupported Wi-Fi scan-results callback signature");
        }
    }

    private static void requireLocalScanResultsCallback(Method method, Object[] args) {
        final String descriptor = "android.net.wifi.IScanResultsCallback";
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (args == null || args.length != parameterTypes.length || args.length != 1
                || !descriptor.equals(parameterTypes[0].getName())
                || !(args[0] instanceof IInterface)) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "unsupported_scan_results_callback");
            throw new UnsupportedOperationException(
                    "Unsupported Wi-Fi scan-results callback signature");
        }
        IInterface callback = (IInterface) args[0];
        IBinder binder = callback.asBinder();
        if (!(binder instanceof Binder) || !binder.isBinderAlive()
                || !descriptor.equals(safeDescriptor(binder))
                || binder.queryLocalInterface(descriptor) != callback) {
            ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                    "scan_results_callback_not_local");
            throw new SecurityException(
                    "Wi-Fi scan-results callback must belong to the current guest process");
        }
        if ("registerScanResultsCallback".equals(method.getName())) {
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                        "guest_generation_unavailable");
                throw new SecurityException("Wi-Fi guest generation is unavailable");
            }
        }
    }

    private static String safeDescriptor(IBinder binder) {
        try {
            return binder.getInterfaceDescriptor();
        } catch (RemoteException failure) {
            return null;
        }
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] typeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            typeNames[index] = parameterTypes[index].getName();
        }
        return typeNames;
    }

    private static Object[] callerIdentity(Method method, Object[] args) {
        Class<?>[] types = method.getParameterTypes();
        if (args != null && args.length == types.length && (types.length == 1 || types.length == 2)
                && types[0] == String.class && (types.length == 1 || types[1] == String.class)) {
            return SystemCallIdentity.packageArguments(args, 0, types.length == 2 ? 1 : -1,
                    "wifi." + method.getName());
        }
        return args;
    }

    @ProxyMethod("getConnectionInfo")
    public static class GetConnectionInfo extends MethodHook {
        
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestHostObservationCall(method, args);
                WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
                boolean guestLocationAccess = WifiCallIdentity.hasLocationAccess();
                boolean spoofEnabled = DeviceSpoofManager.isCurrentProcessEnabled();
                if (!WifiCallPolicy.shouldReturnLocalConnectionInfo(
                        spoofEnabled, guestLocationAccess)) {
                    ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                            "guest_wifi_connection_info_backend_unavailable");
                    throw new SecurityException("Guest Wi-Fi connection information is unavailable");
                }
                WifiInfo simulated = new WifiInfo.Builder().build();
                BRWifiInfo.get(simulated)._set_mBSSID("ac:62:5a:82:65:c4");
                BRWifiInfo.get(simulated)._set_mWifiSsid(
                        BRWifiSsid.get().createFromAsciiEncoded("NexBox_Wifi"));
                BRWifiInfo.get(simulated)._set_mMacAddress(DeviceSpoofManager.getMacForCurrentUser());
                ServiceContractDiagnostics.record("Wifi", method.getName(), "defaulted",
                        "guest_device_profile_wifi_info");
                return simulated;
            }
            WifiCallIdentity.requireWifiInfoSignature(method);
            WifiCallIdentity.requireHostPermission(WifiCallIdentity.ACCESS_WIFI_STATE);
            boolean guestLocationAccess = WifiCallIdentity.hasLocationAccess();
            // Only known caller-package layouts: never rewrite an arbitrary vendor argument.
            Object[] mapped = callerIdentity(method, args);
            WifiInfo wifiInfo;
            try {
                wifiInfo = (WifiInfo) method.invoke(who, mapped);
            } catch (InvocationTargetException failure) {
                // Keep real system permission failures catchable by the guest.
                throw failure.getCause() == null ? failure : failure.getCause();
            }
            if (wifiInfo == null) return null;
            boolean spoofEnabled = DeviceSpoofManager.isCurrentProcessEnabled();
            if (!guestLocationAccess) return WifiCallIdentity.redactedCopy(wifiInfo);
            if (spoofEnabled) {
                WifiInfo copy = WifiCallIdentity.spoofSafeCopy(wifiInfo);
                BRWifiInfo.get(copy)._set_mBSSID("ac:62:5a:82:65:c4");
                BRWifiInfo.get(copy)._set_mWifiSsid(BRWifiSsid.get().createFromAsciiEncoded("NexBox_Wifi"));
                BRWifiInfo.get(copy)._set_mMacAddress(DeviceSpoofManager.getMacForCurrentUser());
                return copy;
            }
            return wifiInfo;
        }

        public static String intIP2StringIP(int ip) {
            return (ip & 0xFF) + "." +
                    ((ip >> 8) & 0xFF) + "." +
                    ((ip >> 16) & 0xFF) + "." +
                    (ip >> 24 & 0xFF);
        }

        public static int ip2Int(String ipString) {
            
            String[] ipSlices = ipString.split("\\.");
            int rs = 0;
            for (int i = 0; i < ipSlices.length; i++) {
                
                int intSlice = Integer.parseInt(ipSlices[i]) << 8 * i;
                
                rs = rs | intSlice;
            }
            return rs;
        }
    }

    @ProxyMethod("getFactoryMacAddresses")
    public static class GetFactoryMacAddresses extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                WifiCallIdentity.requireGuestHostObservationCall(method, args);
                WifiCallIdentity.requireHostPermission("android.permission.NETWORK_SETTINGS");
                if (!DeviceSpoofManager.isCurrentProcessEnabled()) {
                    ServiceContractDiagnostics.record("Wifi", method.getName(), "rejected",
                            "guest_wifi_factory_mac_backend_unavailable");
                    throw new SecurityException("Guest factory Wi-Fi address is unavailable");
                }
                ServiceContractDiagnostics.record("Wifi", method.getName(), "defaulted",
                        "guest_device_profile_mac");
                return new String[]{DeviceSpoofManager.getMacForCurrentUser()};
            }
            if (!DeviceSpoofManager.isCurrentProcessEnabled()) return method.invoke(who, args);
            return new String[]{DeviceSpoofManager.getMacForCurrentUser()};
        }
    }
}
