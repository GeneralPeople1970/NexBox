package com.nexbox.core.fake.service;

import android.app.ActivityManager;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.Bundle;
import android.os.RemoteException;
import android.os.IInterface;
import android.text.TextUtils;

import java.io.FileDescriptor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Objects;

import black.android.app.BRActivityManagerOreo;
import black.android.content.BRContentProviderHolderOreo;
import black.android.content.BRContentProviderNative;
import black.android.util.BRSingleton;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.env.AppSystemEnv;
import com.nexbox.core.core.env.SamsungHealthCompat;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.entity.am.RunningAppProcessInfo;
import com.nexbox.core.entity.am.RunningServiceInfo;
import com.nexbox.core.fake.delegate.ContentProviderDelegate;
import com.nexbox.core.fake.delegate.ProviderRoutePolicy;
import com.nexbox.core.fake.delegate.InnerReceiverDelegate;
import com.nexbox.core.fake.delegate.ServiceConnectionDelegate;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.fake.frameworks.BPackageManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.fake.service.base.PkgMethodProxy;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.proxy.record.ProxyPendingRecord;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.NexBoxIpcKeys;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.compat.ActivityManagerCompat;
import com.nexbox.core.utils.compat.BuildCompat;
import com.nexbox.core.utils.compat.BundleCompat;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;
import com.nexbox.core.utils.compat.TaskDescriptionCompat;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

import static android.content.Context.RECEIVER_EXPORTED;
import static android.content.Context.RECEIVER_NOT_EXPORTED;
import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ActivityManagerStub";
    private static final String SERVICE_NAME = "activity";

    public IActivityManagerProxy() {
        super(resolveActivityManagerBinder());
    }

    private static Object currentActivityManagerSingletonValue() {
        Object singleton = BRActivityManagerOreo.get().IActivityManagerSingleton();
        return BRSingleton.get(singleton).get();
    }

    private static Object resolveActivityManager() {
        Object service = currentActivityManagerSingletonValue();
        for (int depth = 0; depth < 8 && service != null
                && Proxy.isProxyClass(service.getClass()); depth++) {
            InvocationHandler handler = Proxy.getInvocationHandler(service);
            if (!(handler instanceof IActivityManagerProxy)) break;
            Object base = ((IActivityManagerProxy) handler).getBase();
            if (base == null || base == service) break;
            service = base;
        }
        return service;
    }

    private static IBinder resolveActivityManagerBinder() {
        Object service = resolveActivityManager();
        return service instanceof IInterface ? ((IInterface) service).asBinder() : null;
    }

    @Override
    protected Object getWho() {
        return resolveActivityManager();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        if (!(base instanceof IInterface)) {
            throw new IllegalStateException("ActivityManager interface is unavailable");
        }
        IBinder binder = ((IInterface) base).asBinder();
        if (binder == null) {
            throw new IllegalStateException("ActivityManager Binder is unavailable");
        }
        replaceServiceBase(base, binder);
        Object iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
        if (NexBoxCore.get().isGuestProcess()) {
            replaceSystemService(SERVICE_NAME);
        }
    }

    @Override
    public boolean isBadEnv() {
        if (getProxyInvocation() != currentActivityManagerSingletonValue()) return true;
        return NexBoxCore.get().isGuestProcess() && !isServiceCacheReplaced(SERVICE_NAME);
    }

    public boolean hasGuestProxyInfrastructureReady() {
        return ActivityManagerHookReadinessPolicy.hasProxyInfrastructure(
                getBase() != null, getProxyInvocation() != null, !isBadEnv());
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getAppStartMode"));
        addMethodHook(new PkgMethodProxy("setAppLockedVerifying"));
        addMethodHook(new PkgMethodProxy("reportJunkFromApp"));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && guestProcess) {
            return this;
        }
        if (guestProcess && ActivityManagerHookReadinessPolicy.shouldRejectGuestCall(
                method.getName(), hasRegisteredMethodHook(method.getName()))) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_required_hook_unavailable");
            throw new UnsupportedOperationException(
                    "Guest ActivityManager method handler is unavailable");
        }
        if (guestProcess
                && ActivityManagerHookReadinessPolicy.shouldRejectUnregisteredIntentSenderCall(
                        method.getName(), hasRegisteredMethodHook(method.getName()))) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_pending_intent_signature_unsupported");
            throw new UnsupportedOperationException(
                    "Unsupported guest PendingIntent creation signature");
        }
        if (guestProcess && ActivityManagerUidObserverPolicy.isUidObserverMethod(method.getName())
                && !hasRegisteredMethodHook(method.getName())) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_uid_observer_handler_unavailable");
            throw new UnsupportedOperationException(
                    "Guest UID observer method handler is unavailable");
        }
        if (guestProcess && "sendIntentSender".equals(method.getName())
                && !hasRegisteredMethodHook(method.getName())) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_intent_sender_hook_unavailable");
            throw new UnsupportedOperationException(
                    "Guest IntentSender send handler is unavailable");
        }
        // Provider, connection and permission operations preserve failures and execute once.
        // A default result or replay can hide a denial or register a second service binding.
        String name = method.getName();
        if (NexBoxCore.get().isGuestProcess() && ActivityTaskQueryPolicy.isHostTaskQuery(name)) {
            throw new SecurityException("Guest cannot query host task handles");
        }
        if (NexBoxCore.get().isGuestProcess() && "getInfoForIntentSender".equals(name)) {
            return GuestPendingIntentInfo.query(getBase(), method, args);
        }
        if (NexBoxCore.get().isGuestProcess() && "cancelIntentSender".equals(name)) {
            return cancelGuestIntentSender(getBase(), method, args);
        }
        if (NexBoxCore.get().isGuestProcess() && UriPermissionQueries.handles(name))
            return UriPermissionQueries.invoke(getBase(), method, args);
        if (NexBoxCore.get().isGuestProcess() && IUriGrantsManagerProxy.handles(name)) return IUriGrantsManagerProxy.handle(method, args);
        // Binder failure may follow a completed side effect. Never retry the intercepted
        // operation or turn a permission denial into a guessed, possibly wrong-typed result.
        return super.invoke(proxy, method, args);
    }

    @Override
    public IInterface queryLocalInterface(String descriptor) {
        try {
            if (descriptor == null || !descriptor.equals(getInterfaceDescriptor())) return null;
            return super.queryLocalInterface(descriptor);
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        }
    }

    @Override
    public boolean transact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
            throws RemoteException {
        rejectGuestRawBinder("transact");
        return super.transact(code, data, reply, flags);
    }

    @Override
    public void dump(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawBinder("dump");
        super.dump(fd, args);
    }

    @Override
    public void dumpAsync(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawBinder("dumpAsync");
        super.dumpAsync(fd, args);
    }

    private static void rejectGuestRawBinder(String methodName) {
        if (!NexBoxCore.get().isGuestProcess()) return;
        ServiceContractDiagnostics.record(
                "ActivityManager", methodName, "rejected", "guest_raw_ipc_unsupported");
        throw new SecurityException("Raw guest ActivityManager Binder calls are unsupported");
    }

    private static Object cancelGuestIntentSender(Object who, Method method, Object[] args) throws Throwable {
        Class<?>[] parameters = method.getParameterTypes();
        if (method.getReturnType() != void.class || args == null || args.length != 1
                || parameters.length != 1
                || !"android.content.IIntentSender".equals(parameters[0].getName())
                || parameters[0].getClassLoader() != IBinder.class.getClassLoader()
                || !(args[0] instanceof IInterface)) {
            ServiceContractDiagnostics.record("PendingIntent", "cancelIntentSender", "unsupported",
                    "cancellation_signature");
            throw new UnsupportedOperationException("Unsupported PendingIntent cancellation signature");
        }
        IBinder target = ((IInterface) args[0]).asBinder();
        if (target == null) throw new IllegalArgumentException("Missing PendingIntent token");
        Object info;
        Method infoMethod;
        try {
            infoMethod = who.getClass().getMethod("getInfoForIntentSender", parameters);
        } catch (NoSuchMethodException missingPublicMethod) {
            infoMethod = method.getDeclaringClass().getMethod("getInfoForIntentSender", parameters);
        }
        try {
            infoMethod.setAccessible(true);
            info = infoMethod.invoke(who, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
        Class<?> infoType = infoMethod.getReturnType();
        if (info == null || !"android.app.ActivityManager$PendingIntentInfo".equals(infoType.getName())) {
            ServiceContractDiagnostics.record("PendingIntent", "cancelIntentSender", "rejected",
                    "owner_metadata_unavailable");
            throw new SecurityException("PendingIntent owner metadata is unavailable");
        }
        String creatorPackage;
        int creatorUid;
        try {
            creatorPackage = (String) invokePendingIntentInfoAccessor(infoType, info, "getCreatorPackage");
            creatorUid = (Integer) invokePendingIntentInfoAccessor(infoType, info, "getCreatorUid");
        } catch (ReflectiveOperationException | RuntimeException ordinaryFailure) {
            throw new SecurityException("PendingIntent owner metadata could not be verified", ordinaryFailure);
        }
        if (PendingIntentCancellationPolicy.isClearlyExternalCreator(NexBoxCore.getHostPkg(),
                NexBoxCore.getHostUid(), creatorPackage, creatorUid)) {
            try {
                method.invoke(who, args);
                return null;
            } catch (InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }
        android.os.Bundle request = new android.os.Bundle();
        request.putBinder("target", target);
        IBActivityManagerService activities = NexBoxCore.getBActivityManager().getService();
        if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
        android.os.Bundle response = activities.pendingIntentOperation("cancel", request);
        if (response == null) throw new IllegalStateException("Virtual PendingIntent cancellation returned no result");
        if (!response.getBoolean("cancelled", false)) {
            ServiceContractDiagnostics.record("PendingIntent", "cancelIntentSender", "rejected",
                    response.getString("classification", "unregistered"));
            throw new SecurityException("PendingIntent does not belong to the current guest");
        }
        return null;
    }

    private static Object invokePendingIntentInfoAccessor(Class<?> infoType, Object info, String name)
            throws ReflectiveOperationException {
        Method accessor;
        try {
            accessor = infoType.getMethod(name);
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            try {
                accessor = infoType.getDeclaredMethod(name);
            } catch (NoSuchMethodException | SecurityException restrictedFailure) {
                accessor = HiddenApiBypass.getDeclaredMethod(infoType, name);
            }
        }
        accessor.setAccessible(true);
        try {
            return accessor.invoke(info);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof ReflectiveOperationException) {
                throw (ReflectiveOperationException) cause;
            }
            throw new IllegalStateException("PendingIntent metadata accessor failed", cause);
        }
    }

    @ProxyMethod("getUidProcessState")
    public static class GetUidProcessState extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            if (!ActivityManagerGuestQueryPolicy.supportsUidProcessStateSignature(
                    method.getName(), method.getReturnType().getName(), getParameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_uid_process_state_signature");
                throw new UnsupportedOperationException("Unsupported guest process state query signature");
            }
            AppConfig config = BActivityThread.getAppConfig();
            if (args == null || args.length != 2 || !(args[0] instanceof Integer)
                    || !(args[1] instanceof String) || config == null || config.token == null
                    || TextUtils.isEmpty(config.packageName) || config.buid <= 0
                    || config.userId < 0 || config.userGeneration <= 0L
                    || !ActivityManagerGuestQueryPolicy.matchesUidProcessStateSubject(
                            (Integer) args[0], (String) args[1], config.buid, config.packageName)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_process_state_subject_mismatch");
                throw new SecurityException("Guest process state query subject is not current");
            }
            GuestPermissionChecks.requireDeclaredAny("android.permission.PACKAGE_USAGE_STATS");
            IBActivityManagerService activities = BActivityManager.get().getService();
            if (activities == null) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "unavailable", "guest_process_generation_unavailable");
                throw new SecurityException("Guest process generation could not be verified");
            }
            AppConfig liveConfig;
            try {
                liveConfig = activities.resolveProviderCaller(android.os.Process.myPid(), config.token);
            } catch (RemoteException failure) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "unavailable", "guest_process_generation_unavailable");
                throw new SecurityException("Guest process generation could not be verified", failure);
            }
            if (liveConfig == null || !config.packageName.equals(liveConfig.packageName)
                    || !Objects.equals(config.processName, liveConfig.processName)
                    || config.bpid != liveConfig.bpid || config.buid != liveConfig.buid
                    || config.uid != liveConfig.uid || config.userId != liveConfig.userId
                    || !ActivityManagerGuestQueryPolicy.hasCurrentGuestGeneration(
                            config.userGeneration, liveConfig.userGeneration)
                    || !Objects.equals(config.token, liveConfig.token)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_process_generation_stale");
                throw new SecurityException("Guest process generation is no longer current");
            }
            Object[] mapped = args == null ? null : args.clone();
            mapped[0] = NexBoxCore.getHostUid();
            mapped[1] = NexBoxCore.getHostPkg();
            try {
                return method.invoke(who, mapped);
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            int authIndex = getAuthIndex(method);
            if (authIndex < 0) {
                if (guestProcess
                        && ProviderAcquisitionSignaturePolicy.rejectGuestUnknownSignature(authIndex)) {
                    ServiceContractDiagnostics.record("ContentProvider", method.getName(),
                            "unsupported", "guest_acquire_signature_unsupported");
                    throw new UnsupportedOperationException(
                            "Unsupported guest content provider acquisition signature");
                }
                return invokeProvider(who, method, args, "", "UNCLASSIFIED");
            }
            if (guestProcess && !ProviderAcquisitionSignaturePolicy.hasArguments(
                    method.getParameterTypes(), args, authIndex)) {
                ServiceContractDiagnostics.record("ContentProvider", method.getName(),
                        "rejected", "guest_acquire_arguments_malformed");
                throw new IllegalArgumentException("Invalid guest content provider request");
            }
            if (args == null || args.length != method.getParameterTypes().length
                    || !(args[authIndex] instanceof String)) {
                throw new IllegalArgumentException("Invalid content provider request");
            }
            int userIndex = authIndex + 1;
            String authority = (String) args[authIndex];
            String callerPackage = BActivityThread.getAppPackageName();
            if (TextUtils.isEmpty(callerPackage)) callerPackage = authIndex == 2 && args[1] instanceof String
                    ? (String) args[1] : NexBoxCore.getHostPkg();
            int userId = BActivityThread.getUserId();
            Object[] hostRequest = args.clone();
            if (authIndex == 2) hostRequest[1] = NexBoxCore.getHostPkg();
            hostRequest[userIndex] = NexBoxCore.getHostUserId();

            if (ProviderRoutePolicy.isContainerAuthority(authority, NexBoxCore.getHostPkg(), ProxyManifest.FREE_COUNT)) {
                if (NexBoxCore.get().isGuestProcess()
                        && !ProviderRoutePolicy.guestMayUseHostDiagnostics(authority,
                                NexBoxCore.getHostPkg(),
                                BActivityThread.getAppConfig() == null
                                        ? null : BActivityThread.getAppConfig().packageName,
                                BActivityThread.getAppConfig() != null)) {
                    ServiceContractDiagnostics.record(
                            "ContentProvider", method.getName(), "rejected", "host_diagnostics_authority");
                    throw new SecurityException("Guest cannot acquire the host diagnostics provider");
                }
                return acquireSystem(who, method, hostRequest, authority, callerPackage, userId);
            }
            if (NexBoxMediaContract.PUBLIC_AUTHORITY.equals(authority)) {
                hostRequest[authIndex] = ProxyManifest.getMediaProviderAuthority();
                Object content = acquireSystem(who, method, hostRequest, authority, callerPackage, userId);
                if (content != null) {
                    ProviderInfo info = BRContentProviderHolderOreo.get(content).info();
                    if (info != null) {
                        ProviderInfo publicInfo = new ProviderInfo(info);
                        publicInfo.authority = NexBoxMediaContract.PUBLIC_AUTHORITY;
                        Reflector.with(content).field("info").set(publicInfo);
                    }
                }
                return content;
            }
            if (ProviderRoutePolicy.isReservedSystemAuthority(authority)) {
                return acquireSystem(who, method, hostRequest, authority, callerPackage, userId);
            }

            // Read the checked virtual service first, including Google/GMS/GSF authorities.
            // Binder failure is not proof of absence and must not trigger a host fallback.
            IBPackageManagerService packages = BPackageManager.get().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ProviderInfo guest = packages.resolveContentProvider(authority, GET_META_DATA, userId);
            if (guest != null) {
                logRoute(authority, "GUEST", callerPackage, userId, guest.packageName);
                return acquireGuest(who, method, hostRequest, authority, callerPackage, userId, guest);
            }

            ProviderInfo host = NexBoxCore.getPackageManager().resolveContentProvider(authority, GET_META_DATA);
            if (host != null && com.nexbox.core.core.GmsCompat.isCorePackage(host.packageName)) {
                logRoute(authority, "UNAVAILABLE", callerPackage, userId, host.packageName);
                return null;
            }
            boolean open = host != null && AppSystemEnv.isOpenPackage(host.packageName);
            boolean allowed = !open || !ProviderRoutePolicy.requiresSamsungAccountOptIn(callerPackage, authority, host.packageName)
                    || SamsungHealthCompat.isHostSamsungAccountFallbackEnabled(userId, callerPackage);
            if (ProviderRoutePolicy.choose(authority, false, open, allowed) != ProviderRoutePolicy.Route.SYSTEM) {
                logRoute(authority, "UNAVAILABLE", callerPackage, userId, host == null ? "" : host.packageName);
                return null;
            }
            return acquireSystem(who, method, hostRequest, authority, callerPackage, userId);
        }

        private Object acquireSystem(Object who, Method method, Object[] args, String authority,
                String callerPackage, int userId) throws Throwable {
            logRoute(authority, "SYSTEM", callerPackage, userId, "");
            Object holder = invokeProvider(who, method, args, authority, "SYSTEM");
            ContentProviderDelegate.updateSystem(holder, authority);
            return holder;
        }

        private Object acquireGuest(Object who, Method method, Object[] hostRequest, String authority,
                String callerPackage, int userId, ProviderInfo providerInfo) throws Throwable {
            if (BActivityThread.getAppPid() < 0 || TextUtils.isEmpty(providerInfo.packageName)) return null;
            IBActivityManagerService activities = BActivityManager.get().getService();
            if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
            AppConfig config = activities.initProviderProcess(authority, userId);
            if (config == null || config.userId != userId || !providerInfo.packageName.equals(config.packageName)
                    || config.bpid < 0 || config.bpid >= ProxyManifest.FREE_COUNT) return null;
            if (config.bpid == BActivityThread.getAppPid()) {
                Object local = ContentProviderDelegate.findLocalGuestHolder(authority, providerInfo);
                ContentProviderDelegate.updateGuest(local, authority, callerPackage);
                return local;
            }
            IBinder binder = activities.acquireContentProviderClient(providerInfo);
            if (binder == null) return null;
            IInterface guest = BRContentProviderNative.get().asInterface(binder);
            if (guest == null) return null;
            hostRequest[getAuthIndex(method)] = ProxyManifest.getProxyAuthorities(config.bpid);
            Object holder = invokeProvider(who, method, hostRequest, authority, "GUEST_TRANSPORT");
            if (holder == null) return null;
            Reflector.with(holder).field("info").set(new ProviderInfo(providerInfo));
            BRContentProviderHolderOreo.get(holder)._set_provider(guest);
            ContentProviderDelegate.updateGuest(holder, authority, callerPackage);
            return holder;
        }

        private static Object invokeProvider(Object who, Method method, Object[] args,
                String authority, String route) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                try {
                    Slog.w(TAG, "action=acquireProvider authority=" + authority + " route=" + route
                            + " signature=" + method.toGenericString() + " error=" + cause.getClass().getSimpleName());
                } catch (Throwable ignored) {
                    // Preserve the provider's failure even if the diagnostic sink is unavailable.
                }
                throw cause;
            }
        }

        private static void logRoute(String authority, String route, String callerPackage, int userId,
                String providerPackage) {
            try {
                if (!Slog.isLoggable(TAG, android.util.Log.DEBUG)) return;
                Slog.d(TAG, "action=acquireProvider authority=" + authority + " route=" + route
                        + " caller=" + callerPackage + " virtualUser=" + userId
                        + " provider=" + providerPackage + " transportCaller=" + NexBoxCore.getHostPkg()
                        + " transportUid=" + NexBoxCore.getHostUid());
            } catch (Throwable ignored) {
                // Logging is best-effort, not part of acquiring a provider.
            }
        }

        protected int getAuthIndex(Method method) {
            String[] typeNames = new String[method.getParameterTypes().length];
            for (int index = 0; index < typeNames.length; index++) {
                typeNames[index] = method.getParameterTypes()[index].getName();
            }
            return ProviderAcquisitionSignaturePolicy.authorityIndex(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), typeNames);
        }
    }

    @ProxyMethod("isBackgroundRestricted")
    public static class IsBackgroundRestricted extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            if (!ActivityManagerGuestQueryPolicy.supportsBackgroundRestrictionSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_background_restriction_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest background restriction signature");
            }
            if (args == null || args.length != 1 || !(args[0] instanceof String)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "malformed_background_restriction_arguments");
                throw new UnsupportedOperationException(
                        "Malformed guest background restriction arguments");
            }
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_background_restriction_backend_unavailable");
            throw new UnsupportedOperationException(
                    "Guest background restriction state is not virtualized");
        }
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            ForegroundServiceCallPolicy.Layout layout =
                    ForegroundServiceCallPolicy.resolveStartServiceLayout(method);
            if (layout == null || !layout.hasArguments(method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_service_start_signature");
                throw new UnsupportedOperationException("Unsupported guest service start signature");
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (!ForegroundServiceCallPolicy.matchesGuestPackage(
                    (String) args[layout.callingPackageIndex()], guestPackage)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "service_start_package_not_owned_by_current_guest");
                throw new SecurityException("Guest service caller package is not current");
            }
            if (!ForegroundServiceCallPolicy.matchesGuestUser((Integer) args[layout.userIdIndex()],
                    BActivityThread.getUserId(), NexBoxCore.getHostUserId())) {
                throw new SecurityException("Guest service start targets another user");
            }
            Object caller = args[0];
            if (!(caller instanceof IInterface) || !((IInterface) caller).asBinder().equals(
                    BActivityThread.currentActivityThread().getActivityThread())) {
                throw new SecurityException("Guest service start application thread is not current");
            }
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ResolveInfo resolveInfo = packages.resolveService(intent, 0, resolvedType, BActivityThread.getUserId());
            if (resolveInfo == null) {
                if (Boolean.TRUE.equals(args[layout.foregroundIndex()])) {
                    ServiceContractDiagnostics.record("ForegroundService", method.getName(), "rejected",
                            "guest_host_foreground_service_unavailable");
                    throw new SecurityException("Guest cannot start a host foreground service");
                }
                ResolveInfo host = NexBoxCore.getPackageManager().resolveService(intent, GET_META_DATA);
                if (com.nexbox.core.core.GmsCompat.requiresVirtualComponent(intent, host == null ? null : host.serviceInfo)) return null;
                if (NexBoxCore.get().isGuestProcess()) {
                    if (host == null || host.serviceInfo == null) return null;
                    if (com.nexbox.core.core.GmsCompat.isCorePackage(host.serviceInfo.packageName)) return null;
                    GuestServiceFallbackAccess.enforce(host, BActivityThread.getUserId(), method.getName());
                } else {
                    String targetPackage = intent.getComponent() == null ? intent.getPackage()
                            : intent.getComponent().getPackageName();
                    if (targetPackage != null && (com.nexbox.core.core.GmsCompat.isCorePackage(targetPackage)
                            || packages.isInstalled(targetPackage, BActivityThread.getUserId()))) return null;
                }
                Object[] request = args.clone();
                request[layout.callingPackageIndex()] = NexBoxCore.getHostPkg();
                MethodParameterUtils.replaceUserIdIfNeeded(request, request.length - 1);
                return invokeServiceMethod(who, method, request);
            }

            boolean requireForeground = (Boolean) args[layout.foregroundIndex()];
            return NexBoxCore.getBActivityManager().startService(intent, resolvedType, requireForeground, BActivityThread.getUserId());
        }

        public int getRequireForeground() {
            return 3;
        }
    }

    @ProxyMethod("stopService")
    public static class StopService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            if (!guestProcess) {
                return method.invoke(who, args);
            }
            if (!ActivityManagerLifecycleCallPolicy.supportsStopServiceSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerLifecycleCallPolicy.hasStopServiceArguments(
                    method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_stop_service_signature_unsupported");
                throw new UnsupportedOperationException("Unsupported guest stopService signature");
            }
            return NexBoxCore.getBActivityManager().stopService(
                    (Intent) args[1], (String) args[2], BActivityThread.getUserId());
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()
                    && (!ActivityManagerLifecycleCallPolicy.supportsStopServiceTokenSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerLifecycleCallPolicy.hasStopServiceTokenArguments(
                    method.getParameterTypes(), args))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_stop_service_token_signature_unsupported");
                throw new UnsupportedOperationException("Unsupported guest stopServiceToken signature");
            }
            if (args == null || args.length != 3 || !(args[0] instanceof ComponentName)
                    || !(args[1] instanceof IBinder) || !(args[2] instanceof Integer)) return false;
            ComponentName componentName = (ComponentName) args[0];
            if (!componentName.getPackageName().equals(BActivityThread.getAppPackageName())) return false;
            IBActivityManagerService activities = BActivityManager.get().getService();
            if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
            return activities.stopServiceTokenIfCurrent(componentName, (IBinder) args[1],
                    (Integer) args[2], BActivityThread.getUserId());
        }
    }

    @ProxyMethod("setActivityLocusContext")
    public static class SetActivityLocusContext extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                                        
                        if (args != null && args.length >= 2) {
                            String targetPackage = (String) args[1];
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (targetPackage != null && !targetPackage.equals(currentPackage)) {
                                Slog.w(TAG, "SetActivityLocusContext: Attempting to set locus context for different package: " +
                                        targetPackage + " (current: " + currentPackage + "), returning success");
                                return null; 
                            }
                        }
                
                
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetActivityLocusContext: SecurityException caught, returning success", e);
                return null; 
            } catch (Exception e) {
                Slog.e(TAG, "SetActivityLocusContext: Error setting locus context", e);
                return null; 
            }
        }
    }

    public static Object BindServiceCommon(Object who, Method method, Object[] args) throws Throwable {
        ServiceBindingPolicy.Layout layout = ServiceBindingPolicy.layout(method.getName(), method.getParameterTypes());
        int userId = BActivityThread.getUserId();
        if (layout == null || args == null || args.length != method.getParameterTypes().length) {
            // An OEM signature must not be rewritten using guessed argument positions.
            ServiceBindingDiagnostics.report(method.toGenericString(), "signature", "UNCLASSIFIED", "",
                    "", "", userId, 0, 0, null, null, null, null);
            if (NexBoxCore.get().isGuestProcess()) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(), "rejected",
                        "unsupported_service_binding_signature");
                throw new UnsupportedOperationException("Unsupported guest service binding signature");
            }
            return invokeServiceMethod(who, method, args);
        }

        Object[] request = args.clone();
        String callerBefore = (String) request[layout.callingPackage];
        String callerAfter = NexBoxCore.getHostPkg();
        request[layout.callingPackage] = callerAfter;
        request[layout.userId] = NexBoxCore.getHostUserId();
        long flagsBefore = ServiceBindingPolicy.readFlags(request[5]);
        long flagsAfter = flagsBefore;
        String instanceBefore = layout.instanceName < 0 ? null : (String) request[layout.instanceName];
        String instanceAfter = instanceBefore;
        String route = "SYSTEM";
        String stage = "resolve";
        String component = "";
        OaidServiceBinder.RequestInfo oaid = null;
        ServiceConnectionDelegate.BindingLease binding = null;
        String connectionState = "unchanged";
        try {
            Intent suppliedIntent = (Intent) request[2];
            Intent intent = suppliedIntent == null ? null : new Intent(suppliedIntent);
            request[2] = intent;
            String resolvedType = (String) request[3];
            IServiceConnection connection = (IServiceConnection) request[4];
            if (intent != null) {
                ComponentName target = intent.getComponent();
                component = target == null ? "" : target.flattenToShortString();
                String accountUserKey = NexBoxIpcKeys.readKey(intent.hasExtra(NexBoxIpcKeys.ACCOUNT_USER_ID),
                        NexBoxIpcKeys.ACCOUNT_USER_ID, NexBoxIpcKeys.LEGACY_ACCOUNT_USER_ID);
                int requestedUser = intent.getIntExtra(accountUserKey, -1);
                if (requestedUser != -1) {
                    if (!NexBoxCore.get().isServerProcess() && requestedUser != userId) {
                        throw new SecurityException("A guest cannot bind a service in another profile");
                    }
                    userId = requestedUser;
                }
                NexBoxIpcKeys.removeExtras(intent, NexBoxIpcKeys.ACCOUNT_USER_ID, NexBoxIpcKeys.LEGACY_ACCOUNT_USER_ID);
                // A failed virtual lookup is not evidence that the service lives on the host.
                IBPackageManagerService packages = BPackageManager.get().getService();
                if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
                ResolveInfo resolved = packages.resolveService(intent, GET_META_DATA, resolvedType, userId);
                if (resolved != null) {
                    route = "GUEST_PROXY";
                    if (resolved.serviceInfo == null || TextUtils.isEmpty(resolved.serviceInfo.packageName)
                            || TextUtils.isEmpty(resolved.serviceInfo.name)) {
                        throw new IllegalStateException("Invalid virtual service metadata");
                    }
                    if (target == null) {
                        target = new ComponentName(resolved.serviceInfo.packageName, resolved.serviceInfo.name);
                        intent.setComponent(target);
                        component = target.flattenToShortString();
                    }
                    stage = "virtualBind";
                    IBActivityManagerService activities = BActivityManager.get().getService();
                    if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
                    ServiceConnectionDelegate existing = connection == null ? null
                            : ServiceConnectionDelegate.getDelegate(connection);
                    IBinder connectionBinder = connection == null ? null
                            : existing == null ? connection.asBinder() : existing.getOriginalBinder();
                    Intent proxyIntent = activities.bindService(intent,
                            connectionBinder, resolvedType, userId);
                    if (proxyIntent == null && com.nexbox.core.core.GmsCompat.isCorePackage(
                            resolved.serviceInfo.packageName)) {
                        // The Google crash circuit may reject a bind. Do not fall through to
                        // the host's GMS or convert temporary unavailability into a guest crash.
                        return 0;
                    }
                    ComponentName proxyComponent = proxyIntent == null ? null : proxyIntent.getComponent();
                    if (proxyComponent == null || !ServiceBindingPolicy.isOrdinaryProxy(
                            proxyComponent.getPackageName(), proxyComponent.getClassName(), callerAfter,
                            ProxyManifest.FREE_COUNT)) {
                        throw new IllegalStateException("Virtual binding did not return a container service");
                    }
                    request[2] = proxyIntent;
                    flagsAfter = ServiceBindingPolicy.flagsForOrdinaryProxy(flagsBefore);
                    request[5] = ServiceBindingPolicy.flagsArgument(flagsAfter, layout.longFlags);
                    instanceAfter = ServiceBindingPolicy.instanceForRoute(instanceBefore, true);
                    if (layout.instanceName >= 0) request[layout.instanceName] = instanceAfter;
                    if (connection != null) {
                        request[4] = ServiceConnectionDelegate.createProxy(connection, intent, userId);
                    }
                } else {
                    ResolveInfo host = NexBoxCore.getPackageManager().resolveService(intent, GET_META_DATA);
                    if (com.nexbox.core.core.GmsCompat.requiresVirtualComponent(intent, host == null ? null : host.serviceInfo)) {
                        return 0;
                    }
                    if (NexBoxCore.get().isGuestProcess()) {
                        if (host == null || host.serviceInfo == null
                                || com.nexbox.core.core.GmsCompat.isCorePackage(host.serviceInfo.packageName)) return 0;
                        GuestServiceFallbackAccess.enforce(host, userId, method.getName());
                    }
                    if (connection != null && OaidServiceBinder.matches(intent)) {
                        route = "SYSTEM_OAID";
                        oaid = OaidServiceBinder.describe(intent, host);
                        binding = ServiceConnectionDelegate.acquireBinding(connection, intent);
                        request[4] = binding.connection();
                    }
                }
            }
            // System/external bindings keep their instance, full flags and framework dispatcher.
            // A Binder IServiceConnection adapter belongs only in the request, never mConnection.
            stage = "ams";
            Object result = invokeServiceMethod(who, method, request);
            if (binding != null) {
                try {
                    connectionState = binding.finish(result instanceof Number && ((Number) result).intValue() > 0);
                } catch (RuntimeException cleanupFailure) {
                    connectionState = "cleanupFailed";
                    Slog.w("ServiceBinding", "action=bindService stage=connectionCleanup result=failed"
                            + " error=" + cleanupFailure.getClass().getSimpleName());
                }
            }
            ServiceBindingDiagnostics.report(method.getName(), stage, route, component, callerBefore,
                    callerAfter, userId, flagsBefore, flagsAfter, instanceBefore, instanceAfter, result, null, oaid, connectionState);
            return result;
        } catch (Throwable failure) {
            if (binding != null) {
                try {
                    connectionState = binding.finish(false);
                } catch (RuntimeException cleanupFailure) {
                    if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
                    connectionState = "cleanupFailed";
                }
            }
            ServiceBindingDiagnostics.report(method.getName(), stage, route, component, callerBefore,
                    callerAfter, userId, flagsBefore, flagsAfter, instanceBefore, instanceAfter, null, failure, oaid, connectionState);
            throw failure;
        }
    }

    private static Object invokeServiceMethod(Object who, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(who, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }
    @ProxyMethod("bindService")
    public static class BindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args);
        }

        @Override
        protected boolean isEnable() {
            return NexBoxCore.get().isGuestProcess() || NexBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindServiceInstance")
    public static class bindServiceInstance extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args);
        }

        @Override
        protected boolean isEnable() {
            return NexBoxCore.get().isGuestProcess() || NexBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindIsolatedService")
    public static class BindIsolatedService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who, method, args);
        }

        @Override
        protected boolean isEnable() {
            return NexBoxCore.get().isGuestProcess() || NexBoxCore.get().isServerProcess();
        }
    }

    @ProxyMethod("unbindService")
    public static class UnbindService extends MethodHook {

        @Override
        protected boolean isEnable() {
            return NexBoxCore.get().isGuestProcess() || NexBoxCore.get().isServerProcess();
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                if (!ActivityManagerServiceConnectionCallPolicy.supportsUnbind(
                        method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), getParameterTypeNames(method))
                        || !ActivityManagerServiceConnectionCallPolicy.hasServiceConnectionArgument(
                        method.getParameterTypes(), args)) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "unsupported_service_unbind_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest service unbind signature");
                }
                IServiceConnection supplied = (IServiceConnection) args[0];
                if (!ActivityManagerServiceConnectionCallPolicy.isLocalConnection(
                        supplied.asBinder(), supplied)) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "guest_service_connection_not_local");
                    throw new SecurityException(
                            "Guest service connection must belong to the current process");
                }
            }
            IServiceConnection connection = args != null && args.length == 1
                    && args[0] instanceof IServiceConnection ? (IServiceConnection) args[0] : null;
            ServiceConnectionDelegate delegate = connection == null ? null
                    : ServiceConnectionDelegate.getDelegate(connection);
            if (delegate == null) return invokeServiceMethod(who, method, args);
            Object[] request = args.clone();
            request[0] = delegate;
            // External/OAID bindings do not own a virtual service registration.
            // Update virtual counts before AMS can dispatch ProxyService.onUnbind.
            Throwable cleanupFailure = null;
            int[] virtualUsers = delegate.getVirtualUsers();
            try {
                if (virtualUsers.length > 0) {
                    IBActivityManagerService activities = BActivityManager.get().getService();
                    if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
                    for (int userId : virtualUsers) {
                        activities.unbindService(delegate.getOriginalBinder(), userId);
                    }
                    delegate.clearVirtualUsers();
                }
            } catch (Throwable failure) {
                cleanupFailure = failure;
            }
            Object result;
            try {
                // Even failed virtual cleanup must not leave the real connection bound.
                result = invokeServiceMethod(who, method, request);
            } catch (Throwable failure) {
                if (cleanupFailure != null && cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
                throw failure;
            }
            if (cleanupFailure != null) throw cleanupFailure;
            return result;
        }
    }

    @ProxyMethod("getRunningAppProcesses")
    public static class GetRunningAppProcesses extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()
                    && (!ActivityManagerGuestQueryPolicy.supportsRunningAppProcessesSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || args != null && args.length != 0)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_process_query_signature_unsupported");
                throw new UnsupportedOperationException(
                        "Unsupported guest running process query signature");
            }
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getMyMemoryState")
    public static class GetMyMemoryState extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()
                    && (!ActivityManagerGuestQueryPolicy.supportsMyMemoryStateSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || args == null || args.length != 1
                    || !(args[0] instanceof ActivityManager.RunningAppProcessInfo))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_guest_memory_state_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest process memory state signature");
            }
            if (args == null || args.length != 1
                    || !(args[0] instanceof ActivityManager.RunningAppProcessInfo)) {
                throw new IllegalArgumentException("Unsupported process memory state query");
            }
            AppConfig caller = BActivityThread.getAppConfig();
            if (caller == null || caller.buid < android.os.Process.FIRST_APPLICATION_UID) {
                throw new IllegalStateException("Guest process identity unavailable");
            }
            Object result = invokeServiceMethod(who, method, args);
            ((ActivityManager.RunningAppProcessInfo) args[0]).uid = caller.buid;
            return result;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()
                    && (!ActivityManagerGuestQueryPolicy.supportsRunningServicesSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerGuestQueryPolicy.hasRunningServicesArguments(
                    method.getParameterTypes(), args))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_service_query_signature_unsupported");
                throw new UnsupportedOperationException(
                        "Unsupported guest running service query signature");
            }
            if (args == null || args.length < 1 || !(args[0] instanceof Integer)) {
                throw new IllegalArgumentException("Missing running service limit");
            }
            int maxNum = (Integer) args[0];
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (maxNum <= 0) return new ArrayList<>();
            if (runningServices.mRunningServiceInfoList.size() > maxNum) {
                return new ArrayList<>(runningServices.mRunningServiceInfoList.subList(0, maxNum));
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return method.invoke(who, args);
            if (args == null || args.length == 0 || !(args[0] instanceof Integer)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_pending_intent_signature_unsupported");
                throw new UnsupportedOperationException(
                        "Unsupported guest PendingIntent creation signature");
            }
            int intentIndex = GuestHostActivityUriGrantPolicy.pendingIntentCreationIntentIndex(
                    method.getName(), method.getReturnType().getName(), getParameterTypeNames(method));
            if (intentIndex < 0
                    || !GuestHostActivityUriGrantPolicy.argumentsMatchPendingIntentCreation(
                            args, intentIndex)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_pending_intent_signature_unsupported");
                throw new UnsupportedOperationException(
                        "Unsupported guest PendingIntent creation signature");
            }
            if ((Integer) args[0] == 2) {
                if (GuestHostActivityUriGrantPolicy.rejectsActivityPendingIntentUriGrant(
                        (Integer) args[0], (android.os.Parcelable[]) args[intentIndex])) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "guest_activity_pending_intent_uri_grant_unavailable");
                    throw new SecurityException(
                            "Guest activity PendingIntent URI grants are unsupported");
                }
            }
            com.nexbox.core.utils.compat.PendingIntentCompat.requireSenderAccess(method.getReturnType());
            int index = intentIndex;
            Intent[] intents = (Intent[]) args[index];
            Intent[] copies = new Intent[intents.length];
            for (int i = 0; i < copies.length; i++) {
                copies[i] = new Intent(intents[i]);
                com.nexbox.core.utils.IntentSanitizer.sanitizeClassExtrasForIpc(copies[i]);
            }
            android.os.Bundle request = new android.os.Bundle();
            request.putInt("type", (Integer) args[0]);
            request.putInt("requestCode", (Integer) args[index - 1]);
            request.putParcelableArray("intents", copies);
            request.putStringArray("types", (String[]) args[index + 1]);
            request.putInt("flags", (Integer) args[index + 2]);
            IBActivityManagerService activities = NexBoxCore.getBActivityManager().getService();
            if (activities == null) throw new IllegalStateException("Virtual activity service unavailable");
            android.os.Bundle response = activities.pendingIntentOperation("create", request);
            if (response == null) throw new IllegalStateException("Virtual PendingIntent service returned no result");
            android.app.PendingIntent pending = BundleCompat.getParcelable(
                    response, "pending", android.app.PendingIntent.class);
            if (pending == null) {
                if (((Integer) args[index + 2] & android.app.PendingIntent.FLAG_NO_CREATE) != 0) return null;
                throw new IllegalStateException("Virtual PendingIntent creation returned no token");
            }
            IInterface sender = com.nexbox.core.utils.compat.PendingIntentCompat.getSender(pending);
            NexBoxCore.getBActivityManager().getIntentSender(sender.asBinder(), BActivityThread.getAppPackageName(), BActivityThread.getBUid());
            return sender;
        }
    }

    @ProxyMethod("getPackageForIntentSender")
    public static class getPackageForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return NexBoxCore.getBActivityManager().getPackageForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getUidForIntentSender")
    public static class getUidForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return NexBoxCore.getBActivityManager().getUidForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getIntentSenderWithSourceToken")
    public static class GetIntentSenderWithSourceToken extends GetIntentSender {
    }

    @ProxyMethod("getIntentSenderWithFeature")
    public static class GetIntentSenderWithFeature extends GetIntentSender {
    }

    @ProxyMethod("broadcastIntentWithFeature")
    public static class BroadcastIntentWithFeature extends BroadcastIntent {
    }

    @ProxyMethod("broadcastIntent")
    public static class BroadcastIntent extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            ActivityManagerBroadcastCallPolicy.Descriptor descriptor =
                    ActivityManagerBroadcastCallPolicy.resolve(method.getDeclaringClass().getName(),
                            method.getName(), method.getReturnType().getName(),
                            getParameterTypeNames(method));
            if (descriptor == null) {
                if (guestProcess) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "unsupported_broadcast_signature");
                    throw new UnsupportedOperationException("Unsupported guest broadcast signature");
                }
                return hookLegacyBroadcast(who, method, args);
            }
            if (!ActivityManagerBroadcastCallPolicy.hasArguments(
                    descriptor, method.getParameterTypes(), args)) {
                if (guestProcess) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "malformed_broadcast_arguments");
                    throw new UnsupportedOperationException("Malformed guest broadcast arguments");
                }
                return hookLegacyBroadcast(who, method, args);
            }
            Object[] request = args.clone();
            if (guestProcess) {
                return sendGuestBroadcast(descriptor, request);
            }
            Intent original = new Intent((Intent) request[descriptor.intentIndex()]);
            String[] requiredPermissions =
                    (String[]) request[descriptor.requiredPermissionsIndex()];
            String[] excludedPermissions = descriptor.excludedPermissionsIndex() < 0 ? null
                    : (String[]) request[descriptor.excludedPermissionsIndex()];
            String[] excludedPackages = descriptor.excludedPackagesIndex() < 0 ? null
                    : (String[]) request[descriptor.excludedPackagesIndex()];
            if (Boolean.TRUE.equals(request[descriptor.stickyIndex()])) {
                throw new SecurityException("Virtual sticky broadcasts are unsupported");
            }
            request[descriptor.intentIndex()] = NexBoxCore.getBActivityManager().getService()
                    .prepareBroadcast(original, (String) request[descriptor.resolvedTypeIndex()],
                            requiredPermissions, excludedPermissions, excludedPackages,
                            BActivityThread.getUserId());
            request[descriptor.resolvedTypeIndex()] = null;
            request[descriptor.requiredPermissionsIndex()] = null;
            if (descriptor.excludedPermissionsIndex() >= 0) {
                request[descriptor.excludedPermissionsIndex()] = null;
            }
            if (descriptor.excludedPackagesIndex() >= 0) {
                request[descriptor.excludedPackagesIndex()] = null;
            }
            request[descriptor.userIdIndex()] = NexBoxCore.getHostUserId();
            if (request[descriptor.resultReceiverIndex()] instanceof IIntentReceiver) {
                IIntentReceiver result =
                        (IIntentReceiver) request[descriptor.resultReceiverIndex()];
                request[descriptor.resultReceiverIndex()] = new IIntentReceiver.Stub() {
                    @Override public void performReceive(Intent ignored, int code, String data, Bundle extras,
                            boolean ordered, boolean sticky, int user) throws RemoteException {
                        black.android.content.BRIIntentReceiver.get(result).performReceive(original, code, data, extras,
                                ordered, sticky, BActivityThread.getUserId());
                    }
                };
            }
            return invokeBroadcastOriginal(who, method, request);
        }

        private static int sendGuestBroadcast(ActivityManagerBroadcastCallPolicy.Descriptor layout,
                Object[] args) throws RemoteException {
            AppConfig config = BActivityThread.getAppConfig();
            Object applicationThread = args[layout.callerIndex()];
            if (config == null || !(applicationThread instanceof IInterface)
                    || !BActivityThread.currentActivityThread().getActivityThread().equals(
                            ((IInterface) applicationThread).asBinder())
                    || !ActivityManagerReceiverCallPolicy.matchesGuestUser(
                            (Integer) args[layout.userIdIndex()], config.userId,
                            NexBoxCore.getHostUserId())) {
                throw new SecurityException("Broadcast caller or user is not current");
            }
            if ((Boolean) args[layout.stickyIndex()]) {
                throw new SecurityException("Virtual sticky broadcasts are unsupported");
            }
            Bundle options = (Bundle) args[layout.optionsIndex()];
            if ((Integer) args[layout.appOpIndex()] != -1 || options != null && !options.isEmpty()) {
                ServiceContractDiagnostics.record("ActivityManager", "broadcastIntent", "rejected",
                        "guest_broadcast_options_or_appop_unsupported");
                throw new UnsupportedOperationException("Virtual broadcast options/AppOps are unsupported");
            }
            com.nexbox.core.entity.am.PendingResultData initial =
                    new com.nexbox.core.entity.am.PendingResultData();
            initial.mOrderedHint = (Boolean) args[layout.serializedIndex()];
            initial.mResultCode = (Integer) args[layout.resultCodeIndex()];
            initial.mResultData = (String) args[layout.resultDataIndex()];
            initial.mResultExtras = (Bundle) args[layout.resultExtrasIndex()];
            IBActivityManagerService activities = BActivityManager.get().getService();
            if (activities == null) throw new IllegalStateException("Virtual broadcast service unavailable");
            IBinder resultReceiver = InnerReceiverDelegate.resultReceiver(
                    (IIntentReceiver) args[layout.resultReceiverIndex()]);
            // The backend returns acceptance only. All receiver and result callbacks use separately
            // issued completion tokens; no guest application-thread token reaches host AMS.
            try {
                return activities.broadcastIntent(new Intent((Intent) args[layout.intentIndex()]),
                        (String) args[layout.resolvedTypeIndex()],
                        (String[]) args[layout.requiredPermissionsIndex()],
                        layout.excludedPermissionsIndex() < 0 ? null
                                : (String[]) args[layout.excludedPermissionsIndex()],
                        layout.excludedPackagesIndex() < 0 ? null
                                : (String[]) args[layout.excludedPackagesIndex()],
                        initial, resultReceiver, config.userId);
            } catch (RemoteException | RuntimeException failure) {
                InnerReceiverDelegate.discardResultReceiver(resultReceiver);
                throw failure;
            }
        }

        private static Object hookLegacyBroadcast(Object who, Method method, Object[] args)
                throws Throwable {
            Object[] request = args.clone();
            int index = -1;
            for (int i = 0; i < request.length; i++) {
                if (request[i] instanceof Intent) {
                    index = i;
                    break;
                }
            }
            if (index < 0) throw new IllegalArgumentException("Missing broadcast intent");
            Intent original = new Intent((Intent) request[index]);
            String[] permissions = null;
            String[] excludedPermissions = null;
            String[] excludedPackages = null;
            int permissionArrays = 0;
            for (int i = index + 2; i < request.length; i++) {
                if (method.getParameterTypes()[i] == String[].class) {
                    String[] values = (String[]) request[i];
                    if (permissionArrays == 0) permissions = values;
                    else if (permissionArrays == 1) excludedPermissions = values;
                    else if (permissionArrays == 2) excludedPackages = values;
                    else throw new UnsupportedOperationException("Unknown broadcast permission signature");
                    permissionArrays++;
                    request[i] = null;
                }
            }
            int userIndex = request.length - 1;
            if (method.getParameterTypes()[userIndex] != int.class
                    || method.getParameterTypes()[userIndex - 1] != boolean.class
                    || method.getParameterTypes()[userIndex - 2] != boolean.class) {
                throw new UnsupportedOperationException("Unknown broadcast signature");
            }
            if (Boolean.TRUE.equals(request[userIndex - 1])) {
                throw new SecurityException("Virtual sticky broadcasts are unsupported");
            }
            request[index] = NexBoxCore.getBActivityManager().getService().prepareBroadcast(
                    original, (String) request[index + 1], permissions, excludedPermissions,
                    excludedPackages, BActivityThread.getUserId());
            request[index + 1] = null;
            request[userIndex] = NexBoxCore.getHostUserId();
            if (request[index + 2] instanceof IIntentReceiver) {
                IIntentReceiver result = (IIntentReceiver) request[index + 2];
                request[index + 2] = new IIntentReceiver.Stub() {
                    @Override public void performReceive(Intent ignored, int code, String data,
                            Bundle extras, boolean ordered, boolean sticky, int user)
                            throws RemoteException {
                        black.android.content.BRIIntentReceiver.get(result).performReceive(
                                original, code, data, extras, ordered, sticky,
                                BActivityThread.getUserId());
                    }
                };
            }
            return invokeBroadcastOriginal(who, method, request);
        }

        private static Object invokeBroadcastOriginal(Object who, Method method, Object[] args)
                throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            if (!ActivityManagerReceiverCallPolicy.supportsUnregisterReceiver(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerReceiverCallPolicy.hasUnregisterArguments(
                    method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_receiver_unregistration_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest receiver unregistration signature");
            }
            IIntentReceiver receiver = (IIntentReceiver) args[0];
            IBinder binder = receiver.asBinder();
            if (binder == null || binder.queryLocalInterface(
                    "android.content.IIntentReceiver") != receiver) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_receiver_callback_not_local");
                throw new SecurityException("Guest receiver callback must be local");
            }
            synchronized (binder) {
                InnerReceiverDelegate delegate = InnerReceiverDelegate.getDelegate(binder);
                if (delegate == null || !delegate.isRegistered()) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "guest_receiver_not_registered");
                    throw new IllegalArgumentException("Receiver is not registered by this guest");
                }
                delegate.unregisterVirtual();
            }
            return null;
        }
    }
    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            boolean guestProcess = NexBoxCore.get().isGuestProcess();
            if (!guestProcess) {
                return method.invoke(who, args);
            }
            if (!ActivityManagerLifecycleCallPolicy.supportsFinishReceiverSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerLifecycleCallPolicy.hasFinishReceiverArguments(
                    method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_finish_receiver_signature_unsupported");
                throw new UnsupportedOperationException("Unsupported guest finishReceiver signature");
            }
            boolean ownedToken = com.nexbox.core.app.GuestBroadcastCompletion.finish(
                    (IBinder) args[0], (Integer) args[1], (String) args[2],
                    (android.os.Bundle) args[3], (Boolean) args[4]);
            if (ownedToken) {
                return null;
            }
            if (ActivityManagerLifecycleCallPolicy.rejectUnownedGuestFinishReceiver(
                    guestProcess, ownedToken)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_receiver_completion_token_not_owned");
                throw new SecurityException(
                        "Guest broadcast completion token is not owned by this process");
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                boolean supported = ActivityManagerServiceConnectionCallPolicy.supportsPublishService(
                        method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), getParameterTypeNames(method));
                if (supported && args != null && args.length == 3 && args[0] instanceof IBinder
                        && (args[1] instanceof Intent || args[1] instanceof IBinder)
                        && (args[2] == null || args[2] instanceof IBinder)
                        && com.nexbox.core.proxy.GuestServicePublication.consume(
                                (IBinder) args[0], args[1], (IBinder) args[2])) {
                    Object result = invokeServiceMethod(who, method, args);
                    Slog.d("ServiceBinding", "action=publishService stage=systemReturned route=ownedProxy");
                    return result;
                }
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", supported ? "guest_service_publication_not_owned"
                                : "unsupported_publish_service_signature");
                throw new UnsupportedOperationException(
                        "Guest service publication rejected: "
                                + (!supported ? "unsupported_signature:" + method.toGenericString()
                                        : "unowned_proxy_receipt"));
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()
                    && (!ActivityManagerGuestQueryPolicy.supportsPeekServiceSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))
                    || !ActivityManagerGuestQueryPolicy.hasPeekServiceArguments(
                    method.getParameterTypes(), args))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "guest_peek_service_signature_unsupported");
                throw new UnsupportedOperationException("Unsupported guest peekService signature");
            }
            MethodParameterUtils.replaceLastAppPkg(args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBinder peek = NexBoxCore.getBActivityManager().peekService(intent, resolvedType, BActivityThread.getUserId());
            return peek;
        }
    }

    
    @ProxyMethod("sendIntentSender")
    public static class SendIntentSender extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // Virtual PendingIntents are real OS capabilities targeting our checked carrier.
            // Returning zero without sending drops alarms/actions and falsely reports success.
            Object result = invokeServiceMethod(who, method, args);
            Slog.dLazy(TAG, () -> "action=sendIntentSender stage=systemReturned result=" + result);
            return result;
        }
    }

    
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return registerBroadcast(who, method, args);
        }
    }

    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return registerBroadcast(who, method, args);
        }
    }

    private static Object registerBroadcast(Object who, Method method, Object[] args)
            throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) {
            return invokeServiceMethod(who, method, args);
        }
        ActivityManagerReceiverCallPolicy.RegistrationLayout layout =
                ActivityManagerReceiverCallPolicy.resolveRegistration(
                        method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), getParameterTypeNames(method));
        if (layout == null) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "unsupported_receiver_registration_signature");
            throw new UnsupportedOperationException("Unsupported guest receiver registration signature");
        }
        if (!ActivityManagerReceiverCallPolicy.hasRegistrationArguments(
                layout, method.getParameterTypes(), args)) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "malformed_receiver_registration_arguments");
            throw new UnsupportedOperationException("Malformed guest receiver registration arguments");
        }
        String guestPackage = BActivityThread.getAppPackageName();
        if (!ActivityManagerReceiverCallPolicy.matchesGuestPackage(
                (String) args[layout.callerPackageIndex()], guestPackage)) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "receiver_package_not_owned_by_current_guest");
            throw new SecurityException("Guest receiver caller package is not current");
        }
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null || !ActivityManagerReceiverCallPolicy.matchesGuestUser(
                (Integer) args[layout.userIdIndex()], config.userId, NexBoxCore.getHostUserId())) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "receiver_user_not_owned_by_current_guest");
            throw new SecurityException("Guest receiver user is not current");
        }
        Object caller = args[0];
        IBinder currentApplicationThread = BActivityThread.currentActivityThread().getActivityThread();
        if (!(caller instanceof IInterface) || currentApplicationThread == null
                || !currentApplicationThread.equals(((IInterface) caller).asBinder())) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "receiver_application_thread_not_current");
            throw new SecurityException("Guest receiver application thread is not current");
        }
        if (args[layout.receiverIndex()] == null) {
            android.content.IntentFilter filter = (android.content.IntentFilter) args[layout.filterIndex()];
            VirtualUserQueries.current();
            if (filter != null && filter.countActions() == 1
                    && Intent.ACTION_BATTERY_CHANGED.equals(filter.getAction(0))
                    && filter.countDataSchemes() == 0 && filter.countDataTypes() == 0
                    && filter.countCategories() == 0 && args[layout.permissionIndex()] == null) {
                Object[] query = args.clone();
                query[layout.callerPackageIndex()] = NexBoxCore.getHostPkg();
                query[layout.userIdIndex()] = NexBoxCore.getHostUserId();
                query[layout.filterIndex()] = new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                Intent battery = (Intent) invokeServiceMethod(who, method, query);
                Slog.d("Broadcast", "action=querySticky stage=systemReturned kind=battery");
                return battery == null ? null : new Intent(battery);
            }
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_host_sticky_broadcast_unavailable");
            throw new UnsupportedOperationException(
                    "Guest sticky broadcast queries are unsupported");
        }
        if (args[layout.filterIndex()] == null) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "malformed_receiver_registration_arguments");
            throw new IllegalArgumentException("Guest receiver filter is required");
        }
        IIntentReceiver receiver = (IIntentReceiver) args[layout.receiverIndex()];
        IBinder binder = receiver.asBinder();
        if (binder == null || binder.queryLocalInterface(
                "android.content.IIntentReceiver") != receiver) {
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_receiver_callback_not_local");
            throw new SecurityException("Guest receiver callback must be local");
        }
        int flags = (Integer) args[layout.flagsIndex()];
        if (BuildCompat.isTiramisu()
                && (flags & (RECEIVER_EXPORTED | RECEIVER_NOT_EXPORTED)) == 0) {
            flags |= RECEIVER_NOT_EXPORTED;
        } else if (!BuildCompat.isTiramisu()) {
            flags |= RECEIVER_EXPORTED;
        }
        synchronized (binder) {
            InnerReceiverDelegate delegate;
            try {
                delegate = InnerReceiverDelegate.createProxy(receiver);
                delegate.registerVirtual((android.content.IntentFilter) args[layout.filterIndex()],
                        (String) args[layout.permissionIndex()], flags);
            } catch (Throwable failure) {
                InnerReceiverDelegate existing = InnerReceiverDelegate.getDelegate(binder);
                if (existing != null) existing.discardIfUnregistered();
                throw failure;
            }
        }
        return null;
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return method.invoke(who, args);
            }
            if (!ForegroundServiceCallPolicy.supportsSetForeground(method.getDeclaringClass().getName(),
                    method.getName(), method.getReturnType().getName(), getParameterTypeNames(method))
                    || args == null || args.length != 6 || !(args[0] instanceof ComponentName)
                    || !(args[1] instanceof IBinder) || !(args[2] instanceof Integer)
                    || args[3] != null && !(args[3] instanceof android.app.Notification)
                    || !(args[4] instanceof Integer) || !(args[5] instanceof Integer)) {
                ServiceContractDiagnostics.record("ForegroundService", method.getName(), "rejected", "unsupported_signature");
                throw new UnsupportedOperationException("Unsupported guest foreground service signature");
            }
            return com.nexbox.core.proxy.GuestForegroundServices.setForeground(who, method, args);
        }
    }

    @ProxyMethod("getForegroundServiceType")
    public static class GetForegroundServiceType extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) return invokeServiceMethod(who, method, args);
            if (!ForegroundServiceCallPolicy.supportsGetForegroundType(method.getDeclaringClass().getName(),
                    method.getName(), method.getReturnType().getName(), getParameterTypeNames(method))
                    || args == null || args.length != 2 || !(args[0] instanceof ComponentName) || !(args[1] instanceof IBinder)) {
                throw new UnsupportedOperationException("Unsupported foreground type query signature");
            }
            return com.nexbox.core.proxy.GuestForegroundServices.getType((ComponentName) args[0], (IBinder) args[1]);
        }
    }

    @ProxyMethod("updateServiceGroup")
    public static class UpdateServiceGroup extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (NexBoxCore.get().isGuestProcess()) {
                if (!ActivityManagerServiceConnectionCallPolicy.supportsUpdateServiceGroup(
                        method.getDeclaringClass().getName(), method.getName(),
                        method.getReturnType().getName(), getParameterTypeNames(method))
                        || !ActivityManagerServiceConnectionCallPolicy.hasUpdateServiceGroupArguments(
                        method.getParameterTypes(), args)) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "unsupported_service_group_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest service group signature");
                }
                IServiceConnection connection = (IServiceConnection) args[0];
                if (!ActivityManagerServiceConnectionCallPolicy.isLocalConnection(
                        connection.asBinder(), connection)) {
                    ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                            "rejected", "guest_service_connection_not_local");
                    throw new SecurityException(
                            "Guest service connection must belong to the current process");
                }
            }
            if (args != null && args.length == 3 && args[0] instanceof IServiceConnection) {
                ServiceConnectionDelegate delegate = ServiceConnectionDelegate.getDelegate((IServiceConnection) args[0]);
                if (delegate != null) {
                    Object[] request = args.clone();
                    request[0] = delegate;
                    return invokeServiceMethod(who, method, request);
                }
            }
            return invokeServiceMethod(who, method, args);
        }
    }

    @ProxyMethod("getHistoricalProcessExitReasons")
    public static class getHistoricalProcessExitReasons extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return ParceledListSliceCompat.create(method, new ArrayList<>());
        }
    }

    @ProxyMethods({"getCurrentUser", "getCurrentUserId"})
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                try {
                    return method.invoke(who, args);
                } catch (InvocationTargetException failure) {
                    throw failure.getCause() == null ? failure : failure.getCause();
                }
            }
            if (!ActivityManagerGuestQueryPolicy.supportsCurrentUserSignature(
                    method.getName(), method.getReturnType().getName(), getParameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_current_user_signature");
                throw new UnsupportedOperationException("Unsupported guest current-user query signature");
            }
            AppConfig config = BActivityThread.getAppConfig();
            if (config == null) throw new IllegalStateException("Current virtual user is unavailable");
            // These are views of the same virtual user, not privileged host-user queries.
            Object result;
            if ("getCurrentUserId".equals(method.getName())) {
                if (method.getReturnType() != int.class) {
                    throw new IllegalStateException("Unsupported current-user ID signature");
                }
                result = config.userId;
            } else {
                result = VirtualUserQueries.info(VirtualUserQueries.current());
            }
            Slog.dLazy(TAG, () -> "stage=currentUser method=" + method.getName()
                    + " source=virtual userId=" + config.userId + " generation=" + config.userGeneration);
            return result;
        }
    }

    private static String[] getParameterTypeNames(Method method) {
        Class<?>[] parameters = method.getParameterTypes();
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            names[index] = parameters[index].getName();
        }
        return names;
    }

    @ProxyMethods({"checkPermission", "checkPermissionForDevice"})
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GuestPermissionChecks.invoke(PermissionCheckPolicy.Backend.ACTIVITY, who, method, args);
        }
    }


    
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setRequestedOrientation")
    public static class setRequestedOrientation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                Slog.e("IActivityManagerProxy", "Container operation failed", e);
            }
            return 0;
        }
    }

    @ProxyMethod("registerUidObserver")
    public static class registerUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return rejectGuestUidObserverCall(who, method, args);
        }
    }

    @ProxyMethod("registerUidObserverForUids")
    public static class registerUidObserverForUids extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return rejectGuestUidObserverCall(who, method, args);
        }
    }

    @ProxyMethod("addUidToObserver")
    public static class addUidToObserver extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return rejectGuestUidObserverCall(who, method, args);
        }
    }

    @ProxyMethod("removeUidFromObserver")
    public static class removeUidFromObserver extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return rejectGuestUidObserverCall(who, method, args);
        }
    }

    @ProxyMethod("isUidActive")
    public static class isUidActive extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return rejectGuestUidObserverCall(who, method, args);
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            if (!ActivityManagerUidObserverPolicy.supportsGuestCall(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_uid_observer_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest UID observer cleanup signature");
            }
            return null;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeServiceMethod(who, method, args);
            }
            if (!ActivityManagerConfigurationPolicy.supportsGlobalUpdateSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), getParameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "unsupported_global_configuration_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest global configuration signature");
            }
            if (!ActivityManagerConfigurationPolicy.hasArguments(
                    method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                        "rejected", "malformed_global_configuration_arguments");
                throw new IllegalArgumentException("Invalid guest global configuration request");
            }
            ServiceContractDiagnostics.record("ActivityManager", method.getName(),
                    "rejected", "guest_global_configuration_backend_unavailable");
            return Boolean.FALSE;
        }
    }

    private static Object rejectGuestUidObserverCall(Object who, Method method, Object[] args)
            throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) {
            return invokeServiceMethod(who, method, args);
        }
        boolean supported = ActivityManagerUidObserverPolicy.supportsGuestCall(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), getParameterTypeNames(method));
        ServiceContractDiagnostics.record("ActivityManager", method.getName(), "rejected",
                supported ? "guest_uid_observer_backend_unavailable"
                        : "unsupported_uid_observer_signature");
        throw new UnsupportedOperationException(
                "Guest UID observer state is not virtualized");
    }
}
