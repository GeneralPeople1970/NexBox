package com.nexbox.core.fake.service;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.os.BRIVibratorManagerServiceStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.MethodParameterUtils;


public class IVibratorServiceProxy extends BinderInvocationStub {
    private static String NAME;
    static {
        NAME = "vibrator_manager";
    }

    public IVibratorServiceProxy() {
        super(BRServiceManager.get().getService(NAME));
    }

    @Override
    protected Object getWho() {
        IBinder service = BRServiceManager.get().getService(NAME);
        return BRIVibratorManagerServiceStub.get().asInterface(service);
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
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (VibratorRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "VibratorManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest VibratorManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (method.getDeclaringClass() == Object.class) {
            return method.invoke(getBase(), args);
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        String[] types = new String[method.getParameterTypes().length];
        for (int index = 0; index < types.length; index++) {
            types[index] = method.getParameterTypes()[index].getName();
        }
        VibratorCallPolicy.GuestCall call = VibratorCallPolicy.classify(
                method.getName(), method.getReturnType().getName(), types);
        if (call == VibratorCallPolicy.GuestCall.UNSUPPORTED) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record(
                    "Vibrator", method.getName(), "unsupported", "unknown_guest_signature");
            throw new UnsupportedOperationException("Unsupported guest VibratorManager signature");
        }
        String[] permissions = VibratorCallPolicy.requiredPermissions(call);
        if (permissions != null) {
            for (String permission : permissions) {
                GuestPermissionAccess.enforceCurrent(permission, android.os.Process.myPid());
            }
        }
        int localBinderIndex = VibratorCallPolicy.localBinderIndex(call);
        if (localBinderIndex >= 0 && !hasLocalBinder(args, localBinderIndex)) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record(
                    "Vibrator", method.getName(), "rejected", "foreign_callback_or_token");
            throw new SecurityException("Vibrator callback/token must belong to the current guest process");
        }
        MethodParameterUtils.replaceFirstUid(args);
        MethodParameterUtils.replaceFirstAppPkg(args);
        return super.invoke(proxy, method, args);
    }

    private static boolean hasLocalBinder(Object[] args, int index) {
        return args != null && index >= 0 && index < args.length
                && args[index] instanceof Binder;
    }
}
