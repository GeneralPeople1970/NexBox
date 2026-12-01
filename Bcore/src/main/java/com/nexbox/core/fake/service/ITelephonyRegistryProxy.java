package com.nexbox.core.fake.service;

import java.lang.reflect.Method;

import android.os.Parcel;
import android.os.RemoteException;

import black.android.os.BRServiceManager;
import black.com.android.internal.telephony.BRITelephonyRegistryStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;


public class ITelephonyRegistryProxy extends BinderInvocationStub {
    public ITelephonyRegistryProxy() {
        super(BRServiceManager.get().getService("telephony.registry"));
    }

    @Override
    protected Object getWho() {
        return BRITelephonyRegistryStub.get().asInterface(BRServiceManager.get().getService("telephony.registry"));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("telephony.registry");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && NexBoxCore.get().isGuestProcess()) return this;
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (TelephonyRegistryCallPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record(
                    "TelephonyRegistry", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest TelephonyRegistry transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("listenForSubscriber")
    public static class ListenForSubscriber extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            rejectUnsupportedGuestPhoneStateRegistration(method, args);
            TelephonyRegistryCallPolicy.rewriteLegacyPackage(method, args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("listen")
    public static class Listen extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            rejectUnsupportedGuestPhoneStateRegistration(method, args);
            TelephonyRegistryCallPolicy.rewriteLegacyPackage(method, args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("listenWithEventList")
    public static class ListenWithEventList extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            rejectUnsupportedGuestPhoneStateRegistration(method, args);
            TelephonyRegistryCallPolicy.rewriteEventListPackage(method, args);
            try {
                return method.invoke(who, args);
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                if (TelephonyRegistryCallPolicy.shouldRecordRegistrationFailure(
                        method.getName(), cause) && NexBoxCore.get().isGuestProcess()) {
                    ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                            "rejected", "system_registration_rejected");
                }
                throw cause;
            }
        }
    }

    @ProxyMethod("listenWithEventListForSubscriber")
    public static class ListenWithEventListForSubscriber extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            rejectUnsupportedGuestPhoneStateRegistration(method, args);
            TelephonyRegistryCallPolicy.rewriteEventListPackage(method, args);
            try {
                return method.invoke(who, args);
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                if (TelephonyRegistryCallPolicy.shouldRecordRegistrationFailure(
                        method.getName(), cause) && NexBoxCore.get().isGuestProcess()) {
                    ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                            "rejected", "system_registration_rejected");
                }
                throw cause;
            }
        }
    }

    @ProxyMethod("addOnSubscriptionsChangedListener")
    public static class AddOnSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return TelephonySubscriptionListenerRelay.invokeAdd(who, method, args);
        }
    }

    @ProxyMethod("removeOnSubscriptionsChangedListener")
    public static class RemoveOnSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return TelephonySubscriptionListenerRelay.invokeRemove(who, method, args);
        }
    }

    @ProxyMethod("addOnOpportunisticSubscriptionsChangedListener")
    public static class AddOnOpportunisticSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return TelephonySubscriptionListenerRelay.invokeAdd(who, method, args);
        }
    }

    @ProxyMethod("removeOnOpportunisticSubscriptionsChangedListener")
    public static class RemoveOnOpportunisticSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return TelephonySubscriptionListenerRelay.invokeRemove(who, method, args);
        }
    }

    @ProxyMethods({
            "addSatelliteStateChangeListener", "removeSatelliteStateChangeListener",
            "addCarrierPrivilegesCallback", "removeCarrierPrivilegesCallback",
            "addCarrierConfigChangeListener", "removeCarrierConfigChangeListener"
    })
    public static class GuestStateListeners extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            TelephonyRegistryCallPolicy.StateListenerDecision decision =
                    TelephonyRegistryCallPolicy.classifyStateListener(
                            method.getDeclaringClass().getName(), method.getName(),
                            method.getReturnType().getName(), parameterTypes);
            if (!NexBoxCore.get().isGuestProcess()
                    || decision == TelephonyRegistryCallPolicy.StateListenerDecision.NONE) {
                return method.invoke(who, args);
            }
            if (decision == TelephonyRegistryCallPolicy.StateListenerDecision.REMOVAL_LOCAL) {
                ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                        "cleaned", "guest_state_listener_local_only");
                return null;
            }
            String reason = decision
                    == TelephonyRegistryCallPolicy.StateListenerDecision.REGISTRATION_UNAVAILABLE
                    ? "virtual_state_listener_backend_unavailable"
                    : "unsupported_state_listener_signature";
            ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                    "rejected", reason);
            throw new UnsupportedOperationException(
                    "Guest telephony state listener backend is unavailable");
        }
    }

    private static void rejectUnsupportedGuestPhoneStateRegistration(Method method,
            Object[] arguments) {
        if (!TelephonyRegistryCallPolicy.shouldRejectGuestPhoneStateRegistration(
                method, arguments, NexBoxCore.get().isGuestProcess())) return;
        ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                "rejected", "virtual_phone_state_callback_backend_unavailable");
        throw new UnsupportedOperationException(
                "Guest phone-state callbacks require a virtual TelephonyRegistry backend");
    }

}
