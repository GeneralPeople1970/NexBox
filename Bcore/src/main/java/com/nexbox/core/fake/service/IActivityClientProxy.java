package com.nexbox.core.fake.service;

import android.app.ActivityManager;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import java.io.FileDescriptor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import black.android.app.BRActivityClient;
import black.android.app.BRActivityClientActivityClientControllerSingleton;
import black.android.util.BRSingleton;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.utils.compat.TaskDescriptionCompat;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityClientProxy extends BinderInvocationStub {
    public static final String TAG = "IActivityClientProxy";
    private static final String DESCRIPTOR = "android.app.IActivityClientController";
    private final Object who;

    public IActivityClientProxy(Object who) {
        super(resolveBinder(who));
        this.who = who;
    }

    private static Object currentController() {
        Object instance = BRActivityClient.get().getInstance();
        Object singleton = BRActivityClient.get(instance).INTERFACE_SINGLETON();
        return BRSingleton.get(singleton).get();
    }

    private static Object unwrapController(Object controller) {
        Object current = controller;
        for (int depth = 0; depth < 8 && current != null
                && Proxy.isProxyClass(current.getClass()); depth++) {
            InvocationHandler handler = Proxy.getInvocationHandler(current);
            if (!(handler instanceof IActivityClientProxy)) break;
            Object base = ((IActivityClientProxy) handler).getBase();
            if (base == null || base == current) break;
            current = base;
        }
        return current;
    }

    private static IBinder resolveBinder(Object controller) {
        Object base = unwrapController(controller);
        if (!(base instanceof IInterface)) return null;
        IBinder binder = ((IInterface) base).asBinder();
        if (binder == null) return null;
        try {
            if (!DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                throw new IllegalStateException("Unexpected ActivityClient controller Binder descriptor");
            }
        } catch (RemoteException failure) {
            throw new IllegalStateException("ActivityClient controller Binder is unavailable", failure);
        }
        return binder;
    }

    static Object wrapGuestController(Object controller) {
        if (!NexBoxCore.get().isGuestProcess() || controller == null) return controller;
        if (!(controller instanceof IInterface)) {
            throw new SecurityException("Guest ActivityClient controller Binder is unavailable");
        }
        if (Proxy.isProxyClass(controller.getClass())
                && Proxy.getInvocationHandler(controller) instanceof IActivityClientProxy) {
            return controller;
        }
        IActivityClientProxy wrapper = new IActivityClientProxy(controller);
        wrapper.onlyProxy(true);
        wrapper.injectHook();
        Object proxy = wrapper.getProxyInvocation();
        if (!(proxy instanceof IInterface)
                || ((IInterface) proxy).asBinder() != wrapper
                || wrapper.getBase() == null
                || !wrapper.isBinderAlive()) {
            throw new SecurityException("Guest ActivityClient controller could not be wrapped");
        }
        return proxy;
    }

    @Override
    protected Object getWho() {
        if (who != null) {
            return unwrapController(who);
        }
        return unwrapController(currentController());
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        if (!(baseInvocation instanceof IInterface)) {
            throw new IllegalStateException("ActivityClient controller interface is unavailable");
        }
        IBinder binder = ((IInterface) baseInvocation).asBinder();
        if (binder == null) throw new IllegalStateException("ActivityClient controller Binder is unavailable");
        try {
            if (!DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                throw new IllegalStateException("Unexpected ActivityClient controller Binder descriptor");
            }
        } catch (RemoteException failure) {
            throw new IllegalStateException("ActivityClient controller Binder is unavailable", failure);
        }
        replaceServiceBase(baseInvocation, binder);
        Object instance = BRActivityClient.get().getInstance();
        Object singleton = BRActivityClient.get(instance).INTERFACE_SINGLETON();
        BRSingleton.get(singleton)._set_mInstance(proxyInvocation);
        if (NexBoxCore.get().isGuestProcess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            BRActivityClientActivityClientControllerSingleton.get(singleton)
                    ._set_mKnownInstance((IInterface) proxyInvocation);
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object getProxyInvocation() {
        return super.getProxyInvocation();
    }

    @Override
    public void onlyProxy(boolean o) {
        super.onlyProxy(o);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && NexBoxCore.get().isGuestProcess()) {
            return this;
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public IInterface queryLocalInterface(String descriptor) {
        try {
            if (!DESCRIPTOR.equals(descriptor) || !descriptor.equals(getInterfaceDescriptor())) return null;
            return super.queryLocalInterface(descriptor);
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        rejectGuestRawBinder("transact");
        return super.transact(code, data, reply, flags);
    }

    @Override
    public void dump(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawBinder("dump");
        super.dump(fd, args);
    }

    @Override
    public void dumpAsync(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawBinder("dumpAsync");
        super.dumpAsync(fd, args);
    }

    private static void rejectGuestRawBinder(String methodName) {
        if (!NexBoxCore.get().isGuestProcess()) return;
        ServiceContractDiagnostics.record(
                "ActivityClient", methodName, "rejected", "guest_raw_ipc_unsupported");
        throw new SecurityException("Raw guest ActivityClient Binder calls are unsupported");
    }

    @ProxyMethod("finishActivity")
    public static class FinishActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = (IBinder) args[0];
            BActivityManager.get().onFinishActivity(token);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityResumed")
    public static class ActivityResumed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = (IBinder) args[0];
            BActivityManager.get().onActivityResumed(token);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityPaused")
    public static class ActivityPaused extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BActivityManager.get().onActivityPaused((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityDestroyed")
    public static class ActivityDestroyed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = (IBinder) args[0];
            BActivityManager.get().onActivityDestroyed(token);
            return method.invoke(who, args);
        }
    }

    
    @ProxyMethods({"setTaskDescription", "setTaskDescriptionOneWay"})
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }
}
