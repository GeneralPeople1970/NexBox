package com.nexbox.core.fake.service;


import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;


public class ISystemUpdateProxy extends BinderInvocationStub {
    private Object cachedManager;
    public ISystemUpdateProxy() {
        super(BRServiceManager.get().getService("system_update"));
    }

    @Override
    protected Object getWho() {
        return getServiceInterface("system_update", "android.os.ISystemUpdateManager");
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("system_update");
        cachedManager = NexBoxCore.getContext().getSystemService("system_update");
        if (cachedManager != null) {
            try {
                FrameworkMemberAccess.Member.SYSTEM_UPDATE_MANAGER_SERVICE.write(cachedManager, proxyInvocation);
                if (FrameworkMemberAccess.Member.SYSTEM_UPDATE_MANAGER_SERVICE.read(cachedManager) != proxyInvocation)
                    throw new IllegalStateException("SystemUpdateManager cache read-back failed");
            }
            catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update SystemUpdateManager service cache", failure);
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        if (!isServiceCacheReplaced("system_update")) return true;
        try {
            return cachedManager != null && FrameworkMemberAccess.Member.SYSTEM_UPDATE_MANAGER_SERVICE.read(cachedManager) != getProxyInvocation();
        } catch (ReflectiveOperationException failure) { return true; }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && SystemUpdateRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (SystemUpdateRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "SystemUpdate", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest system-update transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
