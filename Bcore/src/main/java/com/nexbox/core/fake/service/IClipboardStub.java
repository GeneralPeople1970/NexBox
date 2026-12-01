package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Binder;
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
import com.nexbox.core.utils.TextInputDiagnostics.Component;

/** Keep guest Context identities intact, and translate only calls crossing into system_server. */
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
        Slog.dLazy(TextInputDiagnostics.TAG, () -> "component=CLIPBOARD stage=installed route=SYSTEM");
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
        if (!"removePrimaryClipChangedListener".equals(method.getName())) {
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                ServiceContractDiagnostics.record("Clipboard", method.getName(), "rejected",
                        "guest_generation_unavailable");
                throw new SecurityException("Clipboard guest generation is unavailable");
            }
        }
        Object[] mapped = args == null ? null : args.clone();
        boolean identityMapped = ClipboardCallPolicy.rewrite(method, mapped,
                NexBoxCore.getHostPkg(), BActivityThread.getUserId(), NexBoxCore.getHostUserId());
        if (!ClipboardCallPolicy.isSupportedGuestCall(method, identityMapped)) {
            throw new UnsupportedOperationException("Unsupported guest clipboard call: "
                    + TextInputDiagnostics.signature(method));
        }
        if (ClipboardCallPolicy.requiresVirtualClipboardBackend(method)) {
            ServiceContractDiagnostics.record("Clipboard", method.getName(), "rejected",
                    "guest_virtual_clipboard_backend_unavailable");
            throw new SecurityException(
                    "Guest clipboard access requires a virtual clipboard backend");
        }
        IInterface listener = null;
        boolean addingListener = "addPrimaryClipChangedListener".equals(method.getName());
        boolean removingListener = "removePrimaryClipChangedListener".equals(method.getName());
        if (addingListener || removingListener) {
            if (mapped == null || mapped.length == 0 || !(mapped[0] instanceof IInterface)) {
                throw new IllegalArgumentException("Clipboard listener is unavailable");
            }
            listener = (IInterface) mapped[0];
        }
        String contract = Slog.isLoggable(TextInputDiagnostics.TAG, android.util.Log.ERROR)
                ? "signature=" + TextInputDiagnostics.signature(method)
                        + " identity=" + (identityMapped ? "HOST" : "UNCHANGED") : "";
        if (listener != null) {
            return invokeGuestListenerCall(method, mapped, contract, listener,
                    addingListener, removingListener);
        }
        return invokeGuestCallThrough(method, mapped, contract);
    }

    private Object invokeGuestListenerCall(Method method, Object[] mapped, String contract,
            IInterface listener, boolean addingListener, boolean removingListener) throws Throwable {
        synchronized (listener.asBinder()) {
            if (removingListener
                    && !ClipboardCallPolicy.mayRemoveClipboardListener(
                    ClipboardListenerRelay.isLocalListener(listener),
                    ClipboardListenerRelay.hasOwnerRegistration(listener))) {
                ServiceContractDiagnostics.record("Clipboard", method.getName(), "rejected",
                        "guest_clipboard_listener_not_owned");
                return null;
            }
            mapped[0] = addingListener
                    ? ClipboardListenerRelay.wrap(listener)
                    : ClipboardListenerRelay.forRemoval(listener);
            try {
                Object result = invokeGuestCallThrough(method, mapped, contract);
                if (addingListener) ClipboardListenerRelay.registrationSucceeded(listener);
                if (removingListener) ClipboardListenerRelay.registrationRemoved(listener);
                return result;
            } catch (Throwable failure) {
                if (addingListener) ClipboardListenerRelay.registrationFailed(listener);
                throw failure;
            }
        }
    }

    private Object invokeGuestCallThrough(Method method, Object[] mapped, String contract) throws Throwable {
        return TextInputDiagnostics.call(Component.CLIPBOARD, method.getName(), contract, () -> {
            long identity = Binder.clearCallingIdentity();
            try {
                return invokePlatform(method, mapped);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        });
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
