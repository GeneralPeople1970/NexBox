package com.nexbox.core.fake.service;

import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import black.android.app.BRActivityThread;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

public final class IPermissionManagerProxy extends BinderInvocationStub {
    private static final String SERVICE = "permissionmgr";

    public IPermissionManagerProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(SERVICE, "android.permission.IPermissionManager");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        BRActivityThread.getWithException()._set_sPermissionManager(proxy);
        Object manager = NexBoxCore.getContext().getSystemService("permission");
        if (manager == null) throw new IllegalStateException("PermissionManager unavailable");
        try {
            FrameworkMemberAccess.Member.PERMISSION_MANAGER_SERVICE.write(manager, proxy);
            if (FrameworkMemberAccess.Member.PERMISSION_MANAGER_SERVICE.read(manager) != proxy) {
                throw new IllegalStateException("Permission manager cache read-back failed");
            }
        }
        catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot update permission manager cache", failure);
        }
        GuestPermissionChecks.configureGuestPermissionCaches();
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            Object manager = NexBoxCore.getContext().getSystemService("permission");
            return manager == null || FrameworkMemberAccess.Member.PERMISSION_MANAGER_SERVICE.read(manager) != getProxyInvocation();
        } catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    public void ensureGuestPermissionCacheIsolation() {
        if (NexBoxCore.get().isGuestProcess()) {
            GuestPermissionChecks.configureGuestPermissionCaches();
        }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (PermissionManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PermissionManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest PermissionManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if ("asBinder".equals(name)) return this;
        if (NexBoxCore.get().isGuestProcess()
                && PermissionChangeListenerPolicy.isListenerMethod(name)) {
            if (!PermissionChangeListenerPolicy.isSupportedListenerMethod(method)) {
                PermissionChangeListenerPolicy.rejectUnknownSignature("PermissionManager", name);
            }
            if (PermissionChangeListenerPolicy.isRegistration(name)) {
                PermissionChangeListenerPolicy.rejectGuestRegistration("PermissionManager", name);
            }
            PermissionChangeListenerPolicy.ignoreGuestRemoval("PermissionManager", name);
            return null;
        }
        if (NexBoxCore.get().isGuestProcess()
                && PermissionMetadataQueries.isPolicyStateQuery(name)) {
            return PermissionMetadataQueries.query(getBase(), method, args);
        }
        if (NexBoxCore.get().isGuestProcess() && BActivityThread.getAppConfig() != null) {
            if (PermissionAttributionTransport.handlesManager(name)) {
                return PermissionAttributionTransport.manager(getBase(), method, args);
            }
            if (PermissionMetadataQueries.handles(name)) {
                return PermissionMetadataQueries.query(getBase(), method, args);
            }
            if ("addPermission".equals(name) || "addPermissionAsync".equals(name)
                    || "removePermission".equals(name)) {
                ServiceContractDiagnostics.record("PermissionManager", name, "unsupported", "no_dynamic_permission_backend");
                throw new UnsupportedOperationException("Guest dynamic permission registration is unavailable");
            }
        }
        // Mutations without a virtual backend retain the real platform contract.
        // Never claim that addPermission, dex optimization or callback registration succeeded.
        return super.invoke(proxy, method, args);
    }

    @ProxyMethods({"checkPermission", "checkUidPermission"})
    public static final class CheckPermission extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GuestPermissionChecks.invoke(PermissionCheckPolicy.Backend.PERMISSION, who, method, args);
        }
    }
}
