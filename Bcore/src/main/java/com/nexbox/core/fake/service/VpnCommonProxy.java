package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.List;

import black.com.android.internal.net.BRVpnConfig;
import black.com.android.internal.net.VpnConfigContext;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.proxy.ProxyVpnService;
import com.nexbox.core.utils.MethodParameterUtils;


public class VpnCommonProxy {
    @ProxyMethods({
            "getVpnConfig", "getLegacyVpnInfo", "getAlwaysOnVpnPackage",
            "isVpnLockdownEnabled", "isAlwaysOnVpnPackageSupported",
            "getVpnLockdownAllowlist", "getAppExclusionList",
            "getFromVpnProfileStore", "listFromVpnProfileStore",
            "putIntoVpnProfileStore", "removeFromVpnProfileStore",
            "setAlwaysOnVpnPackage", "setAppExclusionList", "startLegacyVpn",
            "factoryReset", "updateLockdownVpn"
    })
    public static class GuestVpnManagerState extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            VpnManagerStatePolicy.Decision decision = VpnManagerStatePolicy.classify(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), parameterTypes);
            if (decision == VpnManagerStatePolicy.Decision.ALLOW) {
                return method.invoke(who, args);
            }
            if (decision == VpnManagerStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("VpnManager", method.getName(), "rejected",
                        "unsupported_vpn_manager_state_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest VPN manager state signature");
            }
            if (decision == VpnManagerStatePolicy.Decision.REJECT_MUTATION) {
                ServiceContractDiagnostics.record("VpnManager", method.getName(), "rejected",
                        "guest_vpn_manager_mutation_backend_unavailable");
                throw new SecurityException("VPN manager mutation is unavailable in this guest");
            }
            String reason = "guest_vpn_manager_state_unavailable";
            ServiceContractDiagnostics.record("VpnManager", method.getName(), "filtered", reason);
            if (decision == VpnManagerStatePolicy.Decision.EMPTY_STRINGS) {
                return new String[0];
            }
            if (decision == VpnManagerStatePolicy.Decision.FALSE_VALUE) {
                return Boolean.FALSE;
            }
            return null;
        }
    }

    @ProxyMethod("setVpnPackageAuthorization")
    public static class setVpnPackageAuthorization extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                rejectGuestVpnOperation(method, "virtual_authorization_unsupported",
                        "Guest VPN package authorization is unsupported");
            }
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("prepareVpn")
    public static class PrepareVpn extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                rewriteGuestPrepareVpn(method, args);
                return method.invoke(who, args);
            }
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    private static void rewriteGuestPrepareVpn(Method method, Object[] args) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (method.getReturnType() != boolean.class || parameterTypes.length != 3
                || parameterTypes[0] != String.class || parameterTypes[1] != String.class
                || parameterTypes[2] != int.class || args == null || args.length != 3
                || (!(args[0] instanceof String) && args[0] != null)
                || (!(args[1] instanceof String) && args[1] != null)
                || !(args[2] instanceof Integer)) {
            rejectGuestVpnOperation(method, "unsupported_prepare_signature",
                    "Unsupported guest VPN prepare signature");
        }

        String guestPackage = BActivityThread.getAppPackageName();
        String hostPackage = NexBoxCore.getHostPkg();
        String oldPackage = (String) args[0];
        String newPackage = (String) args[1];
        if (guestPackage == null || guestPackage.isEmpty()
                || hostPackage == null || hostPackage.isEmpty()
                || (oldPackage == null && newPackage == null)
                || (oldPackage != null && !guestPackage.equals(oldPackage))
                || (newPackage != null && !guestPackage.equals(newPackage))) {
            rejectGuestVpnOperation(method, "package_not_owned_by_current_guest",
                    "VPN package must match the current guest");
        }
        if ((Integer) args[2] != NexBoxCore.getHostUserId()) {
            rejectGuestVpnOperation(method, "host_user_mismatch",
                    "VPN prepare must use the host Android user");
        }

        args[0] = oldPackage == null ? null : hostPackage;
        args[1] = newPackage == null ? null : hostPackage;
    }

    private static void rejectGuestVpnOperation(Method method, String reason, String message) {
        ServiceContractDiagnostics.record("VpnManager", method.getName(), "rejected", reason);
        throw new SecurityException(message);
    }

    @ProxyMethod("establishVpn")
    public static class establishVpn extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            VpnConfigContext vpnConfigContext = BRVpnConfig.get(args[0]);
            vpnConfigContext._set_user(ProxyVpnService.class.getName());

            handlePackage(vpnConfigContext.allowedApplications());
            handlePackage(vpnConfigContext.disallowedApplications());
            return method.invoke(who, args);
        }

        private void handlePackage(List<String> applications) {
            if (applications == null)
                return;
            if (applications.contains(BActivityThread.getAppPackageName())) {
                applications.add(NexBoxCore.getHostPkg());
            }
        }
    }

}
