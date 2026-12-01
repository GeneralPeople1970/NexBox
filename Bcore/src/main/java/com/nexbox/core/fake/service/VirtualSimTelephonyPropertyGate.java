package com.nexbox.core.fake.service;

import android.telephony.TelephonyManager;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.device.DeviceSpoofManager;
import com.nexbox.core.fake.device.SimProfile;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

public final class VirtualSimTelephonyPropertyGate {
    private static final Set<Method> INSTALLED_METHODS = ConcurrentHashMap.newKeySet();
    private static volatile boolean installAttempted;

    private VirtualSimTelephonyPropertyGate() { }

    public static synchronized void installForGuest() {
        if (!NexBoxCore.get().isGuestProcess() || installAttempted) return;
        installAttempted = true;

        int found = 0;
        boolean complete = true;
        for (Method method : TelephonyManager.class.getDeclaredMethods()) {
            if (!VirtualSimTelephonyPropertyPolicy.isManagedName(method.getName())) continue;
            found++;
            if (!install(method)) complete = false;
        }
        if (found == 0) complete = false;
        ServiceContractDiagnostics.record("Telephony", "VirtualSimTelephonyPropertyGate",
                complete ? "installed" : "partial",
                complete ? "virtual_property_getters_gated" : "framework_hook_install_incomplete");
    }

    private static boolean install(Method method) {
        synchronized (INSTALLED_METHODS) {
            if (INSTALLED_METHODS.contains(method)) return true;
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook(Integer.MAX_VALUE) {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        if (!NexBoxCore.get().isGuestProcess()
                                || !DeviceSpoofManager.isCurrentProcessEnabled()) {
                            return;
                        }
                        SimProfile profile =
                                DeviceSpoofManager.getCurrentProfile().simProfile;
                        if (!profile.enabled) return;

                        VirtualSimTelephonyPropertyPolicy.Value value =
                                VirtualSimTelephonyPropertyPolicy.classify(
                                        param.method instanceof Method ? (Method) param.method : null);
                        if (value == VirtualSimTelephonyPropertyPolicy.Value.UNSUPPORTED) {
                            ServiceContractDiagnostics.record("Telephony", method.getName(),
                                    "rejected", "unsupported_virtual_sim_property_signature");
                            param.setThrowable(new UnsupportedOperationException(
                                    "Unsupported virtual SIM telephony property getter"));
                            return;
                        }
                        if (value == VirtualSimTelephonyPropertyPolicy.Value.NONE) return;
                        if (value
                                == VirtualSimTelephonyPropertyPolicy.Value.CALL_STATE_UNAVAILABLE) {
                            if (param.method instanceof Method) {
                                TelephonyCallIdentity.requireHostPermissionAccess(
                                        (Method) param.method,
                                        TelephonyPermissionPolicy.READ_PHONE_STATE);
                            }
                            ServiceContractDiagnostics.record("Telephony", method.getName(),
                                    "rejected", "guest_virtual_call_state_backend_unavailable");
                            param.setThrowable(new SecurityException(
                                    "Guest virtual SIM call state is unavailable"));
                            return;
                        }
                        if (value == VirtualSimTelephonyPropertyPolicy.Value.MODEM_COUNT) {
                            param.setResult(Math.max(1, profile.cards.size()));
                            return;
                        }
                        if (value == VirtualSimTelephonyPropertyPolicy.Value.MULTI_SIM_ENABLED) {
                            param.setResult(profile.cards.size() > 1);
                            return;
                        }
                        if (!VirtualSimTelephonyPropertyPolicy.hasPhoneIndexArguments(param.args)) {
                            ServiceContractDiagnostics.record("Telephony", method.getName(),
                                    "rejected", "malformed_virtual_sim_property_arguments");
                            param.setThrowable(new IllegalArgumentException(
                                    "Invalid virtual SIM property query"));
                            return;
                        }

                        int identifier = (Integer) param.args[0];
                        SimProfile.Card card = VirtualSimTelephonyPropertyPolicy
                                .usesSubscriptionId(value)
                                ? profile.cardForSubscription(identifier)
                                : profile.cardForSlot(identifier);
                        param.setResult(localValue(value, card));
                    }
                });
                INSTALLED_METHODS.add(method);
                return true;
            } catch (RuntimeException | LinkageError failure) {
                ServiceContractDiagnostics.record("Telephony", method.getName(), "partial",
                        "framework_hook_install_failed");
                return false;
            }
        }
    }

    private static Object localValue(VirtualSimTelephonyPropertyPolicy.Value value,
            SimProfile.Card card) {
        if (value == VirtualSimTelephonyPropertyPolicy.Value.NETWORK_ROAMING) {
            return card != null && card.roaming;
        }
        if (card == null) return "";
        switch (value) {
            case NETWORK_OPERATOR:
                return card.network.numeric();
            case NETWORK_OPERATOR_NAME:
                return card.network.name;
            case SIM_OPERATOR_NUMERIC:
                return card.home.numeric();
            case SIM_OPERATOR_NAME:
                return card.home.name;
            case SIM_COUNTRY_ISO:
                return card.home.countryIso;
            default:
                throw new UnsupportedOperationException(
                        "Unsupported virtual SIM property result");
        }
    }
}
