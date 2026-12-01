package com.nexbox.core.fake.service;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Process;
import android.os.RemoteException;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.device.DeviceSpoofManager;
import com.nexbox.core.fake.frameworks.BActivityManager;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class TelephonySubscriptionListenerRelay {
    private static final String LISTENER_DESCRIPTOR =
            "com.android.internal.telephony.IOnSubscriptionsChangedListener";
    private static final String READ_PHONE_STATE = "android.permission.READ_PHONE_STATE";
    private static final int MAX_VIRTUAL_LISTENERS = 64;
    private static final long PLATFORM_REGISTRATION_TIMEOUT_MILLIS = 5000L;
    private static final Object LOCK = new Object();
    private static final Map<IBinder, LocalRegistration> LOCAL_REGISTRATIONS =
            new IdentityHashMap<>();
    private static final Map<IBinder, PlatformRoute> PLATFORM_ROUTES = new WeakHashMap<>();
    private static Handler callbackHandler;
    private static HandlerThread callbackThread;

    private enum LocalState {
        PENDING,
        DISPATCHING,
        DELIVERED,
        CLOSED
    }

    private TelephonySubscriptionListenerRelay() { }

    static Object invokeAdd(Object who, Method method, Object[] arguments) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, arguments);
        TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout =
                TelephonyRegistryCallPolicy.subscriptionListenerLayout(method);
        if (layout == null || !layout.registration) {
            reject(method, "unsupported_listener_signature",
                    "Unsupported TelephonyRegistry subscription-listener signature");
        }
        return add(who, method, arguments, layout);
    }

    static Object invokeRemove(Object who, Method method, Object[] arguments) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, arguments);
        TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout =
                TelephonyRegistryCallPolicy.subscriptionListenerLayout(method);
        if (layout == null || layout.registration) {
            reject(method, "unsupported_listener_signature",
                    "Unsupported TelephonyRegistry subscription-listener signature");
        }
        return remove(who, method, arguments, layout);
    }

    private static Object add(Object who, Method method, Object[] arguments,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout) throws Throwable {
        Owner owner = captureOwner(method);
        Object[] mapped = copyArguments(arguments, method, layout);
        TelephonyRegistryCallPolicy.rewriteSubscriptionListenerPackage(method, mapped, layout);
        Callback callback = requireLocalCallback(method, mapped, layout);
        GuestPermissionAccess.enforceCurrent(READ_PHONE_STATE, Process.myPid());

        LocalRegistration local = findLocal(callback.binder);
        if (local != null) {
            requireSameRegistration(method, owner, layout, local.owner, local.kind, local.methodName);
            return null;
        }
        PlatformRoute platform = findPlatform(callback.binder);
        if (platform != null) {
            requireSameRegistration(method, owner, layout, platform.owner, platform.kind,
                    platform.methodName);
            if (awaitPlatform(platform, method)) return null;
            removePlatformRoute(callback.binder, platform);
        }

        if (isVirtualSimEnabled()) return addVirtual(method, callback, owner, layout);
        return addPlatform(who, method, mapped, callback, owner, layout);
    }

    private static Object remove(Object who, Method method, Object[] arguments,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout) throws Throwable {
        Owner owner = captureOwner(method);
        Object[] mapped = copyArguments(arguments, method, layout);
        TelephonyRegistryCallPolicy.rewriteSubscriptionListenerPackage(method, mapped, layout);
        Callback callback = requireLocalCallback(method, mapped, layout);

        LocalRegistration local = findLocal(callback.binder);
        if (local != null) {
            requireSameOwner(method, owner, local.owner);
            requireRemovalKind(method, layout.kind, local.kind);
            removeVirtual(local);
            return null;
        }
        PlatformRoute platform = findPlatform(callback.binder);
        if (platform == null) return null;
        requireSameOwner(method, owner, platform.owner);
        requireRemovalKind(method, layout.kind, platform.kind);
        if (!awaitPlatform(platform, method)) return null;
        if (!isOwnerLive(owner.snapshot)) {
            reject(method, "callback_owner_stale",
                    "TelephonyRegistry listener owner is no longer current");
        }
        Object result = invokePlatform(method, who, mapped);
        removePlatformRoute(callback.binder, platform);
        return result;
    }

    private static Object addVirtual(Method method, Callback callback, Owner owner,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout) {
        Handler handler = getCallbackHandler(method);
        LocalRegistration registration = new LocalRegistration(callback, owner.snapshot,
                method.getName(), layout.kind, handler);
        registration.callbackTask = () -> dispatch(registration);
        synchronized (LOCK) {
            LocalRegistration existing = LOCAL_REGISTRATIONS.get(callback.binder);
            if (existing != null) {
                requireSameRegistration(method, owner, layout, existing.owner, existing.kind,
                        existing.methodName);
                return null;
            }
            if (LOCAL_REGISTRATIONS.size() >= MAX_VIRTUAL_LISTENERS) {
                reject(method, "virtual_listener_limit_reached",
                        "Virtual subscription-listener limit was reached");
            }
            if (PLATFORM_ROUTES.containsKey(callback.binder)) {
                reject(method, "listener_route_mismatch",
                        "TelephonyRegistry listener route cannot change during its lifetime");
            }
            LOCAL_REGISTRATIONS.put(callback.binder, registration);
        }
        if (!handler.post(registration.callbackTask)) {
            synchronized (LOCK) {
                if (LOCAL_REGISTRATIONS.get(callback.binder) == registration) {
                    LOCAL_REGISTRATIONS.remove(callback.binder);
                }
                registration.state = LocalState.CLOSED;
            }
            reject(method, "virtual_callback_dispatch_unavailable",
                    "Guest subscription callback dispatcher is unavailable");
        }
        ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                "registered", "virtual_snapshot_listener");
        return null;
    }

    private static Object addPlatform(Object who, Method method, Object[] mapped, Callback callback,
            Owner owner, TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout)
            throws Throwable {
        for (int attempt = 0; attempt < 2; attempt++) {
            PlatformRoute route;
            boolean created = false;
            synchronized (LOCK) {
                if (LOCAL_REGISTRATIONS.containsKey(callback.binder)) {
                    reject(method, "listener_route_mismatch",
                            "TelephonyRegistry listener route cannot change during its lifetime");
                }
                route = PLATFORM_ROUTES.get(callback.binder);
                if (route == null) {
                    route = new PlatformRoute(owner.snapshot, method.getName(), layout.kind);
                    PLATFORM_ROUTES.put(callback.binder, route);
                    created = true;
                } else {
                    requireSameRegistration(method, owner, layout, route.owner, route.kind,
                            route.methodName);
                }
            }
            if (!created) {
                if (awaitPlatform(route, method)) return null;
                removePlatformRoute(callback.binder, route);
                continue;
            }
            try {
                Object result = invokePlatform(method, who, mapped);
                route.complete(true);
                return result;
            } catch (Throwable failure) {
                removePlatformRoute(callback.binder, route);
                route.complete(false);
                throw failure;
            }
        }
        reject(method, "listener_registration_conflict",
                "TelephonyRegistry listener registration could not be serialized");
        return null;
    }

    private static Object invokePlatform(Method method, Object who, Object[] mapped) throws Throwable {
        try {
            return method.invoke(who, mapped);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if (TelephonyRegistryCallPolicy.shouldRecordRegistrationFailure(
                    method.getName(), cause)) {
                ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                        "rejected", "system_registration_rejected");
            }
            throw cause;
        }
    }

    private static void dispatch(LocalRegistration registration) {
        synchronized (LOCK) {
            if (registration.state != LocalState.PENDING
                    || LOCAL_REGISTRATIONS.get(registration.binder) != registration) return;
            registration.state = LocalState.DISPATCHING;
        }
        if (!isOwnerLive(registration.owner)) {
            closeVirtual(registration, "callback_owner_stale");
            return;
        }
        try {
            GuestPermissionAccess.enforceCurrent(READ_PHONE_STATE, Process.myPid());
        } catch (SecurityException denied) {
            closeVirtual(registration, "callback_permission_revoked");
            return;
        } catch (RuntimeException unavailable) {
            closeVirtual(registration, "callback_permission_unavailable");
            return;
        }
        synchronized (LOCK) {
            if (registration.state != LocalState.DISPATCHING
                    || LOCAL_REGISTRATIONS.get(registration.binder) != registration) return;
        }
        if (!isOwnerLive(registration.owner)) {
            closeVirtual(registration, "callback_owner_stale");
            return;
        }
        try {
            registration.callbackMethod.invoke(registration.callbackInterface);
            synchronized (LOCK) {
                if (registration.state == LocalState.DISPATCHING) {
                    registration.state = LocalState.DELIVERED;
                }
            }
        } catch (InvocationTargetException | IllegalAccessException | RuntimeException failure) {
            closeVirtual(registration, "callback_delivery_failed");
        }
    }

    private static void removeVirtual(LocalRegistration registration) {
        synchronized (LOCK) {
            if (registration.state == LocalState.CLOSED) return;
            registration.state = LocalState.CLOSED;
            if (LOCAL_REGISTRATIONS.get(registration.binder) == registration) {
                LOCAL_REGISTRATIONS.remove(registration.binder);
            }
        }
        registration.handler.removeCallbacks(registration.callbackTask);
        ServiceContractDiagnostics.record("TelephonyRegistry", registration.methodName,
                "unregistered", "virtual_snapshot_listener");
    }

    private static void closeVirtual(LocalRegistration registration, String reason) {
        synchronized (LOCK) {
            if (registration.state == LocalState.CLOSED) return;
            registration.state = LocalState.CLOSED;
            if (LOCAL_REGISTRATIONS.get(registration.binder) == registration) {
                LOCAL_REGISTRATIONS.remove(registration.binder);
            }
        }
        registration.handler.removeCallbacks(registration.callbackTask);
        ServiceContractDiagnostics.record("TelephonyRegistry", registration.methodName,
                "callback", reason);
    }

    private static boolean awaitPlatform(PlatformRoute route, Method method) {
        try {
            if (!route.completed.await(PLATFORM_REGISTRATION_TIMEOUT_MILLIS,
                    TimeUnit.MILLISECONDS)) {
                reject(method, "listener_registration_timeout",
                        "TelephonyRegistry listener registration did not complete");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("TelephonyRegistry listener operation was interrupted",
                    interrupted);
        }
        return route.success;
    }

    private static Object[] copyArguments(Object[] arguments, Method method,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout) {
        if (arguments == null || arguments.length != method.getParameterTypes().length
                || layout.listenerIndex < 0 || layout.listenerIndex >= arguments.length
                || layout.packageIndex < 0 || layout.packageIndex >= arguments.length) {
            reject(method, "unsupported_listener_arguments",
                    "Invalid TelephonyRegistry subscription-listener arguments");
        }
        return arguments.clone();
    }

    private static Callback requireLocalCallback(Method method, Object[] arguments,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout) {
        Class<?> callbackType = method.getParameterTypes()[layout.listenerIndex];
        if (!LISTENER_DESCRIPTOR.equals(callbackType.getName())
                || !(arguments[layout.listenerIndex] instanceof IInterface)) {
            reject(method, "callback_contract_unavailable",
                    "TelephonyRegistry callback interface is unsupported");
        }
        IInterface callback = (IInterface) arguments[layout.listenerIndex];
        IBinder binder = callback.asBinder();
        if (binder == null || !binder.isBinderAlive()
                || binder.queryLocalInterface(LISTENER_DESCRIPTOR) != callback) {
            reject(method, "callback_not_local",
                    "TelephonyRegistry callback must belong to the current process");
        }
        return new Callback(callback, binder, findCallbackMethod(callbackType, method));
    }

    private static Method findCallbackMethod(Class<?> callbackType, Method registrationMethod) {
        Method callbackMethod;
        try {
            callbackMethod = callbackType.getMethod("onSubscriptionsChanged");
        } catch (ReflectiveOperationException | RuntimeException ordinaryFailure) {
            try {
                callbackMethod = HiddenApiBypass.getDeclaredMethod(
                        callbackType, "onSubscriptionsChanged");
            } catch (NoSuchMethodException bypassFailure) {
                reject(registrationMethod, "callback_contract_unavailable",
                        "TelephonyRegistry callback method is unavailable");
                return null;
            }
        }
        if (callbackMethod == null || callbackMethod.getReturnType() != void.class
                || callbackMethod.getParameterTypes().length != 0) {
            reject(registrationMethod, "callback_contract_unavailable",
                    "TelephonyRegistry callback method contract is unsupported");
        }
        return callbackMethod;
    }

    private static Owner captureOwner(Method method) {
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null || config.packageName == null || config.packageName.isEmpty()
                || config.userId < 0 || config.userGeneration <= 0L || config.buid <= 0
                || config.token == null) {
            reject(method, "guest_identity_unavailable",
                    "A bound guest identity is required for TelephonyRegistry listeners");
        }
        try {
            VirtualUserQueries.current();
        } catch (RemoteException | RuntimeException failure) {
            ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                    "rejected", "guest_identity_unavailable");
            throw new IllegalStateException("Virtual TelephonyRegistry listener owner is unavailable",
                    failure);
        }
        ConnectivityCallbackPolicy.OwnerSnapshot snapshot =
                new ConnectivityCallbackPolicy.OwnerSnapshot(Process.myPid(), config);
        if (!isOwnerLive(snapshot)) {
            reject(method, "guest_identity_unavailable",
                    "A current guest process is required for TelephonyRegistry listeners");
        }
        return new Owner(snapshot);
    }

    private static boolean isOwnerLive(ConnectivityCallbackPolicy.OwnerSnapshot owner) {
        if (!NexBoxCore.get().isGuestProcess() || owner == null
                || owner.ownerPid != Process.myPid()) return false;
        AppConfig current = BActivityThread.getAppConfig();
        if (!ConnectivityCallbackPolicy.matchesOwner(owner, Process.myPid(), current)) return false;
        try {
            VirtualUserQueries.current();
            IBActivityManagerService service = BActivityManager.get().getService();
            if (service == null) return false;
            AppConfig live = service.resolveProviderCaller(owner.ownerPid, owner.processToken);
            return ConnectivityCallbackPolicy.matchesOwner(owner, Process.myPid(), live);
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    private static Handler getCallbackHandler(Method method) {
        synchronized (LOCK) {
            if (callbackHandler != null) {
                if (callbackThread == null || !callbackThread.isAlive()) {
                    reject(method, "virtual_callback_dispatch_unavailable",
                            "Guest subscription callback dispatcher stopped unexpectedly");
                }
                return callbackHandler;
            }
            HandlerThread thread = new HandlerThread("NexBox-TelephonySubscription",
                    Process.THREAD_PRIORITY_BACKGROUND);
            try {
                thread.start();
                callbackHandler = new Handler(thread.getLooper());
                callbackThread = thread;
                return callbackHandler;
            } catch (RuntimeException failure) {
                thread.quitSafely();
                reject(method, "virtual_callback_dispatch_unavailable",
                        "Guest subscription callback dispatcher is unavailable");
            }
            return null;
        }
    }

    private static boolean isVirtualSimEnabled() {
        if (!DeviceSpoofManager.isCurrentProcessEnabled()) return false;
        return DeviceSpoofManager.getCurrentProfile().simProfile.enabled;
    }

    private static LocalRegistration findLocal(IBinder binder) {
        synchronized (LOCK) {
            return LOCAL_REGISTRATIONS.get(binder);
        }
    }

    private static PlatformRoute findPlatform(IBinder binder) {
        synchronized (LOCK) {
            return PLATFORM_ROUTES.get(binder);
        }
    }

    private static void removePlatformRoute(IBinder binder, PlatformRoute route) {
        synchronized (LOCK) {
            if (PLATFORM_ROUTES.get(binder) == route) PLATFORM_ROUTES.remove(binder);
        }
    }

    private static void requireSameRegistration(Method method, Owner owner,
            TelephonyRegistryCallPolicy.SubscriptionListenerLayout layout,
            ConnectivityCallbackPolicy.OwnerSnapshot existingOwner,
            TelephonyRegistryCallPolicy.SubscriptionListenerKind existingKind,
            String existingMethodName) {
        requireSameOwner(method, owner, existingOwner);
        if (layout.kind != existingKind || !method.getName().equals(existingMethodName)) {
            reject(method, "listener_route_mismatch",
                    "TelephonyRegistry callback is already registered for another listener route");
        }
    }

    private static void requireSameOwner(Method method, Owner owner,
            ConnectivityCallbackPolicy.OwnerSnapshot existingOwner) {
        if (!ConnectivityCallbackPolicy.matchesOwner(existingOwner,
                owner.snapshot.ownerPid, BActivityThread.getAppConfig())) {
            reject(method, "callback_owner_mismatch",
                    "TelephonyRegistry callback belongs to another guest lifetime");
        }
    }

    private static void requireRemovalKind(Method method,
            TelephonyRegistryCallPolicy.SubscriptionListenerKind removalKind,
            TelephonyRegistryCallPolicy.SubscriptionListenerKind registrationKind) {
        if (removalKind != TelephonyRegistryCallPolicy.SubscriptionListenerKind.ANY
                && removalKind != registrationKind) {
            reject(method, "listener_route_mismatch",
                    "TelephonyRegistry listener removal does not match its registration");
        }
    }

    private static void reject(Method method, String reason, String message) {
        ServiceContractDiagnostics.record("TelephonyRegistry",
                method == null ? "subscriptionListener" : method.getName(), "rejected", reason);
        throw new SecurityException(message);
    }

    private static final class Callback {
        final IInterface listener;
        final IBinder binder;
        final Method callbackMethod;

        Callback(IInterface listener, IBinder binder, Method callbackMethod) {
            this.listener = listener;
            this.binder = binder;
            this.callbackMethod = callbackMethod;
        }
    }

    private static final class Owner {
        final ConnectivityCallbackPolicy.OwnerSnapshot snapshot;

        Owner(ConnectivityCallbackPolicy.OwnerSnapshot snapshot) {
            this.snapshot = snapshot;
        }
    }

    private static final class LocalRegistration {
        final IInterface callbackInterface;
        final IBinder binder;
        final Method callbackMethod;
        final ConnectivityCallbackPolicy.OwnerSnapshot owner;
        final String methodName;
        final TelephonyRegistryCallPolicy.SubscriptionListenerKind kind;
        final Handler handler;
        volatile LocalState state = LocalState.PENDING;
        Runnable callbackTask;

        LocalRegistration(Callback callback, ConnectivityCallbackPolicy.OwnerSnapshot owner,
                String methodName, TelephonyRegistryCallPolicy.SubscriptionListenerKind kind,
                Handler handler) {
            this.callbackInterface = callback.listener;
            this.binder = callback.binder;
            this.callbackMethod = callback.callbackMethod;
            this.owner = owner;
            this.methodName = methodName;
            this.kind = kind;
            this.handler = handler;
        }
    }

    private static final class PlatformRoute {
        final ConnectivityCallbackPolicy.OwnerSnapshot owner;
        final String methodName;
        final TelephonyRegistryCallPolicy.SubscriptionListenerKind kind;
        final CountDownLatch completed = new CountDownLatch(1);
        volatile boolean success;

        PlatformRoute(ConnectivityCallbackPolicy.OwnerSnapshot owner, String methodName,
                TelephonyRegistryCallPolicy.SubscriptionListenerKind kind) {
            this.owner = owner;
            this.methodName = methodName;
            this.kind = kind;
        }

        void complete(boolean value) {
            success = value;
            completed.countDown();
        }
    }
}
