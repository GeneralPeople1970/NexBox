package com.nexbox.core.core.system.am;

import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PathPermission;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcelable;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.user.BUserStatus;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.fake.delegate.ProviderRoutePolicy;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import com.nexbox.core.fake.service.context.providers.SettingsProviderCallPolicy;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Process-local core registry. No observer or callback survives its owner/user/provider lifetime. */
public final class VirtualContentObservers {
    private static final int MAX_OBSERVERS = 2048;
    private static final int MAX_PROCESS_REGISTRATIONS = 256;
    private static final int MAX_URIS = 256;
    private static final int OBSERVE_MODE = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int NOTIFY_MODE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final Object LOCK = new Object();
    private static final Map<IBinder, Endpoint> ENDPOINTS = new LinkedHashMap<>();
    private static final ThreadPoolExecutor CLEANUP = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_OBSERVERS), task -> {
                Thread thread = new Thread(task, "NexBox-ObserverCleanup"); thread.setDaemon(true); return thread;
            });
    private static long logWindow;
    private static int logCount;

    private VirtualContentObservers() { }

    @SuppressWarnings("deprecation") // Reject malformed fields without Bundle's value-printing type warnings.
    public static Bundle operation(String action, Bundle request) {
        try {
            if (request == null) throw new IllegalArgumentException("Missing observer request");
            ProcessRecord caller = XposedCallerGuard.requireGuest();
            requireRequest(caller, request);
            requireLive(caller);
            Object observerValue = request.get("observer");
            if (observerValue != null && !(observerValue instanceof IBinder)) {
                throw new IllegalArgumentException("Invalid content observer Binder field");
            }
            IBinder observer = (IBinder) observerValue;
            if ("confirmOwner".equals(action)) {
                Object challenge = request.get("challenge");
                Object proof = request.get("callbackToken");
                boolean confirmed;
                synchronized (BPackageManagerService.get().getLifecycleLock()) {
                    requireLiveLocked(caller);
                    synchronized (LOCK) {
                        Endpoint endpoint = ENDPOINTS.get(observer);
                        confirmed = endpoint != null && endpoint.owner == caller && !endpoint.dead
                                && observer.isBinderAlive() && challenge instanceof Long && proof instanceof IBinder
                                && endpoint.ownership.confirm((Long) challenge, (IBinder) proof);
                    }
                }
                if (!confirmed) {
                    ServiceContractDiagnostics.record("ContentObserver", "confirmOwner", "rejected",
                            "guest_observer_owner_proof_expired_or_mismatched");
                    throw new SecurityException("Content observer ownership challenge expired");
                }
                log("confirmOwner", "ownerConfirmed", caller, 0);
                return new Bundle();
            }
            if ("readFrameworkSetting".equals(action)) return readFrameworkSetting(caller, request);
            if ("unregister".equals(action)) {
                if (observer == null) throw new IllegalArgumentException("Missing observer");
                Endpoint systemRegistered = unregister(caller, observer);
                if (systemRegistered != null) platform("unregisterContentObserver", new Class<?>[]{observerType()}, transport(systemRegistered.relay));
                log("unregister", "completed", caller, 0);
                return new Bundle();
            }
            ArrayList<Uri> uris = uris(request);
            if ("register".equals(action)) {
                if (uris.size() != 1 || observer == null) throw new IllegalArgumentException("Invalid observer registration");
                Route route = route(caller, uris.get(0), OBSERVE_MODE);
                Object descendants = request.get("descendants");
                if (!(descendants instanceof Boolean)) throw new IllegalArgumentException("Invalid observer descendants field");
                Object proof = request.get("callbackToken");
                if (!(proof instanceof IBinder)) throw new SecurityException("Content observer registration requires its private proof");
                Registration registration = register(caller, route, observer, (Boolean) descendants, (IBinder) proof);
                if (route.provider == null && !route.localFixed) {
                    try {
                        requireLive(caller);
                        registration.endpoint.systemRequested = true;
                        platform("registerContentObserver", new Class<?>[]{Uri.class, boolean.class, observerType(), int.class, int.class},
                                route.systemUri, descendants, transport(registration.endpoint.relay),
                                NexBoxCore.getHostUserId(), caller.info.targetSdkVersion);
                        requireLive(caller);
                        if (!registered(registration)) {
                            cleanupSystem(registration.endpoint);
                            throw new SecurityException("Content observer was retired during system registration");
                        }
                    } catch (Exception failure) {
                        // Even a lost system reply must leave this exact relay inactive, not a
                        // supposedly successful registration. Cleanup may remain unconfirmed.
                        removeRegistration(observer, registration);
                        throw failure;
                    }
                }
                log("register", route.localFixed ? "localFixed" : route.provider == null ? "systemRequested" : "registered",
                        caller, 1, SettingsProviderCallPolicy.observerDiagnosticCapability(route.uri));
                return new Bundle();
            }
            if (!"notify".equals(action)) throw new IllegalArgumentException("Unknown observer operation");
            observer = observerForCaller(caller, observer);
            ArrayList<Route> virtual = new ArrayList<>();
            ArrayList<Uri> system = new ArrayList<>();
            // Validate the complete request before either route starts delivering notifications.
            for (Uri uri : uris) {
                Route route = route(caller, uri, NOTIFY_MODE);
                if (route.provider == null) system.add(route.systemUri); else virtual.add(route);
            }
            Object flagValue = request.get("flags");
            Object selfNotifications = request.get("selfNotifications");
            if (!(flagValue instanceof Integer) || !(selfNotifications instanceof Boolean)) {
                throw new IllegalArgumentException("Invalid observer notification fields");
            }
            int flags = (Integer) flagValue;
            if (shouldRejectSystemSyncNotification(!system.isEmpty(), flags)) {
                ServiceContractDiagnostics.record("ContentObserver", "notifyChange", "rejected",
                        "guest_system_sync_unavailable");
                throw new SecurityException("Guest cannot request host-user synchronization");
            }
            boolean wantsSelf = (Boolean) selfNotifications;
            if (!system.isEmpty()) {
                requireLive(caller);
                IBinder systemObserver = observer == null ? null : systemObserver(caller, observer);
                IInterface systemObserverInterface =
                        systemObserver == null ? null : transport(systemObserver);
                platform("notifyChange", new Class<?>[]{Uri[].class, observerType(), boolean.class, int.class,
                                int.class, int.class, String.class},
                        system.toArray(new Uri[0]), systemObserverInterface, wantsSelf,
                        flags, NexBoxCore.getHostUserId(), caller.info.targetSdkVersion, NexBoxCore.getHostPkg());
            }
            notifyVirtual(caller, virtual, observer, wantsSelf, flags);
            if (!virtual.isEmpty() && (flags & ContentResolver.NOTIFY_SYNC_TO_NETWORK) != 0) {
                log("notify", "virtualSyncUnavailable", caller, virtual.size());
            }
            log("notify", "dispatchRequested", caller, uris.size());
            return new Bundle();
        } catch (RuntimeException failure) {
            failure(action, "failed", failure.getClass().getSimpleName());
            throw failure;
        } catch (Exception failure) {
            failure(action, "failed", failure.getClass().getSimpleName());
            throw new IllegalStateException("Content observer operation failed", failure);
        }
    }

    @SuppressWarnings("deprecation")
    private static void requireRequest(ProcessRecord caller, Bundle request) {
        Object generation = request.get("generation");
        if (!caller.equals(request.get("processToken"))
                || !(generation instanceof Long) || (Long) generation != caller.userGeneration) {
            throw new SecurityException("Content request does not own this process lifetime");
        }
    }

    @SuppressWarnings("deprecation")
    private static Bundle readFrameworkSetting(ProcessRecord caller, Bundle request) {
        Object operationValue = request.get("settingOperation");
        Object keyValue = request.get("settingKey");
        if (!(operationValue instanceof String) || !(keyValue instanceof String)) {
            throw new IllegalArgumentException("Invalid framework setting fields");
        }
        String operation = (String) operationValue;
        String key = (String) keyValue;
        String capability = operation != null && operation.startsWith("GET_")
                ? SettingsProviderCallPolicy.frameworkSettingCapability(operation.substring(4), key) : null;
        if (capability == null) throw new SecurityException("Unsupported framework setting read");
        Object extraValue = request.get("settingExtras");
        if (extraValue != null && !(extraValue instanceof Bundle)) {
            throw new IllegalArgumentException("Invalid framework setting extras");
        }
        Bundle extras = SettingsProviderCallPolicy.frameworkReadExtras((Bundle) extraValue,
                caller.userId, NexBoxCore.getHostUserId());
        requireLive(caller);
        Bundle systemResult;
        long identity = Binder.clearCallingIdentity();
        try {
            systemResult = NexBoxCore.getContext().getContentResolver().call(
                    Uri.parse("content://settings"), operation, key, extras);
        } catch (RuntimeException failure) {
            ServiceContractDiagnostics.record("ContentObserver", "readFrameworkSetting", "failed",
                    "framework_" + capability + "_provider_" + failure.getClass().getSimpleName());
            throw failure;
        } finally { Binder.restoreCallingIdentity(identity); }
        requireLive(caller);
        Bundle result = SettingsProviderCallPolicy.frameworkReadResult(systemResult);
        log("readFrameworkSetting", "systemReturned", caller, 0, capability);
        return result;
    }

    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> uris(Bundle request) {
        Object uriValues = request.get("uris");
        if (!(uriValues instanceof Parcelable[])) throw new IllegalArgumentException("Invalid observer URI array");
        Parcelable[] values = (Parcelable[]) uriValues;
        if (values.length > MAX_URIS) throw new IllegalArgumentException("Invalid observer URI count");
        ArrayList<Uri> uris = new ArrayList<>();
        int characters = 0;
        for (Parcelable value : values) {
            if (!(value instanceof Uri)) throw new IllegalArgumentException("Invalid observer URI");
            Uri uri = (Uri) value;
            String authority = uri.getAuthority();
            if (!"content".equals(uri.getScheme()) || authority == null || authority.isEmpty()
                    || authority.length() > 255 || authority.indexOf('@') >= 0 || uri.toString().length() > 8192) {
                throw new IllegalArgumentException("Observer URI must name one canonical content authority");
            }
            uris.add(uri);
            characters += uri.toString().length();
            if (characters > 65_536) throw new IllegalArgumentException("Observer URI batch is too large");
        }
        return uris;
    }

    private static Route route(ProcessRecord caller, Uri uri, int requiredMode) throws Exception {
        String authority = uri.getAuthority();
        String host = NexBoxCore.getHostPkg();
        if (isHostPrivateObserverAuthority(authority, host)) {
            throw new SecurityException("Guest cannot observe host diagnostics");
        }
        if ((host + ".rocker").equals(authority)) {
            throw new SecurityException("Guest cannot observe host rocker state");
        }
        if (requiredMode == OBSERVE_MODE && SettingsProviderCallPolicy.isLocalAccessibilityObserver(uri)) {
            return new Route(uri, null, null, true);
        }
        if (requiredMode == OBSERVE_MODE && SettingsProviderCallPolicy.isFrameworkObserverRead(uri)) {
            return new Route(uri, uri, null);
        }
        if (isGuestSystemObserverRouteSupported(authority, host)) {
            return new Route(uri, NexBoxMediaContract.toPrivateUri(uri, NexBoxMediaContract.SHARED_USER_ID), null);
        }
        if (ProviderRoutePolicy.isReservedSystemAuthority(authority)) {
            ServiceContractDiagnostics.record("ContentObserver", requiredMode == OBSERVE_MODE ? "register" : "notify",
                    "rejected", "guest_" + SettingsProviderCallPolicy.observerDiagnosticCapability(uri)
                            + "_observer_unavailable");
            throw new SecurityException("Guest system observer backend is unavailable");
        }
        ProviderInfo provider = provider(caller, authority);
        if (provider != null) {
            requireAccess(caller, provider, uri, requiredMode);
            return new Route(uri, null, provider);
        }
        throw new SecurityException("Guest host-provider observer backend is unavailable");
    }

    static boolean isHostPrivateObserverAuthority(String authority, String hostPackage) {
        return authority != null && hostPackage != null
                && (hostPackage + ".diagnostics").equals(authority);
    }

    static boolean isGuestSystemObserverRouteSupported(String authority, String hostPackage) {
        return NexBoxMediaContract.PUBLIC_AUTHORITY.equals(authority)
                || hostPackage != null
                && (hostPackage + NexBoxMediaContract.PRIVATE_AUTHORITY_SUFFIX).equals(authority);
    }

    private static ProviderInfo provider(ProcessRecord owner, String authority) {
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            requireLiveLocked(owner);
            ProviderInfo value = BPackageManagerService.get().resolveContentProvider(authority, 0, owner.userId);
            return value == null ? null : new ProviderInfo(value);
        }
    }

    private static void requireAccess(ProcessRecord owner, ProviderInfo provider, Uri uri, int requiredMode) {
        if (provider.applicationInfo == null || !provider.enabled || !provider.applicationInfo.enabled) {
            throw new SecurityException("Content observer provider is disabled");
        }
        boolean canRead = requiredMode == OBSERVE_MODE
                && VirtualProviderAccess.canAccess(owner, provider, uri, OBSERVE_MODE);
        boolean canWrite = requiredMode == NOTIFY_MODE
                && VirtualProviderAccess.canAccess(owner, provider, uri, NOTIFY_MODE);
        if (!allowsObserverOperation(canRead, canWrite, requiredMode)) {
            throw new SecurityException("Content observer provider permission denied");
        }
    }

    static boolean allowsObserverOperation(boolean canRead, boolean canWrite, int requiredMode) {
        if (requiredMode == OBSERVE_MODE) return canRead;
        if (requiredMode == NOTIFY_MODE) return canWrite;
        return false;
    }

    static boolean shouldRejectSystemSyncNotification(boolean hasSystemRoute, int flags) {
        return hasSystemRoute && (flags & ContentResolver.NOTIFY_SYNC_TO_NETWORK) != 0;
    }

    private static Registration register(ProcessRecord caller, Route route, IBinder binder, boolean descendants,
            IBinder callbackToken) throws Exception {
        prune();
        Method callback = observerChangeMethod();
        Endpoint prepared = new Endpoint(binder, transport(binder), callback, caller, callbackToken);
        binder.linkToDeath(prepared, 0);
        boolean retained = false;
        boolean verify = false;
        Registration added = null;
        try {
            if (route.provider != null) {
                requireAccess(caller, route.provider, route.uri, OBSERVE_MODE);
            }
            synchronized (BPackageManagerService.get().getLifecycleLock()) {
                requireLiveLocked(caller);
                if (route.provider != null) {
                    requireProviderCurrent(caller, route);
                }
                synchronized (LOCK) {
                    int total = 0;
                    int processCount = 0;
                    for (Endpoint endpoint : ENDPOINTS.values()) for (Registration registration : endpoint.registrations) {
                        total++; if (registration.owner == caller) processCount++;
                    }
                    if (total >= MAX_OBSERVERS || processCount >= MAX_PROCESS_REGISTRATIONS) {
                        throw new IllegalStateException("Content observer capacity reached");
                    }
                    Endpoint endpoint = ENDPOINTS.get(binder);
                    if (endpoint == null) {
                        if (prepared.dead || !binder.isBinderAlive()) throw new RemoteException("Content observer died during registration");
                        endpoint = prepared; ENDPOINTS.put(binder, endpoint); retained = true; verify = true;
                    }
                    if (endpoint.dead || !binder.isBinderAlive()) throw new RemoteException("Content observer is dead");
                    if (endpoint.owner != caller) throw new SecurityException("Content observer belongs to another app process lifetime");
                    for (Registration existing : endpoint.registrations) if (existing.owner != caller) {
                        throw new SecurityException("Content observer belongs to another app process lifetime");
                    }
                    added = new Registration(endpoint, caller, route, descendants);
                    endpoint.registrations.add(added);
                }
            }
            Endpoint endpoint = added.endpoint;
            // No lifecycle/process/registry lock crosses Binder. The fixed guest endpoint
            // checks its private proof and Transport without taking main/config/app locks;
            // the synchronous reverse call still authenticates its actual guest PID.
            if (verify) {
                long identity = Binder.clearCallingIdentity();
                try { caller.bActivityThread.verifyContentObserverOwner(binder,
                        endpoint.ownership.challenge, endpoint.ownership.callbackToken); }
                finally { Binder.restoreCallingIdentity(identity); }
            }
            try {
                if (!endpoint.ownership.await()) {
                    ServiceContractDiagnostics.record("ContentObserver", "register", "rejected",
                            "guest_observer_owner_unconfirmed");
                    failure("register", "ownerUnconfirmed", "confirmation_expired_or_canceled");
                    throw new SecurityException("Content observer ownership confirmation timed out");
                }
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Content observer registration interrupted");
            }
            if (route.provider != null) requireAccess(caller, route.provider, route.uri, OBSERVE_MODE);
            synchronized (BPackageManagerService.get().getLifecycleLock()) {
                requireLiveLocked(caller);
                if (route.provider != null) requireProviderCurrent(caller, route);
                synchronized (LOCK) {
                    if (ENDPOINTS.get(binder) != endpoint || !endpoint.ownership.isConfirmed() || endpoint.dead
                            || !endpoint.registrations.contains(added)) {
                        throw new SecurityException("Content observer ownership was not confirmed");
                    }
                }
            }
            return added;
        } catch (Exception failure) {
            if (added != null) removeRegistration(binder, added);
            throw failure;
        } finally { if (!retained) binder.unlinkToDeath(prepared, 0); }
    }

    private static Endpoint unregister(ProcessRecord caller, IBinder binder) {
        Endpoint removed = null;
        boolean system = false;
        synchronized (LOCK) {
            Endpoint endpoint = ENDPOINTS.get(binder);
            if (endpoint != null) {
                for (Registration entry : endpoint.registrations) {
                    if (entry.owner != caller) throw new SecurityException("Content observer belongs to another app process lifetime");
                    system |= entry.route.provider == null && !entry.route.localFixed;
                }
                endpoint.registrations.removeIf(entry -> entry.owner == caller);
                if (endpoint.registrations.isEmpty()) { ENDPOINTS.remove(binder); removed = endpoint; }
            }
        }
        if (removed != null) { removed.ownership.cancel(); binder.unlinkToDeath(removed, 0); }
        return system ? removed : null;
    }

    private static IBinder observerForCaller(ProcessRecord caller, IBinder source) {
        if (source == null) return null;
        synchronized (LOCK) {
            Endpoint endpoint = ENDPOINTS.get(source);
            if (endpoint == null) return null;
            boolean ownedByCaller = false;
            for (Registration entry : endpoint.registrations) {
                if (entry.owner == caller) {
                    ownedByCaller = true;
                    break;
                }
            }
            boolean endpointLive = ENDPOINTS.get(source) == endpoint && !endpoint.dead
                    && endpoint.ownership.isConfirmed() && source.isBinderAlive();
            return mayTreatObserverAsSelf(true, ownedByCaller, endpointLive) ? source : null;
        }
    }

    static boolean mayTreatObserverAsSelf(boolean binderMatches, boolean ownerMatches, boolean endpointLive) {
        return binderMatches && ownerMatches && endpointLive;
    }

    private static IBinder systemObserver(ProcessRecord caller, IBinder source) {
        if (source == null) return null;
        synchronized (LOCK) {
            Endpoint endpoint = ENDPOINTS.get(source);
            if (endpoint == null || endpoint.dead || !endpoint.ownership.isConfirmed()) return null;
            for (Registration entry : endpoint.registrations) {
                if (entry.owner == caller && entry.route.provider == null && !entry.route.localFixed) return endpoint.relay;
            }
        }
        return null;
    }

    private static boolean registered(Registration registration) {
        synchronized (LOCK) {
            return ENDPOINTS.get(registration.endpoint.binder) == registration.endpoint
                    && registration.endpoint.registrations.contains(registration)
                    && registration.endpoint.ownership.isConfirmed() && !registration.endpoint.dead
                    && registration.endpoint.binder.isBinderAlive();
        }
    }

    private static void notifyVirtual(ProcessRecord sender, List<Route> routes, IBinder observer,
            boolean wantsSelf, int flags) throws Exception {
        if (routes.isEmpty()) return;
        Map<Endpoint, ArrayList<Registration>> snapshot = new LinkedHashMap<>();
        synchronized (LOCK) {
            for (Endpoint endpoint : ENDPOINTS.values()) {
                if (endpoint.ownership.isConfirmed() && !endpoint.dead) snapshot.put(endpoint, new ArrayList<>(endpoint.registrations));
            }
        }
        for (Map.Entry<Endpoint, ArrayList<Registration>> candidate : snapshot.entrySet()) {
            Endpoint endpoint = candidate.getKey();
            boolean ownerMatches = false;
            for (Registration entry : candidate.getValue()) {
                if (entry.owner == sender) {
                    ownerMatches = true;
                    break;
                }
            }
            boolean selfChange = mayTreatObserverAsSelf(
                    endpoint.binder.equals(observer), ownerMatches, !endpoint.dead);
            if (selfChange && !wantsSelf) continue;
            Map<Registration, BitSet> selected = new LinkedHashMap<>();
            for (Registration entry : candidate.getValue()) {
                if (entry.route.provider == null) continue;
                if (entry.owner.userId != sender.userId || entry.owner.userGeneration != sender.userGeneration) continue;
                for (int index = 0; index < routes.size(); index++) {
                    Route route = routes.get(index);
                    if (!matches(entry, route.uri, flags)) continue;
                    if (!live(entry.owner)) { remove(endpoint, entry); break; }
                    ProviderInfo current;
                    try { current = provider(entry.owner, route.uri.getAuthority()); }
                    catch (SecurityException expired) { remove(endpoint, entry); break; }
                    if (!sameProvider(entry.route.provider, current)) { remove(endpoint, entry); break; }
                    try { requireAccess(entry.owner, current, route.uri, OBSERVE_MODE); }
                    catch (SecurityException revoked) { continue; }
                    selected.computeIfAbsent(entry, ignored -> new BitSet(routes.size())).set(index);
                }
            }
            if (selected.isEmpty()) continue;
            Map<Registration, LinkedHashSet<Uri>> authorized = new LinkedHashMap<>();
            for (Map.Entry<Registration, BitSet> candidateRegistration : selected.entrySet()) {
                Registration entry = candidateRegistration.getKey();
                if (!live(entry.owner)) { remove(endpoint, entry); continue; }
                ProviderInfo current;
                try { current = provider(entry.owner, entry.route.uri.getAuthority()); }
                catch (SecurityException expired) { remove(endpoint, entry); continue; }
                if (!sameProvider(entry.route.provider, current)) { remove(endpoint, entry); continue; }
                BitSet indexes = candidateRegistration.getValue();
                for (int index = indexes.nextSetBit(0); index >= 0; index = indexes.nextSetBit(index + 1)) {
                    Uri changed = routes.get(index).uri;
                    try { requireAccess(entry.owner, current, changed, OBSERVE_MODE); }
                    catch (SecurityException revoked) { continue; }
                    authorized.computeIfAbsent(entry, ignored -> new LinkedHashSet<>()).add(changed);
                }
            }
            if (authorized.isEmpty()) continue;
            Map<Registration, LinkedHashSet<Uri>> acceptedForDispatch = new LinkedHashMap<>();
            synchronized (BPackageManagerService.get().getLifecycleLock()) {
                requireLiveLocked(sender);
                for (Route route : routes) requireProviderCurrent(sender, route);
                synchronized (LOCK) {
                    if (ENDPOINTS.get(endpoint.binder) == endpoint && !endpoint.dead && endpoint.ownership.isConfirmed()) {
                        for (Map.Entry<Registration, LinkedHashSet<Uri>> accepted : authorized.entrySet()) {
                            Registration entry = accepted.getKey();
                            ProviderInfo current = BPackageManagerService.get().resolveContentProvider(
                                    entry.route.uri.getAuthority(), 0, entry.owner.userId);
                            if (!endpoint.registrations.contains(entry) || !liveLocked(entry.owner)
                                    || !sameProvider(entry.route.provider, current)) continue;
                            acceptedForDispatch.put(entry, new LinkedHashSet<>(accepted.getValue()));
                        }
                    }
                }
            }
            if (acceptedForDispatch.isEmpty()) continue;
            LinkedHashSet<Uri> changes = new LinkedHashSet<>();
            for (Map.Entry<Registration, LinkedHashSet<Uri>> accepted : acceptedForDispatch.entrySet()) {
                Registration entry = accepted.getKey();
                if (!live(entry.owner)) { remove(endpoint, entry); continue; }
                ProviderInfo current;
                try { current = provider(entry.owner, entry.route.uri.getAuthority()); }
                catch (SecurityException expired) { remove(endpoint, entry); continue; }
                if (!sameProvider(entry.route.provider, current)) { remove(endpoint, entry); continue; }
                for (Uri changed : accepted.getValue()) {
                    try {
                        requireAccess(entry.owner, current, changed, OBSERVE_MODE);
                        changes.add(changed);
                    } catch (SecurityException revoked) {
                        // A concurrent permission change must not leak this registration's URI.
                    }
                }
            }
            if (changes.isEmpty()) continue;
            // Revalidate permissions just before delivery; never hold local locks across Binder.
            long identity = Binder.clearCallingIdentity();
            try {
                endpoint.callback.invoke(endpoint.transport, selfChange, changes.toArray(new Uri[0]), flags, sender.userId);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof RemoteException) endpoint.binderDied();
                else throw failure;
            } finally { Binder.restoreCallingIdentity(identity); }
        }
    }

    private static boolean matches(Registration entry, Uri changed, int flags) {
        return matches(entry.route.uri, entry.descendants, changed, flags);
    }

    private static boolean matches(Uri uri, boolean descendants, Uri changed, int flags) {
        if (!uri.getAuthority().equals(changed.getAuthority())) return false;
        return matchesPaths(uri.getPathSegments(), changed.getPathSegments(), descendants, flags);
    }

    static boolean matchesPaths(List<String> observed, List<String> notified, boolean descendants, int flags) {
        int common = Math.min(observed.size(), notified.size());
        for (int i = 0; i < common; i++) if (!observed.get(i).equals(notified.get(i))) return false;
        if (observed.size() < notified.size()) return descendants;
        return (flags & ContentResolver.NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS) == 0 || !descendants;
    }

    private static void requireProviderCurrent(ProcessRecord owner, Route route) {
        ProviderInfo current = BPackageManagerService.get().resolveContentProvider(route.uri.getAuthority(), 0, owner.userId);
        if (!sameProvider(route.provider, current)) throw new SecurityException("Content observer provider lifetime changed");
    }

    private static boolean sameProvider(ProviderInfo expected, ProviderInfo actual) {
        return expected != null && actual != null && expected.applicationInfo != null && actual.applicationInfo != null
                && actual.enabled && actual.applicationInfo.enabled && Objects.equals(expected.name, actual.name)
                && Objects.equals(expected.packageName, actual.packageName) && expected.applicationInfo.uid == actual.applicationInfo.uid
                && Objects.equals(expected.applicationInfo.sourceDir, actual.applicationInfo.sourceDir)
                && Arrays.equals(expected.applicationInfo.splitSourceDirs, actual.applicationInfo.splitSourceDirs)
                && expected.exported == actual.exported && Objects.equals(expected.readPermission, actual.readPermission)
                && Objects.equals(expected.writePermission, actual.writePermission)
                && samePaths(expected.pathPermissions, actual.pathPermissions);
    }

    private static boolean samePaths(PathPermission[] expected, PathPermission[] actual) {
        if (expected == actual) return true;
        if (expected == null || actual == null || expected.length != actual.length) return false;
        for (int i = 0; i < expected.length; i++) {
            PathPermission left = expected[i]; PathPermission right = actual[i];
            if (left == right) continue;
            if (left == null || right == null || left.getType() != right.getType()
                    || !Objects.equals(left.getPath(), right.getPath())
                    || !Objects.equals(left.getReadPermission(), right.getReadPermission())
                    || !Objects.equals(left.getWritePermission(), right.getWritePermission())) return false;
        }
        return true;
    }

    private static void prune() {
        Map<Endpoint, ArrayList<Registration>> snapshot = new LinkedHashMap<>();
        synchronized (LOCK) { for (Endpoint endpoint : ENDPOINTS.values()) snapshot.put(endpoint, new ArrayList<>(endpoint.registrations)); }
        for (Map.Entry<Endpoint, ArrayList<Registration>> candidate : snapshot.entrySet()) {
            for (Registration entry : candidate.getValue()) if (candidate.getKey().dead || !live(entry.owner)) remove(candidate.getKey(), entry);
        }
    }

    /** Called outside the process-manager lock; an old record cannot remove a replacement. */
    public static void removeProcess(ProcessRecord owner) {
        removeOwner(owner, -1);
    }

    /** User lifecycle cleanup is serialized before the same id can be published again. */
    public static void removeUser(int userId) {
        removeOwner(null, userId);
    }

    private static void removeOwner(ProcessRecord owner, int userId) {
        Map<Endpoint, ArrayList<Registration>> snapshot = new LinkedHashMap<>();
        synchronized (LOCK) {
            for (Endpoint endpoint : ENDPOINTS.values()) {
                if (owner != null ? endpoint.owner == owner : endpoint.owner.userId == userId) {
                    snapshot.put(endpoint, new ArrayList<>(endpoint.registrations));
                }
            }
        }
        for (Map.Entry<Endpoint, ArrayList<Registration>> candidate : snapshot.entrySet()) {
            for (Registration entry : candidate.getValue()) remove(candidate.getKey(), entry);
        }
    }

    private static void remove(Endpoint endpoint, Registration entry) {
        boolean unlink = false;
        synchronized (LOCK) {
            if (ENDPOINTS.get(endpoint.binder) != endpoint) return;
            endpoint.registrations.remove(entry);
            if (endpoint.registrations.isEmpty()) { ENDPOINTS.remove(endpoint.binder); unlink = true; }
        }
        if (unlink) {
            endpoint.ownership.cancel();
            endpoint.binder.unlinkToDeath(endpoint, 0);
            cleanupSystem(endpoint);
        }
    }

    private static void removeRegistration(IBinder binder, Registration entry) {
        // A failed/late old registration must never remove the same Binder's replacement.
        if (entry.endpoint.binder.equals(binder)) remove(entry.endpoint, entry);
    }

    private static void requireLive(ProcessRecord caller) {
        synchronized (BPackageManagerService.get().getLifecycleLock()) { requireLiveLocked(caller); }
    }

    private static void requireLiveLocked(ProcessRecord caller) {
        if (!liveLocked(caller)) throw new SecurityException("Content observer owner lifetime expired");
    }

    private static boolean live(ProcessRecord caller) {
        synchronized (BPackageManagerService.get().getLifecycleLock()) { return liveLocked(caller); }
    }

    private static boolean liveLocked(ProcessRecord caller) {
        BUserInfo user = BUserManagerService.get().getUserInfo(caller.userId);
        ApplicationInfo app = BPackageManagerService.get().getApplicationInfo(caller.getPackageName(), 0, caller.userId);
        return user != null && user.status == BUserStatus.ENABLE
                && user.createTime == caller.userGeneration && caller.userGeneration > 0L
                && app != null && app.uid == BUserHandle.getUid(caller.userId, BUserHandle.getAppId(caller.buid))
                && Objects.equals(app.sourceDir, caller.info.sourceDir)
                && Arrays.equals(app.splitSourceDirs, caller.info.splitSourceDirs)
                && BProcessManagerService.get().findProcessByPid(caller.pid) == caller
                && caller.bActivityThread != null && caller.bActivityThread.asBinder().isBinderAlive();
    }

    private static Class<?> observerType() throws ClassNotFoundException {
        return Class.forName("android.database.IContentObserver", false, IBinder.class.getClassLoader());
    }

    private static IInterface transport(IBinder binder) throws Exception {
        if (binder == null) throw new IllegalArgumentException("Missing content observer Binder");
        // asInterface only constructs a proxy. Do not synchronously ask an unverified guest
        // Binder for its descriptor; owner verification first checks its actual local type.
        Class<?> stub = Class.forName("android.database.IContentObserver$Stub", false, IBinder.class.getClassLoader());
        return (IInterface) method(stub, "asInterface", IBinder.class).invoke(null, binder);
    }

    private static Method observerChangeMethod() throws Exception {
        Method callback = method(observerType(), "onChangeEtc", boolean.class, Uri[].class, int.class, int.class);
        if (callback.getReturnType() != void.class) throw new IllegalStateException("Unsupported content observer callback");
        return callback;
    }

    private static void platform(String name, Class<?>[] parameters, Object... values) throws Exception {
        IBinder binder = BRServiceManager.get().getService("content");
        if (binder == null) throw new IllegalStateException("System content service unavailable");
        Class<?> stub = Class.forName("android.content.IContentService$Stub", false, IBinder.class.getClassLoader());
        Object service = method(stub, "asInterface", IBinder.class).invoke(null, binder);
        if (service == null) throw new IllegalStateException("System content interface unavailable");
        Method call = method(Class.forName("android.content.IContentService", false, IBinder.class.getClassLoader()), name, parameters);
        long identity = Binder.clearCallingIdentity();
        try { call.invoke(service, values); }
        catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof RemoteException) throw (RemoteException) cause;
            throw failure;
        } finally { Binder.restoreCallingIdentity(identity); }
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) throws NoSuchMethodException {
        Method method;
        try { method = owner.getDeclaredMethod(name, parameters); }
        catch (NoSuchMethodException | SecurityException ordinaryFailure) { method = HiddenApiBypass.getDeclaredMethod(owner, name, parameters); }
        method.setAccessible(true);
        return method;
    }

    private static void log(String action, String stage, ProcessRecord owner, int count) {
        log(action, stage, owner, count, "none");
    }

    private static void log(String action, String stage, ProcessRecord owner, int count, String capability) {
        try {
            synchronized (VirtualContentObservers.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - logWindow >= 60_000) { logWindow = now; logCount = 0; }
                if (logCount++ >= 60) return;
            }
            Slog.d("ContentObserver", "action=" + action + " stage=" + stage + " userId=" + owner.userId
                    + " generation=" + owner.userGeneration + " package=" + owner.getPackageName()
                    + " uriCount=" + count + " capability=" + capability);
        } catch (Throwable ignored) { /* Notification behavior is independent of diagnostics. */ }
    }

    private static final class Route {
        final Uri uri;
        final Uri systemUri;
        final ProviderInfo provider;
        final boolean localFixed;
        Route(Uri uri, Uri systemUri, ProviderInfo provider) { this(uri, systemUri, provider, false); }
        Route(Uri uri, Uri systemUri, ProviderInfo provider, boolean localFixed) {
            this.uri = uri; this.systemUri = systemUri; this.provider = provider; this.localFixed = localFixed;
        }
    }

    private static final class Registration {
        final Endpoint endpoint;
        final ProcessRecord owner;
        final Route route;
        final boolean descendants;
        Registration(Endpoint endpoint, ProcessRecord owner, Route route, boolean descendants) {
            this.endpoint = endpoint; this.owner = owner; this.route = route; this.descendants = descendants;
        }
    }

    private static final class Endpoint implements IBinder.DeathRecipient {
        final IBinder binder;
        final IInterface transport;
        final Method callback;
        final Relay relay;
        final ProcessRecord owner;
        final ContentObserverOwnership ownership;
        final ArrayList<Registration> registrations = new ArrayList<>();
        volatile boolean dead;
        volatile boolean systemRequested;
        Endpoint(IBinder binder, IInterface transport, Method callback, ProcessRecord owner,
                IBinder callbackToken) throws Exception {
            this.binder = binder; this.transport = transport; this.callback = callback; this.relay = new Relay(this);
            this.owner = owner;
            this.ownership = new ContentObserverOwnership(callbackToken);
        }
        @Override public void binderDied() {
            dead = true;
            ownership.cancel();
            synchronized (LOCK) { if (ENDPOINTS.get(binder) == this) ENDPOINTS.remove(binder); }
            cleanupSystem(this);
        }
    }

    private static void cleanupSystem(Endpoint endpoint) {
        if (!endpoint.systemRequested) return;
        try {
            CLEANUP.execute(() -> {
                try { platform("unregisterContentObserver", new Class<?>[]{observerType()}, transport(endpoint.relay)); }
                catch (Exception failure) { failure("cleanupSystem", "unconfirmed", failure.getClass().getSimpleName()); }
            });
        } catch (RejectedExecutionException full) {
            failure("cleanupSystem", "unconfirmed", "queue_full_relay_disabled");
        }
    }

    /** The system sees this relay; only current registrations can receive its oneway events. */
    private static final class Relay extends Binder {
        private static final String DESCRIPTOR = "android.database.IContentObserver";
        private final Endpoint endpoint;
        private final int onChange;
        private final int onChangeEtc;

        Relay(Endpoint endpoint) throws Exception {
            this.endpoint = endpoint;
            attachInterface(null, DESCRIPTOR);
            Class<?> stub = Class.forName(DESCRIPTOR + "$Stub", false, IBinder.class.getClassLoader());
            onChange = transaction(stub, "onChange"); onChangeEtc = transaction(stub, "onChangeEtc");
            if (onChange <= 0 || onChangeEtc <= 0 || onChange == onChangeEtc) throw new IllegalStateException("Unexpected content observer transactions");
        }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags);
            if (code != onChange && code != onChangeEtc) return super.onTransact(code, data, reply, flags);
            int uid = Binder.getCallingUid();
            if (uid != android.os.Process.SYSTEM_UID && uid != NexBoxCore.getHostUid()) throw new SecurityException("Content observer relay is system-owned");
            data.enforceInterface(DESCRIPTOR);
            boolean self = data.readInt() != 0;
            Uri[] uris = code == onChange ? new Uri[]{data.readTypedObject(Uri.CREATOR)} : data.createTypedArray(Uri.CREATOR);
            int eventFlags = code == onChange ? 0 : data.readInt();
            int user = data.readInt();
            if (data.dataAvail() != 0) throw new IllegalArgumentException("Unexpected observer callback payload");
            if (uris == null || uris.length > MAX_URIS || user != NexBoxCore.getHostUserId() && user != -1) {
                throw new IllegalArgumentException("Invalid observer callback scope");
            }
            try { deliverSystem(endpoint, self, uris, eventFlags); }
            catch (RuntimeException failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("System observer callback failed", failure); }
            return true;
        }

        private static int transaction(Class<?> stub, String name) throws ReflectiveOperationException {
            java.lang.reflect.Field field;
            try { field = stub.getDeclaredField("TRANSACTION_" + name); }
            catch (NoSuchFieldException | SecurityException ordinaryFailure) {
                field = null;
                for (java.lang.reflect.Field candidate : HiddenApiBypass.getStaticFields(stub)) {
                    if (("TRANSACTION_" + name).equals(candidate.getName())) { field = candidate; break; }
                }
                if (field == null) throw new NoSuchFieldException("Content observer transaction unavailable");
            }
            if (field.getDeclaringClass() != stub || field.getType() != int.class
                    || !java.lang.reflect.Modifier.isStatic(field.getModifiers())) throw new IllegalStateException("Unexpected observer transaction field");
            field.setAccessible(true); return field.getInt(null);
        }
    }

    private static void deliverSystem(Endpoint endpoint, boolean self, Uri[] uris, int flags) throws Exception {
        ArrayList<Registration> snapshot;
        synchronized (LOCK) {
            if (ENDPOINTS.get(endpoint.binder) != endpoint || endpoint.dead || !endpoint.ownership.isConfirmed()) return;
            snapshot = new ArrayList<>(endpoint.registrations);
        }
        Map<Registration, ArrayList<Uri>> eligible = new LinkedHashMap<>();
        for (Registration entry : snapshot) {
            if (entry.route.provider != null || entry.route.localFixed) continue;
            if (!live(entry.owner)) { remove(endpoint, entry); continue; }
            for (Uri uri : uris) {
                if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                        || !matches(entry.route.systemUri, entry.descendants, uri, flags)) continue;
                if (SettingsProviderCallPolicy.isFrameworkObserverRead(entry.route.uri)
                        && !SettingsProviderCallPolicy.isFrameworkObserverChange(entry.route.uri, uri)) continue;
                // A newly installed guest provider must not inherit host-side observer events.
                String authority = entry.route.uri.getAuthority();
                if ((NexBoxCore.getHostPkg() + ".rocker").equals(authority)
                        && (!"/settings".equals(uri.getPath()) || uri.getQuery() != null || uri.getFragment() != null)) continue;
                if (!ProviderRoutePolicy.isReservedSystemAuthority(authority)
                        && !NexBoxMediaContract.PUBLIC_AUTHORITY.equals(entry.route.uri.getAuthority())
                        && !NexBoxMediaContract.getPrivateAuthority().equals(entry.route.uri.getAuthority())
                        && !authority.equals(NexBoxCore.getHostPkg() + ".diagnostics")
                        && !authority.equals(NexBoxCore.getHostPkg() + ".rocker")) {
                    try { if (provider(entry.owner, authority) != null) continue; }
                    catch (SecurityException expired) { remove(endpoint, entry); break; }
                }
                eligible.computeIfAbsent(entry, ignored -> new ArrayList<>()).add(systemCallbackUri(entry, uri));
            }
        }
        if (eligible.isEmpty()) return;
        LinkedHashSet<Uri> accepted = new LinkedHashSet<>();
        ProcessRecord owner = null;
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            synchronized (LOCK) {
                if (ENDPOINTS.get(endpoint.binder) != endpoint || endpoint.dead) return;
                for (Map.Entry<Registration, ArrayList<Uri>> candidate : eligible.entrySet()) {
                    Registration entry = candidate.getKey();
                    if (!endpoint.registrations.contains(entry) || !liveLocked(entry.owner)) continue;
                    accepted.addAll(candidate.getValue()); owner = entry.owner;
                }
            }
        }
        if (accepted.isEmpty() || owner == null) return;
        long identity = Binder.clearCallingIdentity();
        try { endpoint.callback.invoke(endpoint.transport, self, accepted.toArray(new Uri[0]), flags, owner.userId); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RemoteException) endpoint.binderDied(); else throw failure;
        } finally { Binder.restoreCallingIdentity(identity); }
    }

    private static Uri systemCallbackUri(Registration entry, Uri changed) {
        if (!NexBoxMediaContract.PUBLIC_AUTHORITY.equals(entry.route.uri.getAuthority())) return changed;
        Uri result = NexBoxMediaContract.toPublicUri(changed);
        List<String> expected = entry.route.uri.getPathSegments();
        List<String> actual = result.getPathSegments();
        if (!expected.isEmpty() && "external_primary".equals(expected.get(0))
                && !actual.isEmpty() && "external".equals(actual.get(0))) {
            Uri.Builder builder = result.buildUpon().path(null);
            for (int i = 0; i < actual.size(); i++) builder.appendPath(i == 0 ? "external_primary" : actual.get(i));
            result = builder.build();
        }
        return result;
    }

    private static void failure(String action, String stage, String reason) {
        try {
            synchronized (VirtualContentObservers.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - logWindow >= 60_000) { logWindow = now; logCount = 0; }
                if (logCount++ >= 60) return;
            }
            String operation;
            switch (action == null ? "" : action) {
                case "register": case "unregister": case "notify": case "confirmOwner":
                case "readFrameworkSetting": case "cleanupSystem": operation = action; break;
                default: operation = "unknown";
            }
            Slog.w("ContentObserver", "action=" + operation + " stage=" + stage + " reason=" + reason);
        } catch (Throwable ignored) { /* Keep callback cleanup independent of logs. */ }
    }
}
