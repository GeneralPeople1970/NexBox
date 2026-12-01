package com.nexbox.core.fake.service;

import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

/** Preserve Android's real permission/AppOps delivery contract and paired finish calls. */
public final class IPermissionCheckerProxy extends BinderInvocationStub {
    private static final String SERVICE = "permission_checker";

    public IPermissionCheckerProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(SERVICE, "android.permission.IPermissionChecker");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        Object manager = NexBoxCore.getContext().getSystemService(SERVICE);
        if (manager == null) throw new IllegalStateException("PermissionCheckerManager unavailable");
        try {
            FrameworkMemberAccess.Member.PERMISSION_CHECKER_SERVICE.write(manager, proxy);
            if (FrameworkMemberAccess.Member.PERMISSION_CHECKER_SERVICE.read(manager) != proxy) {
                throw new IllegalStateException("Permission checker cache read-back failed");
            }
        }
        catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot update permission checker cache", failure);
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            Object manager = NexBoxCore.getContext().getSystemService(SERVICE);
            return manager == null || FrameworkMemberAccess.Member.PERMISSION_CHECKER_SERVICE.read(manager) != getProxyInvocation();
        } catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (PermissionCheckerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PermissionChecker", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest PermissionChecker transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (NexBoxCore.get().isGuestProcess() && BActivityThread.getAppConfig() != null
                && PermissionAttributionTransport.handlesChecker(method.getName())) {
            return PermissionAttributionTransport.checker(getBase(), method, args);
        }
        return super.invoke(proxy, method, args);
    }
}
