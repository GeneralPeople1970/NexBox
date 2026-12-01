package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Bundle;
import android.content.ClipData;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import black.android.content.BRClipboardManager;
import black.android.content.BRIClipboardStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.TextInputDiagnostics;

/** Keep guest Context identities intact; guest clipboard calls use the isolated core backend. */
public final class IClipboardStub extends BinderInvocationStub {
    private static volatile IClipboardStub sInstalled;
    private static final Map<Object, Boolean> CACHED_MANAGERS = Collections.synchronizedMap(new WeakHashMap<>());
    private final IBinder mPlatformBinder;
    private IInterface mClipboard;

    public IClipboardStub() {
        this(findOriginalBinder());
    }

    private IClipboardStub(IBinder binder) {
        super(binder);
        mPlatformBinder = binder;
    }

    private static IBinder findOriginalBinder() {
        IBinder binder = BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE);
        // HookManager can be initialized again. Do not make a second proxy delegate
        // to the first one instead of retaining the real Binder service.
        while (binder instanceof IClipboardStub) {
            binder = ((IClipboardStub) binder).mPlatformBinder;
        }
        return binder;
    }

    @Override
    protected Object getWho() {
        // Retain the real service. A re-injection must not wrap our own cached Binder again.
        if (mClipboard == null) {
            mClipboard = BRIClipboardStub.getWithException().asInterface(mPlatformBinder);
            if (mClipboard == null) throw new IllegalStateException("Clipboard service is unavailable");
        }
        return mClipboard;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.CLIPBOARD_SERVICE);
        sInstalled = this;
        // Pre-O/vendor frameworks may cache a static service, while current Android caches
        // it on each ClipboardManager instance. Replace both, including managers created early.
        if (BRClipboardManager.get()._check_sService() != null) {
            BRClipboardManager.get()._set_sService((IInterface) proxyInvocation);
        }
        synchronized (CACHED_MANAGERS) {
            for (Object manager : CACHED_MANAGERS.keySet()) replaceManagerService(manager);
        }
        fixContext(NexBoxCore.getContext());
        fixContext(BActivityThread.getApplication());
        Slog.dLazy(TextInputDiagnostics.TAG, () -> "component=CLIPBOARD stage=installed route=VIRTUAL");
    }

    public static void fixContext(Context context) {
        IClipboardStub hook = sInstalled;
        if (context == null || hook == null || hook.getProxyInvocation() == null) return;
        Object manager = context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        CACHED_MANAGERS.put(manager, Boolean.TRUE);
        hook.replaceManagerService(manager);
    }

    private void replaceManagerService(Object manager) {
        if (BRClipboardManager.get(manager)._check_mService() != null) {
            BRClipboardManager.getWithException(manager)._set_mService((IInterface) getProxyInvocation());
            if (BRClipboardManager.getWithException(manager).mService() != getProxyInvocation()) {
                throw new IllegalStateException("Clipboard manager still holds an unadapted service");
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        if (BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE) != this) return true;
        if (BRClipboardManager.get()._check_sService() != null
                && BRClipboardManager.get().sService() != getProxyInvocation()) return true;
        synchronized (CACHED_MANAGERS) {
            for (Object manager : CACHED_MANAGERS.keySet()) {
                if (BRClipboardManager.get(manager)._check_mService() != null
                        && BRClipboardManager.get(manager).mService() != getProxyInvocation()) return true;
            }
        }
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) {
            return ClipboardCallPolicy.exposeGuestWrapper(NexBoxCore.get().isGuestProcess())
                    ? this : mPlatformBinder;
        }
        if (!NexBoxCore.get().isGuestProcess() || method.getDeclaringClass() == Object.class) {
            return invokePlatform(method, args);
        }
        if (!ClipboardCallPolicy.isClipboardServiceDescriptor(
                method.getDeclaringClass().getName())) {
            ServiceContractDiagnostics.record("Clipboard", method.getName(), "rejected",
                    "unsupported_service_descriptor");
            throw new UnsupportedOperationException("Unsupported guest clipboard service descriptor");
        }
        if (BActivityThread.getAppConfig() == null) {
            throw new SecurityException("A bound guest clipboard identity is required");
        }
        Object[] mapped = args == null ? null : args.clone();
        boolean identityMapped = ClipboardCallPolicy.rewrite(method, mapped,
                NexBoxCore.getHostPkg(), BActivityThread.getUserId(), NexBoxCore.getHostUserId());
        if (!ClipboardCallPolicy.isSupportedGuestCall(method, identityMapped)) {
            ServiceContractDiagnostics.record("Clipboard", method.getName(), "rejected", "unsupported_signature");
            throw new UnsupportedOperationException("Unsupported guest clipboard call: "
                    + TextInputDiagnostics.signature(method));
        }
        ClipboardCallPolicy.requireDefaultDevice(method, args);
        Bundle request = VirtualClipboardClient.request();
        switch (method.getName()) {
            case "setPrimaryClip":
                request.putParcelable("clip", (ClipData) args[0]);
                VirtualClipboardClient.call("set", request);
                return null;
            case "clearPrimaryClip":
                VirtualClipboardClient.call("clear", request);
                return null;
            case "getPrimaryClip":
            case "getUserPrimaryClip":
                return VirtualClipboardClient.call("get", request).getParcelable("clip");
            case "getPrimaryClipDescription":
                return VirtualClipboardClient.call("description", request).getParcelable("description");
            case "hasPrimaryClip":
                return VirtualClipboardClient.call("has", request).getBoolean("value");
            case "hasClipboardText":
                return VirtualClipboardClient.call("hasText", request).getBoolean("value");
            case "addPrimaryClipChangedListener":
            case "removePrimaryClipChangedListener":
                if (args == null || args.length == 0 || !(args[0] instanceof IInterface)) {
                    throw new IllegalArgumentException("Clipboard listener is unavailable");
                }
                IInterface listener = (IInterface) args[0];
                if (!ClipboardListenerRelay.isLocalListener(listener)) {
                    throw new SecurityException("Clipboard listener must belong to this process");
                }
                boolean adding = "addPrimaryClipChangedListener".equals(method.getName());
                synchronized (listener.asBinder()) {
                    if (!adding && !ClipboardListenerRelay.hasOwnerRegistration(listener)) return null;
                    IInterface relay = adding ? ClipboardListenerRelay.wrap(listener) : ClipboardListenerRelay.forRemoval(listener);
                    try {
                        request.putBinder("listener", relay.asBinder());
                        if (adding) ClipboardListenerRelay.prepareRegistration(relay, request);
                        Bundle receipt = VirtualClipboardClient.call(adding ? "addListener" : "removeListener", request);
                        if (adding) ClipboardListenerRelay.registrationSucceeded(listener, receipt.getLong("registrationId"));
                        else ClipboardListenerRelay.registrationRemoved(listener);
                        return null;
                    } catch (Throwable failure) {
                        if (adding) ClipboardListenerRelay.registrationFailed(listener);
                        throw failure;
                    }
                }
            default:
                throw new UnsupportedOperationException("Unsupported virtual clipboard operation");
        }
    }

    private Object invokePlatform(Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(mClipboard, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (ClipboardCallPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record("Clipboard", "transact", "rejected",
                    "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Clipboard transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
