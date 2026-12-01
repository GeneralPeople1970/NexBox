package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.ArrayList;

import black.android.content.pm.BRIShortcutServiceStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class IShortcutManagerProxy extends BinderInvocationStub {

    public IShortcutManagerProxy() {
        super(BRServiceManager.get().getService(Context.SHORTCUT_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIShortcutServiceStub.get().asInterface(BRServiceManager.get().getService(Context.SHORTCUT_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.SHORTCUT_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("requestPinShortcut")
    public static class RequestPinShortcut extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (ShortcutManagerCallPolicy.isUnsupportedAsyncResultMethod(method)) {
                throw new UnsupportedOperationException(
                        "Asynchronous guest shortcut pinning is unsupported");
            }
            return false;
        }
    }

    @ProxyMethod("setDynamicShortcuts")
    public static class SetDynamicShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ServiceContractDiagnostics.record(
                    "ShortcutManager", method.getName(), "rejected",
                    "virtual_shortcut_store_unavailable");
            return false;
        }
    }

    @ProxyMethod("addDynamicShortcuts")
    public static class AddDynamicShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ServiceContractDiagnostics.record(
                    "ShortcutManager", method.getName(), "rejected",
                    "virtual_shortcut_store_unavailable");
            return false;
        }
    }

    @ProxyMethod("updateShortcuts")
    public static class UpdateShortcuts extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            if (!ShortcutManagerCallPolicy.isVirtualShortcutStoreMutation(method)) {
                throw new UnsupportedOperationException(
                        "Unsupported guest ShortcutManager update signature");
            }
            ServiceContractDiagnostics.record(
                    "ShortcutManager", method.getName(), "rejected",
                    "virtual_shortcut_store_unavailable");
            return false;
        }
    }

    @ProxyMethod("createShortcutResultIntent")
    public static class CreateShortcutResultIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (ShortcutManagerCallPolicy.isUnsupportedAsyncResultMethod(method)) {
                throw new UnsupportedOperationException(
                        "Asynchronous guest shortcut result intents are unsupported");
            }
            return null;
        }
    }

    @ProxyMethod("pushDynamicShortcut")
    public static class pushDynamicShortcut extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            throw new UnsupportedOperationException(
                    "Guest dynamic shortcuts require a virtual shortcut store");
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && ShortcutManagerRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        if (method.getDeclaringClass() == Object.class) {
            return super.invoke(proxy, method, args);
        }
        com.nexbox.core.entity.AppConfig configuration = BActivityThread.getAppConfig();
        String guestPackage = BActivityThread.getAppPackageName();
        if (configuration == null || guestPackage == null || guestPackage.isEmpty()
                || !guestPackage.equals(configuration.packageName)) {
            ServiceContractDiagnostics.record("ShortcutManager", method.getName(), "rejected",
                    "guest_identity_unavailable");
            throw new SecurityException("A bound guest ShortcutManager caller is required");
        }
        try {
            VirtualUserQueries.current();
        } catch (Exception failure) {
            ServiceContractDiagnostics.record("ShortcutManager", method.getName(), "rejected",
                    "guest_generation_unavailable");
            throw new SecurityException("ShortcutManager guest generation is unavailable");
        }
        String[] parameterTypes = new String[method.getParameterTypes().length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypes[index] = method.getParameterTypes()[index].getName();
        }
        if (ShortcutManagerCallPolicy.isGuestLocalRead(
                method.getName(), method.getReturnType().getName(), parameterTypes)) {
            ServiceContractDiagnostics.record("ShortcutManager", method.getName(), "rejected",
                    "guest_shortcut_namespace_unavailable");
            if (ParceledListSliceCompat.isReturnParceledListSlice(method)) {
                return ParceledListSliceCompat.create(method, new ArrayList<>());
            }
            if (method.getReturnType() == boolean.class) return false;
            if (method.getReturnType() == int.class) return 0;
            if (method.getReturnType() == long.class) return 0L;
            throw new UnsupportedOperationException(
                    "Unsupported guest ShortcutManager local read result");
        }
        if (ShortcutManagerCallPolicy.isGuestUnvirtualizedVoidMutation(
                method.getName(), method.getReturnType().getName(), parameterTypes)) {
            ServiceContractDiagnostics.record("ShortcutManager", method.getName(), "rejected",
                    "virtual_shortcut_store_unavailable");
            throw new UnsupportedOperationException(
                    "Guest shortcut mutations require a virtual shortcut store");
        }
        try {
            Object[] mapped = ShortcutManagerCallPolicy.rewriteGuestArguments(
                    method.getName(), method.getReturnType().getName(), parameterTypes,
                    args == null ? new Object[0] : args, configuration.packageName,
                    NexBoxCore.getHostPkg(), NexBoxCore.getHostUserId());
            return super.invoke(proxy, method, mapped);
        } catch (SecurityException | UnsupportedOperationException failure) {
            String reason = failure instanceof ShortcutManagerCallPolicy.UserScopeException
                    ? "user_not_owned_by_host_process"
                    : failure instanceof SecurityException ? "caller_package_mismatch"
                    : ShortcutManagerCallPolicy.isUnsupportedAsyncResultMethod(method)
                            ? "async_shortcut_future_unsupported"
                            : ShortcutManagerCallPolicy.isVirtualShortcutStoreMutation(method)
                                    ? "virtual_shortcut_store_unavailable" : "unsupported_signature";
            ServiceContractDiagnostics.record("ShortcutManager", method.getName(), "rejected",
                    reason);
            throw failure;
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (ShortcutManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "ShortcutManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest ShortcutManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
