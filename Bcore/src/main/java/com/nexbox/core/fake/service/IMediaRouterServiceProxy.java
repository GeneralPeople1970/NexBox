package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.media.BRIMediaRouterServiceStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;


public class IMediaRouterServiceProxy extends BinderInvocationStub {

    public IMediaRouterServiceProxy() {
        super(BRServiceManager.get().getService(Context.MEDIA_ROUTER_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIMediaRouterServiceStub.get().asInterface(BRServiceManager.get().getService(Context.MEDIA_ROUTER_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.MEDIA_ROUTER_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && NexBoxCore.get().isGuestProcess()) {
            return this;
        }
        if (NexBoxCore.get().isGuestProcess()
                && method.getDeclaringClass() != Object.class
                && !"unregisterClient".equals(method.getName())
                && !"unregisterRouter2".equals(method.getName())) {
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                ServiceContractDiagnostics.record("MediaRouter", method.getName(),
                        "rejected", "guest_generation_unavailable");
                throw new SecurityException("MediaRouter guest generation is unavailable");
            }
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record(
                    "MediaRouter", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest MediaRouter transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("registerClientAsUser")
    public static class registerClientAsUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                MediaRouterCallPolicy.rewriteRegistrationCaller(method, args);
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("registerRouter2")
    public static class registerRouter2 extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                MediaRouterCallPolicy.rewriteRegistrationCaller(method, args);
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("unregisterClient")
    public static class unregisterClient extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MediaRouterCallPolicy.validateCallbackRemoval(method, args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("unregisterRouter2")
    public static class unregisterRouter2 extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MediaRouterCallPolicy.validateCallbackRemoval(method, args);
            return method.invoke(who, args);
        }
    }
}
