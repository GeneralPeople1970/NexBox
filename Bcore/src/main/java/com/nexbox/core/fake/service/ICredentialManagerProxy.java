package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.Slog;

public class ICredentialManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ICredentialManagerProxy";
    public static final String CREDENTIAL_SERVICE = "credential";

    public ICredentialManagerProxy() {
        super(BRServiceManager.get().getService(CREDENTIAL_SERVICE));
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService(CREDENTIAL_SERVICE);
            if (binder == null) return null;
            Class<?> stubClass = Class.forName("android.credentials.ICredentialManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable e) {
            Slog.d(TAG, "getWho error: " + e.getMessage());
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        if (BRServiceManager.get().getService(CREDENTIAL_SERVICE) != null) {
            replaceSystemService(CREDENTIAL_SERVICE);
            Slog.d(TAG, "Hooked CredentialManagerService");
        } else {
            Slog.d(TAG, "Skipping CredentialManagerService hook (service not found)");
        }
    }

    @Override
    public boolean isBadEnv() {
        IBinder binder = BRServiceManager.get().getService(CREDENTIAL_SERVICE);
        return binder != null && binder != this;
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (CredentialRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "CredentialManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest CredentialManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && CredentialRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess() || method.getDeclaringClass() == Object.class) {
            return super.invoke(proxy, method, args);
        }

        if (BActivityThread.getAppConfig() == null) {
            ServiceContractDiagnostics.record("CredentialManager", method.getName(), "rejected",
                    "guest_owner_not_bound");
            throw new SecurityException("CredentialManager requires a bound guest");
        }
        VirtualUserQueries.current();

        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] parameterTypeNames = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            parameterTypeNames[index] = parameterTypes[index].getName();
        }
        CredentialCallPolicy.Decision decision = CredentialCallPolicy.resolveGuestOperation(
                method.getName(), method.getReturnType().getName(), parameterTypeNames);
        ServiceContractDiagnostics.record("CredentialManager", method.getName(),
                decision.action == CredentialCallPolicy.Action.RETURN_FALSE
                        || decision.action == CredentialCallPolicy.Action.RETURN_EMPTY_LIST
                        ? "unavailable" : "rejected",
                decision.reason);

        switch (decision.action) {
            case CALLBACK_ERROR:
                sendCredentialError(method, args, decision);
                return defaultReturnValue(method);
            case RETURN_EMPTY_LIST:
                return Collections.emptyList();
            case RETURN_FALSE:
                return false;
            case REJECT:
                throw new SecurityException("Guest CredentialManager backend is unavailable");
            case UNSUPPORTED_SIGNATURE:
            default:
                throw new UnsupportedOperationException("Unsupported guest CredentialManager signature");
        }
    }

    private static void sendCredentialError(
            Method method, Object[] args, CredentialCallPolicy.Decision decision) throws Throwable {
        if (args == null || decision.callbackIndex < 0 || decision.callbackIndex >= args.length
                || decision.callbackIndex >= method.getParameterTypes().length) {
            throw new IllegalArgumentException("CredentialManager callback is unavailable");
        }
        Object callback = args[decision.callbackIndex];
        if (callback == null) {
            throw new IllegalArgumentException("CredentialManager callback is null");
        }
        try {
            Class<?> callbackType = method.getParameterTypes()[decision.callbackIndex];
            if (!decision.callbackInterface.equals(callbackType.getName())
                    || !callbackType.isInstance(callback)) {
                throw new IllegalArgumentException("CredentialManager callback type is invalid");
            }
            Method onError = callbackType.getMethod("onError", String.class, String.class);
            onError.invoke(callback, decision.errorType, "Guest credential backend is unavailable");
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            throw cause == null ? failure : cause;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("CredentialManager error callback is unavailable", failure);
        }
    }

    private static Object defaultReturnValue(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == void.class) return null;
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0f;
        if (returnType == double.class) return 0d;
        if (returnType == char.class) return (char) 0;
        return null;
    }
}
