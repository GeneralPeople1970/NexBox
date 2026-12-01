package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.Bundle;
import android.os.Parcel;
import android.os.RemoteException;
import android.text.TextUtils;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import black.android.os.BRServiceManager;
import black.com.android.internal.telephony.BRIPhoneSubInfoStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.utils.Slog;

/**
 * Binder-level hook for the "iphonesubinfo" service.
 *
 * On newer Android versions, TelephonyManager may not use (or expose) the static
 * cached interface fields we previously hooked, so we also hook the ServiceManager
 * entry directly.
 */
@ScanClass(TelephonyIdentifierHooks.class)
public class IPhoneSubInfoServiceProxy extends BinderInvocationStub {
    public static final String TAG = "IPhoneSubInfoSvcProxy";
    private static final String SERVICE_NAME = "iphonesubinfo";

    public IPhoneSubInfoServiceProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        IBinder binder = BRServiceManager.get().getService(SERVICE_NAME);
        if (binder == null) {
            return null;
        }
        return BRIPhoneSubInfoStub.get().asInterface(binder);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && PhoneSubInfoRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        Object simResult = SimServiceHooks.handle(false, method, args);
        if (simResult != SimServiceHooks.UNHANDLED) return simResult;
        if (PhoneSubInfoRawIpcPolicy.suppressRealLineNumberFallback(
                method.getName(), simResult != SimServiceHooks.UNHANDLED)) {
            return null;
        }
        TelephonyCallIdentity.requireForwardedGuestDeclaration(method);
        try {
            Object[] mapped = TelephonyCallIdentity.map(method, args);
            if (NexBoxCore.get().isGuestProcess()) rewriteCallingPackage(mapped);
            return super.invoke(proxy, method, mapped);
        } catch (Throwable e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof SecurityException || cause instanceof IllegalArgumentException) {
                String msg = cause.getMessage();
                if (msg != null && (msg.contains("does not belong to")
                        || msg.contains("callingPackage")
                        || msg.contains("Calling uid")
                        || msg.contains("Uid "))) {
                    Slog.w(TAG, "UID/package enforcement in iphonesubinfo call " + method.getName() + ", returning safe default: " + msg);
                    return safeReturnValue(method);
                }
            }
            throw e;
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (PhoneSubInfoRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PhoneSubInfo", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest phone sub-info transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private static void rewriteCallingPackage(Object[] args) {
        if (args == null || args.length == 0) {
            return;
        }

        String vPkg;
        try {
            vPkg = BActivityThread.getAppPackageName();
        } catch (Throwable ignored) {
            return;
        }

        String hostPkg = NexBoxCore.getHostPkg();
        if (TextUtils.isEmpty(vPkg) || TextUtils.isEmpty(hostPkg) || TextUtils.equals(vPkg, hostPkg)) {
            return;
        }

        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof String && TextUtils.equals((String) args[i], vPkg)) {
                args[i] = hostPkg;
            }
        }
    }

    private static Object safeReturnValue(Method method) {
        Class<?> rt = method.getReturnType();
        if (rt == null || rt == Void.TYPE) {
            return null;
        }
        if (rt == Boolean.TYPE) {
            return false;
        }
        if (rt == Integer.TYPE) {
            return 0;
        }
        if (rt == Long.TYPE) {
            return 0L;
        }
        if (rt == Float.TYPE) {
            return 0f;
        }
        if (rt == Double.TYPE) {
            return 0d;
        }
        if (rt == String.class) {
            return "";
        }
        if (List.class.isAssignableFrom(rt)) {
            return Collections.emptyList();
        }
        if (rt == Bundle.class) {
            return new Bundle();
        }
        if (rt.isArray()) {
            return Array.newInstance(rt.getComponentType(), 0);
        }
        return null;
    }
}
