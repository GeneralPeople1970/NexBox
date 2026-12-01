package com.nexbox.core.fake.service;

import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.os.BRINetworkManagementServiceStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.MethodParameterUtils;


public class INetworkManagementServiceProxy extends BinderInvocationStub {
    public static final String NAME = "network_management";

    public INetworkManagementServiceProxy() {
        super(BRServiceManager.get().getService(NAME));
    }

    @Override
    protected Object getWho() {
        return BRINetworkManagementServiceStub.get().asInterface(BRServiceManager.get().getService(NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(NAME);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && NetworkManagementRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (NetworkManagementCallPolicy.shouldRejectGuestUidPolicyMutation(
                method, NexBoxCore.get().isGuestProcess())) {
            com.nexbox.core.entity.AppConfig owner = com.nexbox.core.app.BActivityThread.getAppConfig();
            if (owner != null && NetworkManagementCallPolicy.isLocalCleartextReset(method, args,
                    owner.buid, com.nexbox.core.core.system.user.BUserHandle.getUid(owner.userId,
                            com.nexbox.core.core.system.user.BUserHandle.getAppId(owner.buid)),
                    NexBoxCore.getHostUid())) {
                VirtualUserQueries.current();
                com.nexbox.core.utils.Slog.d("NetworkManagement",
                        "method=setUidCleartextNetworkPolicy stage=localDefault reason=guest_cleartext_kernel_policy_not_shared");
                return null;
            }
            boolean supported = NetworkManagementCallPolicy.isSupportedUidPolicyMutation(method);
            ServiceContractDiagnostics.record(
                    "NetworkManagement", method.getName(), "rejected",
                    supported ? "guest_uid_policy_backend_unavailable"
                            : "guest_uid_policy_signature_unsupported");
            throw new SecurityException("Guest UID-specific network policies are unavailable");
        }
        if (NetworkManagementCallPolicy.shouldRejectGuestUidPolicyQuery(
                method, NexBoxCore.get().isGuestProcess())) {
            boolean supported = NetworkManagementCallPolicy.isSupportedUidPolicyQuery(method);
            ServiceContractDiagnostics.record(
                    "NetworkManagement", method.getName(), "rejected",
                    supported ? "virtual_uid_network_policy_unavailable"
                            : "guest_uid_policy_signature_unsupported");
            throw new SecurityException("Per-guest network policy state is unavailable");
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (NetworkManagementRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "NetworkManagement", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest NetworkManagement transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("getNetworkStatsUidDetail")
    public static class getNetworkStatsUidDetail extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                ServiceContractDiagnostics.record(
                        "NetworkManagement", method.getName(), "rejected",
                        "virtual_uid_network_stats_unavailable");
                throw new SecurityException(
                        "Per-guest network statistics are unavailable");
            }
            MethodParameterUtils.replaceFirstUid(args);
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }
}
