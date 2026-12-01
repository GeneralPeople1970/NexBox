package com.nexbox.core.fake.service;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import android.os.Parcel;
import android.os.RemoteException;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

/** BiometricManager and new BiometricPrompt instances retain the real system auth flow. */
public final class IAuthServiceProxy extends BinderInvocationStub {
    private static final String SERVICE = "auth";

    private Object cachedManager;

    public IAuthServiceProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(SERVICE, "android.hardware.biometrics.IAuthService");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        cachedManager = NexBoxCore.getContext().getSystemService("biometric");
        if (cachedManager != null) {
            try {
                FrameworkMemberAccess.Member.BIOMETRIC_MANAGER_SERVICE.write(cachedManager, proxy);
                if (FrameworkMemberAccess.Member.BIOMETRIC_MANAGER_SERVICE.read(cachedManager) != proxy)
                    throw new IllegalStateException("Biometric cache read-back failed");
            }
            catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update biometric service cache", failure);
            }
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            return cachedManager != null && FrameworkMemberAccess.Member.BIOMETRIC_MANAGER_SERVICE.read(cachedManager) != getProxyInvocation();
        } catch (ReflectiveOperationException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (BiometricRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "AuthService", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest biometric service transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        Object[] request = args;
        if (NexBoxCore.get().isGuestProcess() && method.getDeclaringClass() != Object.class) {
            if (BActivityThread.getAppConfig() == null) {
                throw new SecurityException("A bound guest biometric caller is required");
            }
            request = BiometricCallIdentity.map(false, method, args);
        }
        try { return method.invoke(getBase(), request); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }
}
