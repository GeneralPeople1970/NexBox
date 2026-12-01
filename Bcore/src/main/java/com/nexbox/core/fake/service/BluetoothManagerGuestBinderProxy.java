package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.Slog;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import black.android.os.BRServiceManager;

final class BluetoothManagerGuestBinderProxy extends BinderInvocationStub {
    static final String SERVICE_NAME = "bluetooth_manager";
    private static final String TAG = "BluetoothManagerGuestBinderProxy";
    private static final String CALLBACK_DESCRIPTOR =
            "android.bluetooth.IBluetoothManagerCallback";

    private static volatile BluetoothManagerGuestBinderProxy installedProxy;
    private final IBinder originalBinder;
    private final String descriptor;
    private volatile boolean unavailable;
    private final AtomicBoolean unavailableReported = new AtomicBoolean();

    private BluetoothManagerGuestBinderProxy(IBinder originalBinder, String descriptor) {
        super(originalBinder);
        this.originalBinder = originalBinder;
        this.descriptor = descriptor;
    }

    static synchronized boolean installForGuest() {
        if (!NexBoxCore.get().isGuestProcess()) return true;
        try {
            Map<String, IBinder> cache = BRServiceManager.get().sCache();
            IBinder cachedBinder = cache.get(SERVICE_NAME);
            if (cachedBinder instanceof BluetoothManagerGuestBinderProxy) {
                BluetoothManagerGuestBinderProxy existing =
                        (BluetoothManagerGuestBinderProxy) cachedBinder;
                installedProxy = existing;
                if (existing.isHealthy(cache)) return true;
                existing.markUnavailable("existing_proxy_unhealthy", null);
                return false;
            }
            if (cachedBinder instanceof BinderInvocationStub) {
                return recordPartial("another_binder_proxy_present", null);
            }

            IBinder originalBinder = cachedBinder;
            if (originalBinder == null) {
                originalBinder = BRServiceManager.get().getService(SERVICE_NAME);
            }
            if (originalBinder == null || originalBinder instanceof BinderInvocationStub) {
                return recordPartial("service_binder_unavailable_or_wrapped", null);
            }
            if (!originalBinder.isBinderAlive()) {
                return recordPartial("service_binder_dead", null);
            }

            String descriptor = originalBinder.getInterfaceDescriptor();
            if (!BluetoothManagerGuestCallPolicy.DESCRIPTOR.equals(descriptor)) {
                return recordPartial("service_descriptor_unexpected", null);
            }

            BluetoothManagerGuestBinderProxy proxy =
                    new BluetoothManagerGuestBinderProxy(originalBinder, descriptor);
            proxy.injectHook();
            if (!proxy.hasInstalledProxy()) {
                return recordPartial("typed_proxy_unavailable", null);
            }

            cache.put(SERVICE_NAME, proxy);
            if (cache.get(SERVICE_NAME) != proxy) {
                proxy.unavailable = true;
                return recordPartial("service_cache_replacement_unconfirmed", null);
            }
            installedProxy = proxy;
            ServiceContractDiagnostics.record("Bluetooth", "IBluetoothManager",
                    "installed", "guest_direct_manager_calls_gated");
            return true;
        } catch (RemoteException | RuntimeException | LinkageError failure) {
            return recordPartial("manager_proxy_install_failed", failure);
        }
    }

    private boolean isHealthy(Map<String, IBinder> cache) {
        if (unavailable || getProxyInvocation() == null) return false;
        if (!originalBinder.isBinderAlive()) {
            markUnavailable("service_binder_dead", null);
            return false;
        }
        if (cache.get(SERVICE_NAME) != this) {
            markUnavailable("service_cache_ownership_lost", null);
            return false;
        }
        return true;
    }

    @Override
    public boolean isBadEnv() {
        if (!NexBoxCore.get().isGuestProcess()) return false;
        try {
            return !isHealthy(BRServiceManager.get().sCache());
        } catch (RuntimeException | LinkageError failure) {
            markUnavailable("service_cache_unavailable", failure);
            return true;
        }
    }

    private static boolean recordPartial(String reason, Throwable failure) {
        ServiceContractDiagnostics.record("Bluetooth", "IBluetoothManager",
                "partial", reason);
        if (failure != null) {
            Slog.w(TAG, "Bluetooth manager guest gate is partial: " + reason, failure);
        } else {
            Slog.w(TAG, "Bluetooth manager guest gate is partial: " + reason);
        }
        return false;
    }

    private void markUnavailable(String reason, Throwable failure) {
        unavailable = true;
        if (!unavailableReported.compareAndSet(false, true)) return;
        recordPartial(reason, failure);
    }

    private boolean ensureServiceCacheOwnership() {
        if (unavailable || !originalBinder.isBinderAlive()) {
            markUnavailable("service_binder_unavailable", null);
            return false;
        }
        try {
            Map<String, IBinder> cache = BRServiceManager.get().sCache();
            IBinder current = cache.get(SERVICE_NAME);
            if (current == this) return true;
            if (current == null || current == originalBinder) {
                cache.put(SERVICE_NAME, this);
                if (cache.get(SERVICE_NAME) == this) return true;
            }
            markUnavailable("service_cache_ownership_lost", null);
        } catch (RuntimeException | LinkageError failure) {
            markUnavailable("service_cache_unavailable", failure);
        }
        return false;
    }

    @Override
    protected Object getWho() {
        return getServiceInterface(originalBinder, descriptor);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        ensureServiceCacheOwnership();
        String methodName = method.getName();
        if (method.getDeclaringClass() == Object.class) {
            switch (methodName) {
                case "toString":
                    return "BluetoothManagerGuestBinderProxy";
                case "hashCode":
                    return System.identityHashCode(this);
                case "equals":
                    return args != null && args.length == 1 && args[0] == proxy;
                default:
                    throw new UnsupportedOperationException("Unsupported Bluetooth manager object method");
            }
        }
        if ("asBinder".equals(methodName) && method.getParameterCount() == 0
                && IBinder.class.isAssignableFrom(method.getReturnType())) {
            return this;
        }

        BluetoothManagerGuestCallPolicy.Decision decision =
                BluetoothManagerGuestCallPolicy.classify(method.getDeclaringClass().getName(),
                        methodName, method.getReturnType().getName(), parameterNames(method));
        switch (decision) {
            case FORWARD_INTERFACE_METADATA:
                return forwardIfAlive(proxy, method, args);
            case FORWARD_LOCAL_CALLBACK:
                if (!hasCurrentProcessCallback(method, args)) {
                    return reject(method, "guest_manager_callback_not_local");
                }
                return forwardIfAlive(proxy, method, args);
            case LOCAL_FALSE:
                recordDefault(methodName, "guest_bluetooth_manager_state_unavailable");
                return Boolean.FALSE;
            case LOCAL_OFF:
                recordDefault(methodName, "guest_bluetooth_manager_state_unavailable");
                return 10;
            case LOCAL_DISABLED:
                recordDefault(methodName, "guest_bluetooth_manager_snoop_mode_unavailable");
                return 0;
            case LOCAL_NULL:
                recordDefault(methodName, "guest_bluetooth_manager_identity_unavailable");
                return null;
            case REJECT_MUTATION:
                return reject(method, "guest_bluetooth_manager_backend_unavailable");
            case REJECT_UNSUPPORTED:
            default:
                String reason = BluetoothManagerGuestCallPolicy.isKnownHighRiskMethodName(methodName)
                        ? "unsupported_bluetooth_manager_signature"
                        : "guest_bluetooth_manager_method_unsupported";
                return reject(method, reason);
        }
    }

    private Object forwardIfAlive(Object proxy, Method method, Object[] args) throws Throwable {
        if (!ensureServiceCacheOwnership()) {
            return reject(method, "bluetooth_manager_binder_unavailable");
        }
        return super.invoke(proxy, method, args);
    }

    private static Object reject(Method method, String reason) {
        ServiceContractDiagnostics.record("Bluetooth", method.getName(), "rejected", reason);
        if (boolean.class.equals(method.getReturnType())
                || Boolean.class.equals(method.getReturnType())) {
            return Boolean.FALSE;
        }
        if (void.class.equals(method.getReturnType())) {
            throw new UnsupportedOperationException(
                    "Bluetooth manager operation is unavailable to this guest");
        }
        if (!method.getReturnType().isPrimitive()) return null;
        throw new UnsupportedOperationException(
                "Bluetooth manager operation is unavailable to this guest");
    }

    private static void recordDefault(String methodName, String reason) {
        ServiceContractDiagnostics.record("Bluetooth", methodName, "defaulted", reason);
    }

    private static boolean hasCurrentProcessCallback(Method method, Object[] args) {
        if (args == null || args.length != 1 || args[0] == null
                || method.getParameterTypes().length != 1
                || !CALLBACK_DESCRIPTOR.equals(method.getParameterTypes()[0].getName())
                || !(args[0] instanceof IInterface)) {
            return false;
        }
        IInterface callback = (IInterface) args[0];
        IBinder callbackBinder = callback.asBinder();
        return callbackBinder != null
                && CALLBACK_DESCRIPTOR.equals(method.getParameterTypes()[0].getName())
                && callbackBinder.queryLocalInterface(CALLBACK_DESCRIPTOR) == callback;
    }

    private static String[] parameterNames(Method method) {
        Class<?>[] parameters = method.getParameterTypes();
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            names[index] = parameters[index].getName();
        }
        return names;
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()) {
            ServiceContractDiagnostics.record("Bluetooth", "transact",
                    "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Bluetooth manager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    public void dump(java.io.FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawDump("dump");
        super.dump(fd, args);
    }

    @Override
    public void dumpAsync(java.io.FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawDump("dumpAsync");
        super.dumpAsync(fd, args);
    }
}
