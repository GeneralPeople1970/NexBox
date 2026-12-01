package com.nexbox.core.fake.service;

import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethods;

public final class IMediaCommunicationManagerProxy extends BinderInvocationStub {
    private static final String SERVICE_NAME = "media_communication";
    private static final String DESCRIPTOR = "android.media.IMediaCommunicationService";

    public IMediaCommunicationManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        return getServiceInterface(SERVICE_NAME, DESCRIPTOR);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
    }

    @Override
    protected void onBindMethod() {
        addMethodHook("asBinder", new MethodHook() {
            @Override
            protected Object hook(Object who, Method method, Object[] args) {
                return IMediaCommunicationManagerProxy.this;
            }
        });
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record("MediaCommunication", "transact", "rejected",
                    "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest media communication transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethods({"notifySession2Created", "getSession2Tokens", "registerCallback",
            "unregisterCallback"})
    public static class GuestSession2Namespace extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                try {
                    return method.invoke(who, args);
                } catch (InvocationTargetException failure) {
                    throw failure.getCause() == null ? failure : failure.getCause();
                }
            }
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            MediaCommunicationGuestPolicy.Decision decision =
                    MediaCommunicationGuestPolicy.classify(
                            method.getDeclaringClass().getName(), method.getName(),
                            method.getReturnType().getName(), parameterTypes);
            switch (decision) {
                case SESSION_PUBLISH_UNAVAILABLE:
                    ServiceContractDiagnostics.record("MediaCommunication", method.getName(),
                            "rejected", "guest_session2_publish_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Guest MediaSession2 publication is unavailable");
                case EMPTY_SESSION_LIST:
                    ServiceContractDiagnostics.record("MediaCommunication", method.getName(),
                            "filtered", "guest_session2_namespace_unavailable");
                    return null;
                case CALLBACK_REGISTRATION_UNAVAILABLE:
                    ServiceContractDiagnostics.record("MediaCommunication", method.getName(),
                            "rejected", "guest_session2_callback_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Guest MediaSession2 callbacks are unavailable");
                case CALLBACK_OWNER_UNAVAILABLE:
                    ServiceContractDiagnostics.record("MediaCommunication", method.getName(),
                            "rejected", "guest_session2_callback_owner_unavailable");
                    throw new UnsupportedOperationException(
                            "Guest MediaSession2 callback owner is unavailable");
                case REJECT_UNSUPPORTED_SIGNATURE:
                    ServiceContractDiagnostics.record("MediaCommunication", method.getName(),
                            "rejected", "unsupported_session2_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest MediaSession2 service signature");
                case NONE:
                default:
                    if (MediaCommunicationGuestPolicy.isSensitiveName(method.getName())) {
                        ServiceContractDiagnostics.record("MediaCommunication",
                                method.getName(), "rejected",
                                "unsupported_session2_signature");
                        throw new UnsupportedOperationException(
                                "Unsupported guest MediaSession2 service signature");
                    }
                    return method.invoke(who, args);
            }
        }
    }
}
