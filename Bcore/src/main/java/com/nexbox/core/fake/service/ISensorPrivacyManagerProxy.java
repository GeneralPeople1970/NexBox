package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

/** Sensor privacy is a real device policy; no query or toggle is synthesized. */
public final class ISensorPrivacyManagerProxy extends BinderInvocationStub {
    private static final String SERVICE = "sensor_privacy";

    private Object cachedManager;

    public ISensorPrivacyManagerProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(SERVICE, "android.hardware.ISensorPrivacyManager");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        cachedManager = NexBoxCore.getContext().getSystemService(SERVICE);
        if (cachedManager != null) {
            try {
                FrameworkMemberAccess.Member.SENSOR_PRIVACY_MANAGER_SERVICE.write(cachedManager, proxy);
                if (FrameworkMemberAccess.Member.SENSOR_PRIVACY_MANAGER_SERVICE.read(cachedManager) != proxy)
                    throw new IllegalStateException("Sensor privacy cache read-back failed");
            }
            catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update sensor privacy service cache", failure);
            }
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            return cachedManager != null && FrameworkMemberAccess.Member.SENSOR_PRIVACY_MANAGER_SERVICE.read(cachedManager) != getProxyInvocation();
        } catch (ReflectiveOperationException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (SensorPrivacyRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "SensorPrivacy", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest sensor privacy transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if ("asBinder".equals(name)) return this;
        if (NexBoxCore.get().isGuestProcess()) {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            SensorPrivacyCallPolicy.Decision decision = SensorPrivacyCallPolicy.classify(
                    method.getDeclaringClass().getName(), name,
                    method.getReturnType().getName(), parameterTypes);
            if (decision == SensorPrivacyCallPolicy.Decision.REJECT_GLOBAL_MUTATION) {
                ServiceContractDiagnostics.record("SensorPrivacy", name, "rejected",
                        "guest_global_sensor_privacy_backend_unavailable");
                throw new UnsupportedOperationException(
                        "Global sensor privacy control is unavailable in this guest");
            }
            if (decision == SensorPrivacyCallPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("SensorPrivacy", name, "rejected",
                        "unsupported_sensor_privacy_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest sensor privacy signature");
            }
        }
        Object[] request = args;
        if (NexBoxCore.get().isGuestProcess() && BActivityThread.getAppConfig() != null) {
            boolean ownUser = ("setToggleSensorPrivacy".equals(name) || "setToggleSensorPrivacyForProfileGroup".equals(name))
                    && matches(method, int.class, int.class, int.class, boolean.class)
                    || ("setToggleSensorPrivacyState".equals(name) || "setToggleSensorPrivacyStateForProfileGroup".equals(name))
                    && matches(method, int.class, int.class, int.class, int.class)
                    || "suppressToggleSensorPrivacyReminders".equals(name)
                    && matches(method, int.class, int.class, IBinder.class, boolean.class);
            if (ownUser) {
                int requestedUser = (Integer) args[0];
                if (requestedUser != BActivityThread.getUserId() && requestedUser != NexBoxCore.getHostUserId()) {
                    throw new SecurityException("Sensor privacy request targets another Android user");
                }
                request = args.clone();
                request[0] = NexBoxCore.getHostUserId();
            }
        }
        // Includes all isSensorPrivacy* variants. Vendor contracts retain their original arguments.
        try { return method.invoke(getBase(), request); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static boolean matches(Method method, Class<?>... types) {
        return Arrays.equals(method.getParameterTypes(), types);
    }
}
