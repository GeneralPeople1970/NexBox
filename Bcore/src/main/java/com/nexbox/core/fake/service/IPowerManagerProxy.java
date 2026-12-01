package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.os.BRIPowerManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.service.base.ValueMethodProxy;


public class IPowerManagerProxy extends BinderInvocationStub {
    public IPowerManagerProxy() {
        super(BRServiceManager.get().getService(Context.POWER_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIPowerManagerStub.get().asInterface(BRServiceManager.get().getService(Context.POWER_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.POWER_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && PowerManagerRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (NexBoxCore.get().isGuestProcess()
                && PowerManagerGlobalControlPolicy.isGlobalControlMethod(method.getName())) {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            PowerManagerGlobalControlPolicy.Decision decision =
                    PowerManagerGlobalControlPolicy.classify(
                            method.getDeclaringClass().getName(), method.getName(),
                            method.getReturnType().getName(), parameterTypes);
            if (decision == PowerManagerGlobalControlPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("PowerManager", method.getName(), "rejected",
                        "unsupported_global_power_control_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest global power-control signature");
            }
            if (decision == PowerManagerGlobalControlPolicy.Decision.REJECT_GLOBAL_CONTROL) {
                if (!PowerManagerGlobalControlPolicy.hasArguments(
                        method.getParameterTypes(), args)) {
                    ServiceContractDiagnostics.record("PowerManager", method.getName(), "rejected",
                            "malformed_global_power_control_arguments");
                    throw new IllegalArgumentException("Invalid guest global power-control request");
                }
                ServiceContractDiagnostics.record("PowerManager", method.getName(), "rejected",
                        "guest_global_power_control_backend_unavailable");
                if (method.getReturnType() == boolean.class) return Boolean.FALSE;
                throw new SecurityException(
                        "Global power control is unavailable in this guest");
            }
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (PowerManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PowerManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest PowerManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("acquireWakeLock", 0));
        addMethodHook(new ValueMethodProxy("acquireWakeLockWithUid", 0));
        addMethodHook(new ValueMethodProxy("releaseWakeLock", 0));
        addMethodHook(new ValueMethodProxy("updateWakeLockWorkSource", 0));
    }
}
