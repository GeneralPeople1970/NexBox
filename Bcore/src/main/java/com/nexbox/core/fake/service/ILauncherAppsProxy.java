package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.content.pm.BRILauncherAppsStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;


public class ILauncherAppsProxy extends BinderInvocationStub {

    public ILauncherAppsProxy() {
        super(BRServiceManager.get().getService(Context.LAUNCHER_APPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRILauncherAppsStub.get().asInterface(BRServiceManager.get().getService(Context.LAUNCHER_APPS_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.LAUNCHER_APPS_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && LauncherAppsRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (method.getDeclaringClass() == Object.class) {
            return super.invoke(proxy, method, args);
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        if (LauncherAppsCallPolicy.isCurrentProfilesQuery(method)) {
            return LauncherAppsCallPolicy.currentUserProfiles(method);
        }
        LauncherAppsCallPolicy.HostNamespaceDecision namespaceDecision =
                LauncherAppsCallPolicy.hostNamespaceDecision(method);
        if (namespaceDecision == LauncherAppsCallPolicy.HostNamespaceDecision.LOCAL_EMPTY) {
            return LauncherAppsCallPolicy.hostNamespaceDefault(method);
        }
        if (namespaceDecision == LauncherAppsCallPolicy.HostNamespaceDecision.REJECT) {
            LauncherAppsCallPolicy.rejectHostNamespace(method);
        }
        LauncherAppsCallPolicy.rewriteCallerPackage(method, args);
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (LauncherAppsRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "LauncherApps", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest LauncherApps transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

}
