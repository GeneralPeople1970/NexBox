package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;

public final class IWallpaperManagerProxy extends BinderInvocationStub {
    private static final String SERVICE = Context.WALLPAPER_SERVICE;
    private static final String DESCRIPTOR = "android.app.IWallpaperManager";

    public IWallpaperManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE));
    }

    @Override
    protected Object getWho() {
        return getServiceInterface(SERVICE, DESCRIPTOR);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (NexBoxCore.get().isGuestProcess()
                && "asBinder".equals(method.getName()) && method.getParameterCount() == 0) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()
                || !WallpaperManagerCallPolicy.isGatedMethodName(method.getName())) {
            return super.invoke(proxy, method, args);
        }

        String[] parameterTypes = new String[method.getParameterTypes().length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypes[index] = method.getParameterTypes()[index].getName();
        }
        WallpaperManagerCallPolicy.Decision decision = WallpaperManagerCallPolicy.classify(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypes);
        if (decision == WallpaperManagerCallPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("WallpaperManager", method.getName(), "rejected",
                    "unsupported_wallpaper_service_signature");
            throw new UnsupportedOperationException(
                    "Unsupported guest wallpaper service signature");
        }
        if (!WallpaperManagerCallPolicy.hasArguments(method.getParameterTypes(), args)) {
            ServiceContractDiagnostics.record("WallpaperManager", method.getName(), "rejected",
                    "malformed_wallpaper_service_arguments");
            throw new IllegalArgumentException("Invalid guest wallpaper service request");
        }
        if (decision == WallpaperManagerCallPolicy.Decision.REJECT_LISTENER_REGISTRATION
                || decision == WallpaperManagerCallPolicy.Decision.REJECT_UNOWNED_LISTENER_REMOVAL) {
            ServiceContractDiagnostics.record("WallpaperManager", method.getName(), "rejected",
                    decision == WallpaperManagerCallPolicy.Decision.REJECT_LISTENER_REGISTRATION
                            ? "guest_wallpaper_listener_backend_unavailable"
                            : "guest_wallpaper_listener_owner_unavailable");
            throw new UnsupportedOperationException(
                    "Guest wallpaper color listener operation is unsupported");
        }
        ServiceContractDiagnostics.record("WallpaperManager", method.getName(), "rejected",
                "guest_wallpaper_mutation_backend_unavailable");
        throw new SecurityException("Global wallpaper changes are unavailable in this guest");
    }

    @Override
    public boolean isBadEnv() {
        return !isServiceCacheReplaced(SERVICE);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record("WallpaperManager", "transact", "rejected",
                    "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest wallpaper transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
