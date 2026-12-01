package com.nexbox.core.fake.service;


import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import black.android.service.persistentdata.BRIPersistentDataBlockServiceStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.service.base.ValueMethodProxy;


public class IPersistentDataBlockServiceProxy extends BinderInvocationStub {

    public static final String NAME = "persistent_data_block";

    public IPersistentDataBlockServiceProxy() {
        super(BRServiceManager.get().getService(NAME));
    }

    @Override
    protected Object getWho() {
        return BRIPersistentDataBlockServiceStub.get().asInterface(BRServiceManager.get().getService(NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(NAME);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        if (guestProcess && "asBinder".equals(method.getName())
                && method.getParameterCount() == 0) {
            return this;
        }
        if (!guestProcess || method.getDeclaringClass() == Object.class) {
            return super.invoke(proxy, method, args);
        }
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterTypeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypeNames[index] = parameterTypes[index].getName();
        }
        switch (PersistentDataBlockCallPolicy.classifyGuestCall(
                method.getName(), method.getReturnType().getName(), parameterTypeNames)) {
            case SYNTHETIC:
                return super.invoke(proxy, method, args);
            case REJECT_MUTATION:
                ServiceContractDiagnostics.record(
                        "PersistentDataBlock", method.getName(), "rejected", "host_mutation_not_virtualized");
                throw new SecurityException("Persistent data block mutation is unavailable to guests");
            case REJECT_FRP:
                ServiceContractDiagnostics.record(
                        "PersistentDataBlock", method.getName(), "rejected", "frp_state_not_virtualized");
                throw new SecurityException("Factory Reset Protection state is unavailable to guests");
            case UNSUPPORTED:
            default:
                ServiceContractDiagnostics.record(
                        "PersistentDataBlock", method.getName(), "unsupported", "unknown_guest_signature");
                throw new UnsupportedOperationException("Unsupported guest persistent data block call");
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (PersistentDataBlockRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PersistentDataBlock", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest persistent data block transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("write", -1));
        addMethodHook(new ValueMethodProxy("read", new byte[0]));
        addMethodHook(new ValueMethodProxy("getDataBlockSize", 0));
        addMethodHook(new ValueMethodProxy("getMaximumDataBlockSize", 0));
        addMethodHook(new ValueMethodProxy("getOemUnlockEnabled", false));
    }
}
