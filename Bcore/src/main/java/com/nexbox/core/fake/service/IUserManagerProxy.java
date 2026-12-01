package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

public final class IUserManagerProxy extends BinderInvocationStub {
    public IUserManagerProxy() { super(BRServiceManager.get().getService(Context.USER_SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(Context.USER_SERVICE, "android.os.IUserManager");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(Context.USER_SERVICE);
        Object manager = NexBoxCore.getContext().getSystemService(Context.USER_SERVICE);
        if (manager == null) throw new IllegalStateException("UserManager unavailable");
        try {
            FrameworkMemberAccess.Member.USER_MANAGER_SERVICE.write(manager, proxy);
            if (FrameworkMemberAccess.Member.USER_MANAGER_SERVICE.read(manager) != proxy)
                throw new IllegalStateException("UserManager cache read-back failed");
            if (NexBoxCore.get().isGuestProcess()) VirtualUserCacheIsolation.install(manager);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot update UserManager service cache", failure);
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(Context.USER_SERVICE)) return true;
        try {
            Object manager = NexBoxCore.getContext().getSystemService(Context.USER_SERVICE);
            return manager == null || FrameworkMemberAccess.Member.USER_MANAGER_SERVICE.read(manager) != getProxyInvocation();
        } catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (UserManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "UserManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest UserManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (!NexBoxCore.get().isGuestProcess() || BActivityThread.getAppConfig() == null
                || method.getDeclaringClass() == Object.class) {
            try { return method.invoke(getBase(), args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
        return VirtualUserQueries.query(method, args);
    }
}
