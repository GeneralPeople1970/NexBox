package com.nexbox.core.fake.service;

import android.os.Bundle;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import black.android.os.BRServiceManager;
import black.android.view.BRIAutoFillManagerStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;

public class IAutofillManagerProxy extends BinderInvocationStub {
    public static final String TAG = "AutofillManagerStub";

    public IAutofillManagerProxy() {
        super(BRServiceManager.get().getService("autofill"));
    }

    @Override
    protected Object getWho() {
        return BRIAutoFillManagerStub.get().asInterface(BRServiceManager.get().getService("autofill"));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("autofill");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return super.invoke(proxy, method, args);

        AutofillCallPolicy.Action action = AutofillCallPolicy.action(method);
        if (action == AutofillCallPolicy.Action.INTERFACE_METADATA) {
            if ("asBinder".equals(method.getName())) return this;
            return super.invoke(proxy, method, args);
        }

        if (method.getDeclaringClass() == Object.class) {
            switch (method.getName()) {
                case "equals":
                    return args != null && args.length == 1 && proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "GuestAutofillUnavailable";
                default:
                    return null;
            }
        }

        if (action == AutofillCallPolicy.Action.UNSUPPORTED
                && method.getReturnType() == void.class
                && AutofillCallPolicy.resultReceiverIndex(method) >= 0) {
            int receiverIndex = AutofillCallPolicy.resultReceiverIndex(method);
            int resultCode;
            switch (method.getName()) {
                case "startSession":
                    resultCode = AutofillCallPolicy.noSessionId();
                    break;
                case "restoreSession":
                case "addClient":
                    resultCode = 0;
                    break;
                default:
                    record(method, "rejected", "unsupported_method_signature");
                    throw new UnsupportedOperationException(
                            "Autofill result contract is unavailable to guest processes");
            }
            sendResultReceiver(args, receiverIndex, resultCode);
            record(method, "rejected", "unsupported_method_signature");
            return null;
        }

        switch (action) {
            case NO_SESSION:
                sendResultReceiver(args, AutofillCallPolicy.resultReceiverIndex(method),
                        AutofillCallPolicy.noSessionId());
                record(method, "rejected", "guest_autofill_backend_unavailable");
                return null;
            case RESTORE_SESSION:
                sendResultReceiver(args, AutofillCallPolicy.resultReceiverIndex(method), 0);
                record(method, "rejected", "guest_autofill_backend_unavailable");
                return null;
            case ADD_CLIENT:
                sendResultReceiver(args, AutofillCallPolicy.resultReceiverIndex(method), 0);
                record(method, "rejected", "guest_autofill_backend_unavailable");
                return null;
            case DISABLED_QUERY:
                sendResultReceiver(args, AutofillCallPolicy.resultReceiverIndex(method), 0);
                record(method, "rejected", "guest_autofill_backend_unavailable");
                return null;
            case LOCAL_NOOP:
                record(method, "rejected", "guest_autofill_backend_unavailable");
                return null;
            case SETUP_REJECTED:
                record(method, "rejected", "guest_autofill_backend_unavailable");
                throw new SecurityException(
                        "Autofill service configuration is unavailable to guest processes");
            case UNSUPPORTED:
            default:
                record(method, "rejected", "unsupported_method_signature");
                throw new UnsupportedOperationException(
                        "Autofill service method is unavailable to guest processes");
        }
    }

    @Override
    public boolean transact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags)
            throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record("Autofill", "transact", "rejected",
                    "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Autofill Binder transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private static void sendResultReceiver(Object[] args, int receiverIndex, int resultCode)
            throws Throwable {
        if (args == null || receiverIndex < 0 || receiverIndex >= args.length
                || args[receiverIndex] == null) {
            throw new SecurityException("Autofill result receiver is unavailable");
        }
        Object receiver = args[receiverIndex];
        Method sendMethod = null;
        for (Method candidate : receiver.getClass().getMethods()) {
            Class<?>[] parameterTypes = candidate.getParameterTypes();
            if ("send".equals(candidate.getName()) && parameterTypes.length == 2
                    && parameterTypes[0] == int.class
                    && Bundle.class.isAssignableFrom(parameterTypes[1])) {
                sendMethod = candidate;
                break;
            }
        }
        if (sendMethod == null) {
            throw new SecurityException("Autofill result receiver signature is unsupported");
        }
        try {
            sendMethod.invoke(receiver, resultCode, new Bundle());
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    private static void record(Method method, String stage, String reason) {
        ServiceContractDiagnostics.record("Autofill", method.getName(), stage, reason);
    }

}
