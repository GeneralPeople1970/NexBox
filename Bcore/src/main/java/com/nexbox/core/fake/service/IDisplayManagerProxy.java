package com.nexbox.core.fake.service;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import java.io.FileDescriptor;
import java.lang.reflect.Method;

import black.android.hardware.display.BRDisplayManagerGlobal;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.ClassInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;

public class IDisplayManagerProxy extends ClassInvocationStub {
    private volatile IBinder mGuestBinder;

    public IDisplayManagerProxy() {
    }

    @Override
    protected Object getWho() {
        return BRDisplayManagerGlobal.get(BRDisplayManagerGlobal.get().getInstance()).mDm();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        Object dmg = BRDisplayManagerGlobal.get().getInstance();
        BRDisplayManagerGlobal.get(dmg)._set_mDm(getProxyInvocation());
    }

    @Override
    public boolean isBadEnv() {
        Object dmg = BRDisplayManagerGlobal.get().getInstance();
        IInterface mDm = BRDisplayManagerGlobal.get(dmg).mDm();
        return mDm != getProxyInvocation();
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && DisplayManagerRawIpcPolicy.exposeWrapperBinder(
                        NexBoxCore.get().isGuestProcess())) {
            return guestBinder();
        }
        return super.invoke(proxy, method, args);
    }

    private IBinder guestBinder() throws RemoteException {
        IBinder existing = mGuestBinder;
        if (existing != null) return existing;
        synchronized (this) {
            existing = mGuestBinder;
            if (existing != null) return existing;
            Object base = getBase();
            if (!(base instanceof IInterface)) {
                throw new IllegalStateException("DisplayManager service interface is unavailable");
            }
            IBinder platformBinder = ((IInterface) base).asBinder();
            if (platformBinder == null) {
                throw new IllegalStateException("DisplayManager service Binder is unavailable");
            }
            String descriptor = platformBinder.getInterfaceDescriptor();
            if (descriptor == null || descriptor.isEmpty()) {
                throw new IllegalStateException("DisplayManager service descriptor is unavailable");
            }
            IInterface serviceProxy = (IInterface) getProxyInvocation();
            existing = new Binder() {
                {
                    attachInterface(serviceProxy, descriptor);
                }

                @Override
                public IInterface queryLocalInterface(String requestedDescriptor) {
                    return descriptor.equals(requestedDescriptor)
                            ? (IInterface) getProxyInvocation()
                            : null;
                }

                @Override
                protected boolean onTransact(
                        int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (DisplayManagerRawIpcPolicy.rejectRawTransact(
                            NexBoxCore.get().isGuestProcess())) {
                        ServiceContractDiagnostics.record(
                                "DisplayManager", "transact", "rejected",
                                "guest_raw_ipc_unsupported");
                        throw new SecurityException("Raw guest DisplayManager transactions are unsupported");
                    }
                    return platformBinder.transact(code, data, reply, flags);
                }

                @Override
                public boolean pingBinder() {
                    return platformBinder.pingBinder();
                }

                @Override
                public boolean isBinderAlive() {
                    return platformBinder.isBinderAlive();
                }

                @Override
                public void linkToDeath(DeathRecipient recipient, int flags) {
                    try {
                        platformBinder.linkToDeath(recipient, flags);
                    } catch (RemoteException failure) {
                        throw new IllegalStateException("DisplayManager Binder died during registration", failure);
                    }
                }

                @Override
                public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
                    return platformBinder.unlinkToDeath(recipient, flags);
                }

                @Override
                public void dump(FileDescriptor fd, String[] args) {
                    if (DisplayManagerRawIpcPolicy.rejectRawDump(
                            NexBoxCore.get().isGuestProcess())) {
                        ServiceContractDiagnostics.record(
                                "DisplayManager", "dump", "rejected", "guest_raw_ipc_unsupported");
                        throw new SecurityException("Raw guest DisplayManager dumps are unsupported");
                    }
                    try {
                        platformBinder.dump(fd, args);
                    } catch (RemoteException failure) {
                        throw new IllegalStateException("DisplayManager dump failed", failure);
                    }
                }

                @Override
                public void dumpAsync(FileDescriptor fd, String[] args) {
                    if (DisplayManagerRawIpcPolicy.rejectRawDump(
                            NexBoxCore.get().isGuestProcess())) {
                        ServiceContractDiagnostics.record(
                                "DisplayManager", "dumpAsync", "rejected", "guest_raw_ipc_unsupported");
                        throw new SecurityException("Raw guest DisplayManager dumps are unsupported");
                    }
                    try {
                        platformBinder.dumpAsync(fd, args);
                    } catch (RemoteException failure) {
                        throw new IllegalStateException("DisplayManager async dump failed", failure);
                    }
                }
            };
            mGuestBinder = existing;
            return existing;
        }
    }

    @ProxyMethod("createVirtualDisplay")
    public static class CreateVirtualDisplay extends MethodHook {

        @Override
        protected String getMethodName() {
            return "createVirtualDisplay";
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return method.invoke(who, args);
            }
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            DisplayVirtualOutputPolicy.Decision decision =
                    DisplayVirtualOutputPolicy.classify(method.getDeclaringClass().getName(),
                            method.getName(), method.getReturnType().getName(), parameterTypes);
            if (decision == DisplayVirtualOutputPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("DisplayManager", method.getName(), "rejected",
                        "unsupported_virtual_display_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest virtual display signature");
            }
            com.nexbox.core.entity.AppConfig owner =
                    com.nexbox.core.app.BActivityThread.getAppConfig();
            String guestPackage = owner == null ? null : owner.packageName;
            if (!DisplayVirtualOutputPolicy.hasGuestPackageArgument(args, guestPackage)) {
                ServiceContractDiagnostics.record("DisplayManager", method.getName(), "rejected",
                        "guest_virtual_display_package_mismatch");
                throw new SecurityException(
                        "Virtual display request must use the current guest package");
            }
            Class<?>[] parameterTypesRaw = method.getParameterTypes();
            if (!(args[0] instanceof android.hardware.display.VirtualDisplayConfig)
                    || !parameterTypesRaw[1].isInstance(args[1])
                    || args[2] != null && !parameterTypesRaw[2].isInstance(args[2])) {
                ServiceContractDiagnostics.record("DisplayManager", method.getName(), "rejected",
                        "malformed_virtual_display_arguments");
                throw new IllegalArgumentException("Invalid guest virtual display request");
            }
            ServiceContractDiagnostics.record("DisplayManager", method.getName(), "rejected",
                    "guest_virtual_display_backend_unavailable");
            throw new UnsupportedOperationException(
                    "Guest virtual display backend is unavailable");
        }
    }
}
