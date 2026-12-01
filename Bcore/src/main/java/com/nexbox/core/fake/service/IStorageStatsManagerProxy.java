package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.app.usage.BRIStorageStatsManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.hook.BinderInvocationStub;

public class IStorageStatsManagerProxy extends BinderInvocationStub {

    public IStorageStatsManagerProxy() {
        super(BRServiceManager.get().getService(Context.STORAGE_STATS_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIStorageStatsManagerStub.get().asInterface(BRServiceManager.get().getService(Context.STORAGE_STATS_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.STORAGE_STATS_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (method.getDeclaringClass() == Object.class) return super.invoke(proxy, method, args);
        if (!NexBoxCore.get().isGuestProcess()) return super.invoke(proxy, method, args);

        if (!StorageStatsCallPolicy.isDeviceGlobalQuery(method)) {
            ServiceContractDiagnostics.record("StorageStats", method.getName(),
                    "rejected", "virtual_owner_statistics_unavailable");
            throw new SecurityException("Guest storage-owner statistics are unavailable");
        }

        AppConfig appConfig = BActivityThread.getAppConfig();
        if (appConfig == null || appConfig.packageName == null || appConfig.packageName.isEmpty()) {
            ServiceContractDiagnostics.record("StorageStats", method.getName(),
                    "rejected", "guest_identity_unavailable");
            throw new SecurityException("A bound guest identity is required for storage queries");
        }
        Object[] mapped;
        try {
            mapped = StorageStatsCallPolicy.mapDeviceGlobalQueryArguments(
                    method, args, appConfig.packageName, NexBoxCore.getHostPkg());
        } catch (SecurityException | IllegalArgumentException invalid) {
            ServiceContractDiagnostics.record("StorageStats", method.getName(),
                    "rejected", "invalid_guest_identity");
            throw invalid;
        }
        return super.invoke(proxy, method, mapped);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (StorageStatsRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "StorageStats", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest StorageStats transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
