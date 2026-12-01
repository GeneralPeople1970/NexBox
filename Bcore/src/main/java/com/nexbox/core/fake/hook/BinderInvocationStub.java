package com.nexbox.core.fake.hook;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.FileDescriptor;
import java.util.Map;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;


public abstract class BinderInvocationStub extends ClassInvocationStub implements IBinder {
    private volatile IBinder mBaseBinder;

    public BinderInvocationStub(IBinder baseBinder) {
        mBaseBinder = baseBinder;
    }

    /** Resolve the actual service contract, unwrapping an earlier container proxy on reinjection. */
    protected final Object getServiceInterface(String serviceName, String descriptor) {
        IBinder binder = BRServiceManager.get().getService(serviceName);
        for (int depth = 0; binder instanceof BinderInvocationStub && depth < 8; depth++) {
            binder = ((BinderInvocationStub) binder).mBaseBinder;
        }
        Object service = getServiceInterface(binder, descriptor);
        if (service != null) mBaseBinder = binder;
        return service;
    }

    /** Resolve a raw Binder obtained outside the replaced ServiceManager cache. */
    protected final Object getServiceInterface(IBinder binder, String descriptor) {
        if (binder == null) return null;
        if (binder instanceof BinderInvocationStub) throw new IllegalStateException("Recursive service proxy");
        try {
            if (!descriptor.equals(binder.getInterfaceDescriptor())) {
                throw new IllegalStateException("Unexpected Binder descriptor: " + descriptor);
            }
            Class<?> stub = Class.forName(descriptor + "$Stub", false, IBinder.class.getClassLoader());
            Method asInterface;
            try { asInterface = stub.getDeclaredMethod("asInterface", IBinder.class); }
            catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                asInterface = HiddenApiBypass.getDeclaredMethod(stub, "asInterface", IBinder.class);
            }
            try { asInterface.setAccessible(true); }
            catch (SecurityException ordinaryFailure) {
                asInterface = HiddenApiBypass.getDeclaredMethod(stub, "asInterface", IBinder.class);
                asInterface.setAccessible(true);
            }
            if (!Modifier.isStatic(asInterface.getModifiers())) throw new IllegalStateException("Invalid service Stub");
            Object resolved = asInterface.invoke(null, binder);
            if (!(resolved instanceof IInterface) || !binder.equals(((IInterface) resolved).asBinder())) {
                throw new IllegalStateException("Service Stub returned an unrelated Binder");
            }
            return resolved;
        } catch (ReflectiveOperationException | RemoteException failure) {
            throw new IllegalStateException("Cannot resolve service interface: " + descriptor, failure);
        }
    }

    /** Replace both views of a rebound service Binder while preserving this proxy object. */
    protected final synchronized void replaceServiceBase(Object service, IBinder binder) {
        if (!(service instanceof IInterface) || binder == null
                || !binder.equals(((IInterface) service).asBinder())) {
            throw new IllegalArgumentException("Service interface and Binder do not match");
        }
        mBaseBinder = binder;
        replaceBaseInvocation(service);
    }

    protected final boolean isServiceCacheReplaced(String serviceName) {
        return getProxyInvocation() != null && mBaseBinder != null && mBaseBinder.isBinderAlive()
                && BRServiceManager.get().getService(serviceName) == this;
    }

    @Override
    protected void onBindMethod() {
    }

    @Nullable
    @Override
    public String getInterfaceDescriptor() throws RemoteException {
        return mBaseBinder.getInterfaceDescriptor();
    }

    @Override
    public boolean pingBinder() {
        return mBaseBinder.pingBinder();
    }

    @Override
    public boolean isBinderAlive() {
        return mBaseBinder.isBinderAlive();
    }

    @Nullable
    @Override
    public IInterface queryLocalInterface(@NonNull String descriptor) {
        return (IInterface) getProxyInvocation();
    }

    protected final void rejectGuestRawDump(String methodName) {
        if (!NexBoxCore.get().isGuestProcess()) return;
        ServiceContractDiagnostics.record(getClass().getSimpleName(), methodName,
                "rejected", "guest_raw_ipc_unsupported");
        throw new SecurityException("Raw guest Binder dump calls are unsupported");
    }

    @Override
    public void dump(@NonNull FileDescriptor fd, @Nullable String[] args) throws RemoteException {
        rejectGuestRawDump("dump");
        mBaseBinder.dump(fd, args);
    }

    @Override
    public void dumpAsync(@NonNull FileDescriptor fd, @Nullable String[] args) throws RemoteException {
        rejectGuestRawDump("dumpAsync");
        mBaseBinder.dumpAsync(fd, args);
    }

    @Override
    public boolean transact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags) throws RemoteException {
        return mBaseBinder.transact(code, data, reply, flags);
    }

    @Override
    public void linkToDeath(@NonNull DeathRecipient recipient, int flags) throws RemoteException {
        mBaseBinder.linkToDeath(recipient, flags);
    }

    @Override
    public boolean unlinkToDeath(@NonNull DeathRecipient recipient, int flags) {
        return mBaseBinder.unlinkToDeath(recipient, flags);
    }


    protected void replaceSystemService(String name) {
        Map<String, IBinder> services = BRServiceManager.get().sCache();
        services.put(name, this);
    }
}
