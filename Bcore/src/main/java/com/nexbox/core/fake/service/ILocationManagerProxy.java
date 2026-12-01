package com.nexbox.core.fake.service;

import com.nexbox.core.utils.Slog;

import android.app.PendingIntent;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import black.android.location.BRILocationManagerStub;
import black.android.location.provider.BRProviderProperties;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.location.FakeLocationPendingIntentDispatcher;
import com.nexbox.core.fake.frameworks.BLocationManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class ILocationManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ILocationManagerProxy";

    public ILocationManagerProxy() {
        super(BRServiceManager.get().getService(Context.LOCATION_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRILocationManagerStub.get().asInterface(BRServiceManager.get().getService(Context.LOCATION_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.LOCATION_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (LocationManagerRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())
                && "asBinder".equals(method.getName()) && method.getParameterTypes().length == 0) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        LocationGnssCallbackPolicy.BatchOperationDecision batchOperation =
                LocationGnssCallbackPolicy.classifyUnownedBatchOperation(
                        method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), parameterTypeNames(method));
        if (batchOperation != LocationGnssCallbackPolicy.BatchOperationDecision.NONE) {
            String reason = batchOperation
                    == LocationGnssCallbackPolicy.BatchOperationDecision.OWNER_BACKEND_UNAVAILABLE
                    ? "gnss_batch_owner_backend_unavailable"
                    : "gnss_batch_signature_unsupported";
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "rejected", reason);
            throw new UnsupportedOperationException(
                    "Guest GNSS batch owner backend is unavailable");
        }
        if (LocationGnssPermissionPolicy.requiresFineLocation(method.getName())) {
            if (!VirtualLocationAccess.hasCurrentProcessPermission(
                    "android.permission.ACCESS_FINE_LOCATION")) {
                ServiceContractDiagnostics.record("VirtualLocation", method.getName(), "rejected",
                        "fine_permission_or_appop_denied");
                throw new SecurityException("Guest ACCESS_FINE_LOCATION permission is required");
            }
        }
        if (LocationGnssCallbackPolicy.isGuestRegistrationMethodName(method.getName())) {
            LocationGnssCallbackPolicy.rejectGuestRegistration(method);
        }
        if (LocationGnssCallbackPolicy.isGuestRemovalMethodName(method.getName())) {
            LocationGnssCallbackPolicy.validateGuestRemoval(method, args);
        }
        if (GeocoderIdentity.handles(method.getName())) {
            // A forward-geocode query is user input, even if it happens to equal a package name.
            return GeocoderIdentity.invoke(getBase(), method, args);
        }
        if (!LocationGnssCallbackPolicy.handles(method.getName())) {
            MethodParameterUtils.replaceFirstAppPkg(args);
        }

        // Privacy-first: if fake-location disabled, avoid accidentally falling through to the host
        // for location getters / update registration that may not have explicit @ProxyMethod hooks
        // on some OEM/framework builds.
        try {
            if (!BLocationManager.isFakeLocationEnable() && method != null) {
                String n = method.getName();
                if ("getLastLocation".equals(n) || "getLastKnownLocation".equals(n)) {
                    return null;
                }
                if ("requestLocationUpdates".equals(n) || "registerLocationListener".equals(n) || "getCurrentLocation".equals(n)) {
                    return defaultReturn(method);
                }
            }
        } catch (Throwable ignored) {
        }
        
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (LocationManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "LocationManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest LocationManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private static Object defaultReturn(Method method) {
        if (method == null) {
            return null;
        }
        Class<?> rt = method.getReturnType();
        if (rt == null || rt == Void.TYPE) {
            return null;
        }
        if (rt == Boolean.TYPE) {
            return true;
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
        if (rt == Short.TYPE) {
            return (short) 0;
        }
        if (rt == Byte.TYPE) {
            return (byte) 0;
        }
        if (rt == Character.TYPE) {
            return (char) 0;
        }
        return null;
    }

    private static boolean hasVirtualLocationAccess() {
        return VirtualLocationAccess.checkCurrentProcess() != VirtualLocationAccess.Level.DENIED;
    }

    private static LocationHostStatePolicy.Decision requireGuestHostStateQuery(
            Method method, Object[] args) {
        LocationHostStatePolicy.Decision decision = LocationHostStatePolicy.classify(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), parameterTypeNames(method));
        if (decision == null || decision == LocationHostStatePolicy.Decision.REJECT_UNSUPPORTED) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "rejected", "unsupported_guest_location_state_signature");
            throw new UnsupportedOperationException("Unsupported guest location-state signature");
        }
        if (!LocationHostStatePolicy.hasValidArguments(
                decision, method.getParameterTypes(), args)) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "rejected", "malformed_guest_location_state_arguments");
            throw new IllegalArgumentException("Malformed guest location-state query");
        }
        if (!LocationHostStatePolicy.isCurrentUserArgument(
                decision, args, NexBoxCore.getHostUserId(), BActivityThread.getUserId())) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "rejected", "guest_location_user_not_owned");
            throw new SecurityException("Location query targets another Android user");
        }
        return decision;
    }

    private static boolean hasGuestVirtualLocationBackend() {
        return LocationHostStatePolicy.hasVirtualLocationBackend(
                BLocationManager.isFakeLocationEnable(), hasVirtualLocationAccess());
    }

    private static List<String> guestVirtualProviderNames() {
        return Arrays.asList(LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER);
    }

    private static String safeGetInterfaceDescriptor(IBinder binder) {
        if (binder == null) {
            return null;
        }
        try {
            return binder.getInterfaceDescriptor();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isLocalLocationListener(Object listener) {
        return isLocalBinderInterface(listener, LocationListenerBinderPolicy.DESCRIPTOR);
    }

    private static boolean isLocalLocationCallback(Object callback) {
        return isLocalBinderInterface(callback, LocationCallbackBinderPolicy.DESCRIPTOR);
    }

    private static boolean isLocalBinderInterface(Object value, String descriptor) {
        if (!(value instanceof IInterface)) return false;
        IBinder binder;
        try {
            binder = ((IInterface) value).asBinder();
            if (binder == null || binder.queryLocalInterface(descriptor) != value) return false;
            return binder.isBinderAlive() && descriptor.equals(binder.getInterfaceDescriptor());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }

    private static int requireLocalLocationListener(Method method, Object[] args) {
        String[] parameterTypes = parameterTypeNames(method);
        int listenerIndex = LocationListenerBinderPolicy.listenerIndex(method.getName(), parameterTypes);
        boolean local = listenerIndex >= 0 && args != null && listenerIndex < args.length
                && isLocalLocationListener(args[listenerIndex]);
        LocationListenerBinderPolicy.Decision decision =
                LocationListenerBinderPolicy.evaluate(method.getName(), parameterTypes, args, local);
        if (decision == LocationListenerBinderPolicy.Decision.REJECT_REMOTE) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(), "rejected",
                    "guest_location_listener_not_local");
            throw new SecurityException("Location listener must belong to the calling process");
        }
        if (decision == LocationListenerBinderPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(), "unsupported",
                    "guest_location_listener_signature_unsupported");
            throw new UnsupportedOperationException("Unsupported guest location listener signature");
        }
        return listenerIndex;
    }

    private static int requireLocalLocationCallback(Method method, Object[] args) {
        String[] parameterTypes = parameterTypeNames(method);
        int callbackIndex = LocationCallbackBinderPolicy.callbackIndex(method.getName(), parameterTypes);
        boolean local = callbackIndex >= 0 && args != null && callbackIndex < args.length
                && isLocalLocationCallback(args[callbackIndex]);
        LocationCallbackBinderPolicy.Decision decision =
                LocationCallbackBinderPolicy.evaluate(method.getName(), parameterTypes, args, local);
        if (decision == LocationCallbackBinderPolicy.Decision.REJECT_REMOTE) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(), "rejected",
                    "guest_location_callback_not_local");
            throw new SecurityException("Location callback must belong to the calling process");
        }
        if (decision == LocationCallbackBinderPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("LocationManager", method.getName(), "unsupported",
                    "guest_location_callback_signature_unsupported");
            throw new UnsupportedOperationException("Unsupported guest location callback signature");
        }
        return callbackIndex;
    }

    private static IBinder legacyHostBinderCandidate(Object[] args) {
        if (args == null) return null;
        IBinder firstBinder = null;
        for (Object arg : args) {
            if (arg == null) continue;
            IBinder binder = null;
            if (arg instanceof IInterface) {
                try { binder = ((IInterface) arg).asBinder(); }
                catch (Throwable ignored) { }
            } else if (arg instanceof IBinder) {
                binder = (IBinder) arg;
            }
            if (binder == null) continue;
            if (firstBinder == null) firstBinder = binder;
            String descriptor = safeGetInterfaceDescriptor(binder);
            if (descriptor != null
                    && (descriptor.contains("ILocationListener")
                    || descriptor.contains("location.ILocationListener"))) return binder;
        }
        return firstBinder;
    }

    private static PendingIntent findPendingIntent(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof PendingIntent) {
                return (PendingIntent) arg;
            }
        }
        return null;
    }

    @ProxyMethod("registerGnssStatusCallback")
    public static class RegisterGnssStatusCallback extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getLastLocation")
    public static class GetLastLocation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (BLocationManager.isFakeLocationEnable()) {
                return BLocationManager.get().getSystemLocationForCurrentProcess();
            }
            // Privacy-first default: do not forward host location when fake-location disabled.
            return null;
        }
    }

    @ProxyMethod("getLastKnownLocation")
    public static class GetLastKnownLocation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (BLocationManager.isFakeLocationEnable()) {
                return BLocationManager.get().getSystemLocationForCurrentProcess();
            }
            return null;
        }
    }

    @ProxyMethod("requestLocationUpdates")
    public static class RequestLocationUpdates extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (BLocationManager.isFakeLocationEnable()) {
                IBinder listener;
                if (NexBoxCore.get().isGuestProcess()) {
                    int listenerIndex = requireLocalLocationListener(method, args);
                    listener = listenerIndex >= 0 && args[listenerIndex] instanceof IInterface
                            ? ((IInterface) args[listenerIndex]).asBinder() : null;
                } else {
                    listener = legacyHostBinderCandidate(args);
                }
                if (listener != null) {
                    BLocationManager.get().requestLocationUpdates(listener);
                    return defaultReturn(method);
                }

                PendingIntent pendingIntent = findPendingIntent(args);
                if (pendingIntent != null) {
                    FakeLocationPendingIntentDispatcher.register(pendingIntent);
                    return defaultReturn(method);
                }

                // Fake location enabled, but no supported callback type found.
                return defaultReturn(method);
            }
            // Privacy-first: do not register for host location updates when fake disabled.
            return defaultReturn(method);
        }
    }

    @ProxyMethod("registerLocationListener")
    public static class RegisterLocationListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (BLocationManager.isFakeLocationEnable()) {
                IBinder listener;
                if (NexBoxCore.get().isGuestProcess()) {
                    int listenerIndex = requireLocalLocationListener(method, args);
                    listener = listenerIndex >= 0 && args[listenerIndex] instanceof IInterface
                            ? ((IInterface) args[listenerIndex]).asBinder() : null;
                } else {
                    listener = legacyHostBinderCandidate(args);
                }
                if (listener != null) {
                    BLocationManager.get().requestLocationUpdates(listener);
                    return defaultReturn(method);
                }

                PendingIntent pendingIntent = findPendingIntent(args);
                if (pendingIntent != null) {
                    FakeLocationPendingIntentDispatcher.register(pendingIntent);
                    return defaultReturn(method);
                }

                return defaultReturn(method);
            }
            return defaultReturn(method);
        }
    }

    @ProxyMethod("getCurrentLocation")
    public static class GetCurrentLocation extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!BLocationManager.isFakeLocationEnable()) {
                // Privacy-first: avoid forwarding to host.
                return defaultReturn(method);
            }
            int callbackIndex = requireLocalLocationCallback(method, args);

            Location sys = BLocationManager.get().getSystemLocationForCurrentProcess();
            if (sys == null) {
                return defaultReturn(method);
            }

            // Only the verified local guest callback may receive a synthetic location.
            Object callback = null;
            if (callbackIndex >= 0 && args[callbackIndex] instanceof IInterface) {
                callback = args[callbackIndex];
            }
            if (callback != null) {
                try {
                    for (Method m : callback.getClass().getMethods()) {
                        if (m == null) {
                            continue;
                        }
                        if (!"onLocation".equals(m.getName()) && !"onLocationResult".equals(m.getName()) && !"onLocationChanged".equals(m.getName())) {
                            continue;
                        }
                        Class<?>[] p = m.getParameterTypes();
                        if (p == null || p.length != 1) {
                            continue;
                        }
                        if (p[0] == android.location.Location.class) {
                            Location delivery = BLocationManager.get().getSystemLocationForCurrentProcess();
                            if (delivery == null) return defaultReturn(method);
                            m.invoke(callback, delivery);
                            return defaultReturn(method);
                        }
                        if (List.class.isAssignableFrom(p[0])) {
                            Location delivery = BLocationManager.get().getSystemLocationForCurrentProcess();
                            if (delivery == null) return defaultReturn(method);
                            m.invoke(callback, Collections.singletonList(delivery));
                            return defaultReturn(method);
                        }
                        try {
                            Class<?> sliceClass = black.android.content.pm.BRParceledListSlice.getRealClass();
                            if (sliceClass != null && p[0] == sliceClass) {
                                Location delivery = BLocationManager.get().getSystemLocationForCurrentProcess();
                                if (delivery == null) return defaultReturn(method);
                                Object slice = ParceledListSliceCompat.create(Collections.singletonList(delivery));
                                m.invoke(callback, slice);
                                return defaultReturn(method);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable t) {
                    Slog.w(TAG, "getCurrentLocation callback deliver failed: " + t.getMessage(), t);
                }
            }

            if (!NexBoxCore.get().isGuestProcess()) {
                IBinder listener = legacyHostBinderCandidate(args);
                if (listener != null) BLocationManager.get().requestLocationUpdates(listener);
            }
            return defaultReturn(method);
        }
    }

    @ProxyMethod("removeUpdates")
    public static class RemoveUpdates extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            if (!guestProcess) {
                IBinder legacyListener = legacyHostBinderCandidate(args);
                if (legacyListener != null) BLocationManager.get().removeUpdates(legacyListener);
                if (BLocationManager.isFakeLocationEnable()) return defaultReturn(method);
                return method.invoke(who, args);
            }
            int listenerIndex = guestProcess ? requireLocalLocationListener(method, args) : -1;
            PendingIntent pendingIntent = findPendingIntent(args);
            if (pendingIntent != null) {
                FakeLocationPendingIntentDispatcher.unregister(pendingIntent);
            }
            IBinder listener = listenerIndex >= 0 && args[listenerIndex] instanceof IInterface
                    ? ((IInterface) args[listenerIndex]).asBinder()
                    : guestProcess ? null : legacyHostBinderCandidate(args);
            if (listener != null) {
                if (listener != null) BLocationManager.get().removeUpdates(listener);
            }

            if (BLocationManager.isFakeLocationEnable()) {
                return defaultReturn(method);
            }
            try {
                return method.invoke(who, args);
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "Location permission denied for removeUpdates, returning default");
                    return defaultReturn(method);
                }
                throw e;
            }
        }
    }

    @ProxyMethod("unregisterLocationListener")
    public static class UnregisterLocationListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            int listenerIndex = requireLocalLocationListener(method, args);
            if (listenerIndex >= 0 && args[listenerIndex] instanceof IInterface) {
                IBinder listener = ((IInterface) args[listenerIndex]).asBinder();
                if (listener != null) BLocationManager.get().removeUpdates(listener);
            }
            if (BLocationManager.isFakeLocationEnable()) return defaultReturn(method);
            try { return method.invoke(who, args); }
            catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
        }
    }

    @ProxyMethod("getProviderProperties")
    public static class GetProviderProperties extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", "guest_location_provider_properties_unavailable");
                return null;
            }
            Object providerProperties;
            try {
                providerProperties = method.invoke(who, args);
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "Location permission denied for getProviderProperties, returning null");
                    return null;
                }
                throw e;
            }
            if (BLocationManager.isFakeLocationEnable() && hasVirtualLocationAccess()) {
                BRProviderProperties.get(providerProperties)._set_mHasNetworkRequirement(false);
                if (BLocationManager.get().getCell(BActivityThread.getUserId(), BActivityThread.getAppPackageName()) == null) {
                    BRProviderProperties.get(providerProperties)._set_mHasCellRequirement(false);
                }
            }
            return providerProperties;
        }
    }

    @ProxyMethod("isLocationEnabledForUser")
    public static class IsLocationEnabledForUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                boolean enabled = hasGuestVirtualLocationBackend();
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", enabled
                                ? "guest_virtual_location_enabled"
                                : "guest_location_state_unavailable");
                return enabled;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isLocationEnabled")
    public static class IsLocationEnabled extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                boolean enabled = hasGuestVirtualLocationBackend();
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", enabled
                                ? "guest_virtual_location_enabled"
                                : "guest_location_state_unavailable");
                return enabled;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("removeGpsStatusListener")
    public static class RemoveGpsStatusListener extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getBestProvider")
    public static class GetBestProvider extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                String bestProvider = hasGuestVirtualLocationBackend()
                        ? LocationManager.GPS_PROVIDER : null;
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", bestProvider == null
                                ? "guest_location_provider_unavailable"
                                : "guest_virtual_provider_selected");
                return bestProvider;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAllProviders")
    public static class GetAllProviders extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                List<String> providers = hasGuestVirtualLocationBackend()
                        ? guestVirtualProviderNames() : Collections.emptyList();
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", providers.isEmpty()
                                ? "guest_location_provider_list_unavailable"
                                : "guest_virtual_provider_list");
                return providers;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getProviders")
    public static class GetProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                List<String> providers = hasGuestVirtualLocationBackend()
                        ? guestVirtualProviderNames() : Collections.emptyList();
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", providers.isEmpty()
                                ? "guest_location_provider_list_unavailable"
                                : "guest_virtual_provider_list");
                return providers;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isProviderEnabled")
    public static class IsProviderEnabled extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                if (!hasGuestVirtualLocationBackend()) {
                    ServiceContractDiagnostics.record("LocationManager", method.getName(),
                            "defaulted", "guest_location_state_unavailable");
                    return false;
                }
                String provider = (String) args[0];
                boolean enabled = isGuestVirtualProvider(provider);
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", "guest_virtual_provider_state");
                return enabled;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isProviderEnabledForUser")
    public static class isProviderEnabledForUser extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                requireGuestHostStateQuery(method, args);
                if (!hasGuestVirtualLocationBackend()) {
                    ServiceContractDiagnostics.record("LocationManager", method.getName(),
                            "defaulted", "guest_location_state_unavailable");
                    return false;
                }
                String provider = (String) args[0];
                boolean enabled = isGuestVirtualProvider(provider);
                ServiceContractDiagnostics.record("LocationManager", method.getName(),
                        "defaulted", "guest_virtual_provider_state");
                return enabled;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("hasProvider")
    public static class HasProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            requireGuestHostStateQuery(method, args);
            boolean available = hasGuestVirtualLocationBackend()
                    && isGuestVirtualProvider((String) args[0]);
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "defaulted", available
                            ? "guest_virtual_provider_available"
                            : "guest_location_provider_unavailable");
            return available;
        }
    }

    @ProxyMethod("getBackgroundThrottlingWhitelist")
    public static class GetBackgroundThrottlingWhitelist extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            requireGuestHostStateQuery(method, args);
            ServiceContractDiagnostics.record("LocationManager", method.getName(),
                    "defaulted", "guest_background_location_policy_unavailable");
            return new String[0];
        }
    }

    private static boolean targetsCurrentAndroidUser(Object[] args, int userIndex) {
        if (args == null || userIndex >= args.length || !(args[userIndex] instanceof Integer)) return false;
        int user = (Integer) args[userIndex];
        return user == NexBoxCore.getHostUserId() || user == BActivityThread.getUserId();
    }

    private static boolean isGuestVirtualProvider(String provider) {
        return Objects.equals(provider, LocationManager.GPS_PROVIDER)
                || Objects.equals(provider, LocationManager.NETWORK_PROVIDER)
                || Objects.equals(provider, LocationManager.PASSIVE_PROVIDER);
    }

    @ProxyMethod("setExtraLocationControllerPackageEnabled")
    public static class setExtraLocationControllerPackageEnabled extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
