package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Collections;

import black.android.os.BRServiceManager;
import black.com.android.internal.appwidget.BRIAppWidgetServiceStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.service.base.ValueMethodProxy;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class IAppWidgetManagerProxy extends BinderInvocationStub {

    public IAppWidgetManagerProxy() {
        super(BRServiceManager.get().getService(Context.APPWIDGET_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIAppWidgetServiceStub.get().asInterface(BRServiceManager.get().getService(Context.APPWIDGET_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.APPWIDGET_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && AppWidgetRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        if (AppWidgetCallPolicy.isRequestPinAppWidgetMethod(method.getName())) {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            if (!AppWidgetCallPolicy.isRequestPinAppWidgetSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), parameterTypes)) {
                ServiceContractDiagnostics.record("AppWidgetManager", method.getName(),
                        "rejected", "unsupported_pin_widget_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest AppWidget pin request signature");
            }
            ServiceContractDiagnostics.record("AppWidgetManager", method.getName(),
                    "rejected", "guest_pin_widget_launcher_backend_unavailable");
            return false;
        }
        if (AppWidgetCallPolicy.rejectUnhandledGuestMethod(
                true, hasRegisteredMethodHook(method.getName()))) {
            ServiceContractDiagnostics.record("AppWidgetManager", method.getName(),
                    "rejected", "guest_virtual_widget_backend_unavailable");
            throw new UnsupportedOperationException(
                    "Unsupported guest AppWidget interface method");
        }
        MethodParameterUtils.replaceAllAppPkg(args);
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (AppWidgetRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "AppWidgetManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest AppWidgetManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("stopListening", 0));
        addMethodHook(new ValueMethodProxy("allocateAppWidgetId", 0));
        addMethodHook(new ValueMethodProxy("deleteAppWidgetId", 0));
        addMethodHook(new ValueMethodProxy("deleteHost", 0));
        addMethodHook(new ValueMethodProxy("deleteAllHosts", 0));
        addMethodHook(new ValueMethodProxy("getAppWidgetViews", null));
        addMethodHook(new ValueMethodProxy("createAppWidgetConfigIntentSender", null));
        addMethodHook(new ValueMethodProxy("updateAppWidgetIds", 0));
        addMethodHook(new ValueMethodProxy("updateAppWidgetOptions", 0));
        addMethodHook(new ValueMethodProxy("getAppWidgetOptions", null));
        addMethodHook(new ValueMethodProxy("partiallyUpdateAppWidgetIds", 0));
        addMethodHook(new ValueMethodProxy("updateAppWidgetProvider", 0));
        addMethodHook(new ValueMethodProxy("notifyAppWidgetViewDataChanged", 0));
        addMethodHook(new ValueMethodProxy("getInstalledProvidersForProfile", null));
        addMethodHook(new ValueMethodProxy("getAppWidgetInfo", null));
        addMethodHook(new ValueMethodProxy("hasBindAppWidgetPermission", false));
        addMethodHook(new ValueMethodProxy("setBindAppWidgetPermission", 0));
        addMethodHook(new ValueMethodProxy("bindAppWidgetId", false));
        addMethodHook(new ValueMethodProxy("unbindRemoteViewsService", 0));
        addMethodHook(new ValueMethodProxy("getAppWidgetIds", new int[0]));
        addMethodHook(new ValueMethodProxy("isBoundWidgetPackage", false));
    }

    @ProxyMethod("startListening")
    public static class StartListening extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String resultType = AppWidgetCallPolicy.startListeningResult(method.getReturnType().getName());
            switch (resultType) {
                case AppWidgetCallPolicy.EMPTY_ARRAY:
                    return Array.newInstance(method.getReturnType().getComponentType(), 0);
                case AppWidgetCallPolicy.EMPTY_LIST:
                    return Collections.emptyList();
                case AppWidgetCallPolicy.EMPTY_PARCELLED_LIST_SLICE:
                    return ParceledListSliceCompat.create(method, Collections.emptyList());
                default:
                    throw new UnsupportedOperationException("Unsupported AppWidget startListening result");
            }
        }
    }

    @ProxyMethod("bindRemoteViewsService")
    public static class BindRemoteViewsService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            switch (AppWidgetCallPolicy.bindRemoteViewsResult(method.getReturnType().getName())) {
                case AppWidgetCallPolicy.VOID:
                    return null;
                case AppWidgetCallPolicy.BOOLEAN:
                    return false;
                case AppWidgetCallPolicy.INTEGER:
                    return 0;
                default:
                    throw new UnsupportedOperationException("Unsupported AppWidget bind result");
            }
        }
    }

    @ProxyMethod("getAppWidgetIdsForHost")
    public static class GetAppWidgetIdsForHost extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            if (!AppWidgetCallPolicy.returnsWidgetIds(method.getReturnType().getName())) {
                throw new UnsupportedOperationException("Unsupported AppWidget host ID result");
            }
            return new int[0];
        }
    }

    @ProxyMethod("queryAppWidgetEvents")
    public static class QueryAppWidgetEvents extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            if (!AppWidgetCallPolicy.isQueryAppWidgetEventsSignature(method)) {
                throw new UnsupportedOperationException(
                        "Unsupported AppWidget event-query signature");
            }
            return ParceledListSliceCompat.create(method, Collections.emptyList());
        }
    }
}
