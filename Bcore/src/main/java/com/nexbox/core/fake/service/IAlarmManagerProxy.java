package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;

import java.lang.reflect.Method;

import black.android.app.BRIAlarmManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;


public class IAlarmManagerProxy extends BinderInvocationStub {
    private static final String ALARM_LISTENER_DESCRIPTOR = "android.app.IAlarmListener";

    public IAlarmManagerProxy() {
        super(BRServiceManager.get().getService(Context.ALARM_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIAlarmManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ALARM_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ALARM_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        Object[] request = args == null ? new Object[0] : args.clone();
        if (NexBoxCore.get().isGuestProcess()) {
            String name = method.getName();
            Class<?>[] parameterTypes = method.getParameterTypes();
            String[] parameterTypeNames = new String[parameterTypes.length];
            for (int i = 0; i < parameterTypes.length; i++) {
                parameterTypeNames[i] = parameterTypes[i].getName();
            }
            AlarmClockQueryPolicy.Decision alarmClockDecision =
                    AlarmClockQueryPolicy.classify(method.getDeclaringClass().getName(), name,
                            method.getReturnType().getName(), parameterTypeNames);
            if (alarmClockDecision == AlarmClockQueryPolicy.Decision.EMPTY) {
                ServiceContractDiagnostics.record("AlarmManager", name, "filtered",
                        "guest_alarm_clock_state_unavailable");
                return null;
            }
            if (alarmClockDecision
                    == AlarmClockQueryPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("AlarmManager", name, "rejected",
                        "guest_alarm_clock_signature_unsupported");
                throw new UnsupportedOperationException(
                        "Unsupported guest next alarm clock query signature");
            }
            AlarmManagerGlobalQueryPolicy.Decision globalQueryDecision =
                    AlarmManagerGlobalQueryPolicy.classify(method.getDeclaringClass().getName(),
                            name, method.getReturnType().getName(), parameterTypeNames);
            if (globalQueryDecision != AlarmManagerGlobalQueryPolicy.Decision.ALLOW) {
                ServiceContractDiagnostics.record("AlarmManager", name, "rejected",
                        AlarmManagerGlobalQueryPolicy.reason(globalQueryDecision));
                throw new UnsupportedOperationException(
                        "Guest global alarm state is not virtualized");
            }
            int listenerIndex = listenerParameterIndex(name, parameterTypeNames);
            boolean listenerIsLocal = listenerIndex >= 0 && args != null
                    && listenerIndex < args.length && isLocalAlarmListener(args[listenerIndex]);
            AlarmListenerCallPolicy.Decision listenerDecision =
                    AlarmListenerCallPolicy.evaluate(name, parameterTypeNames, args, listenerIsLocal);
            if (listenerDecision != AlarmListenerCallPolicy.Decision.ALLOW) {
                String reason = listenerDecision == AlarmListenerCallPolicy.Decision.REJECT_REMOTE_LISTENER
                        ? "guest_alarm_listener_not_local"
                        : "guest_alarm_listener_signature_unsupported";
                ServiceContractDiagnostics.record("AlarmManager", name, "rejected", reason);
                throw new SecurityException("Guest alarm listeners must belong to the current process");
            }
            if ("setTime".equals(name) || "setTimeZone".equals(name) || "removeAll".equals(name)) {
                throw new SecurityException("Guest cannot modify host alarm state globally");
            }
            String pkg = BActivityThread.getAppPackageName();
            for (int i = 0; i < request.length; i++) {
                if (("set".equals(name) || "remove".equals(name)) && request[i] instanceof android.app.PendingIntent) {
                    android.os.Bundle check = new android.os.Bundle();
                    check.putParcelable("pending", (android.app.PendingIntent) request[i]);
                    if (!NexBoxCore.getBActivityManager().getService().pendingIntentOperation("validate", check).getBoolean("valid"))
                        throw new SecurityException("Invalid virtual alarm token");
                }
                if (pkg != null && pkg.equals(request[i])) request[i] = NexBoxCore.getHostPkg();
                if (request[i] instanceof android.os.WorkSource) request[i] = null;
            }
            // Direct listener alarms retain the real result and cancellation token.
            if ("set".equals(name) && request.length > 0 && request[0] instanceof String &&
                    !NexBoxCore.getHostPkg().equals(request[0])) throw new SecurityException("Alarm caller mismatch");
        }
        try { return method.invoke(getBase(), request); }
        catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static int listenerParameterIndex(String method, String[] parameterTypes) {
        return AlarmListenerCallPolicy.listenerIndex(method, parameterTypes);
    }

    private static boolean isLocalAlarmListener(Object listener) {
        if (!(listener instanceof IInterface)) return false;
        try {
            IBinder binder = ((IInterface) listener).asBinder();
            return binder != null && binder.queryLocalInterface(ALARM_LISTENER_DESCRIPTOR) == listener;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override public boolean transact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
            throws android.os.RemoteException {
        if (NexBoxCore.get().isGuestProcess()) throw new SecurityException("Raw guest AlarmManager IPC is unsupported");
        return super.transact(code, data, reply, flags);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
