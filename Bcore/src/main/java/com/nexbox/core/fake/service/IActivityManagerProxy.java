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
import android.os.IInterface;
import android.text.TextUtils;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Objects;

import black.android.app.BRActivityManagerOreo;
import black.android.app.BRLoadedApkReceiverDispatcher;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import black.android.content.BRContentProviderHolderOreo;
import black.android.content.BRContentProviderNative;
import black.android.content.pm.BRUserInfo;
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
import com.nexbox.core.fake.hook.ClassInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.fake.service.base.PkgMethodProxy;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.proxy.record.ProxyBroadcastRecord;
import com.nexbox.core.proxy.record.ProxyPendingRecord;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.compat.ActivityManagerCompat;
import com.nexbox.core.utils.compat.BuildCompat;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;
import com.nexbox.core.utils.compat.TaskDescriptionCompat;
import com.nexbox.core.utils.Slog;

import static android.content.Context.RECEIVER_EXPORTED;
import static android.content.Context.RECEIVER_NOT_EXPORTED;
import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends ClassInvocationStub {
    public static final String TAG = "ActivityManagerStub";

    @Override
    protected Object getWho() {
        Object iActivityManager = null;
        iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        return BRSingleton.get(iActivityManager).get();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        Object iActivityManager = null;
        iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
    }

    @Override
    public boolean isBadEnv() {
        return getProxyInvocation() != getWho();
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
        // Provider, connection and permission operations preserve failures and execute once.
        // A default result or replay can hide a denial or register a second service binding.
        String name = method.getName();
        if ("getContentProvider".equals(name) || ServiceBindingPolicy.isBindMethod(name)
                || "unbindService".equals(name) || "updateServiceGroup".equals(name)
                || "checkPermission".equals(name) || "checkPermissionForDevice".equals(name)) {
            return super.invoke(proxy, method, args);
        }
        try {
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            
            String methodName = method.getName();
            Slog.w(TAG, "ActivityManager invoke: SecurityException in " + methodName + ", returning safe default", e);
            
            
            if (methodName.startsWith("set") || methodName.startsWith("update")) {
                return null; 
            } else if (methodName.startsWith("get") || methodName.startsWith("query")) {
                return null; 
            } else if (methodName.startsWith("start") || methodName.startsWith("bind")) {
                return false; 
            } else if (methodName.startsWith("stop") || methodName.startsWith("unbind")) {
                return true; 
            } else {
                return null; 
            }
        } catch (Exception e) {
            Slog.e(TAG, "ActivityManager invoke: Unexpected error in " + method.getName(), e);
            return super.invoke(proxy, method, args);
        }
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int authIndex = getAuthIndex();
            if (args == null || args.length <= getUserIndex() || !(args[authIndex] instanceof String)) {
                return invokeProvider(who, method, args, "", "UNCLASSIFIED");
            }
            String authority = (String) args[authIndex];
            String callerPackage = BActivityThread.getAppPackageName();
            if (TextUtils.isEmpty(callerPackage)) callerPackage = args[1] instanceof String ? (String) args[1] : NexBoxCore.getHostPkg();
            int userId = BActivityThread.getUserId();
            Object[] hostRequest = args.clone();
            hostRequest[1] = NexBoxCore.getHostPkg();
            hostRequest[getUserIndex()] = NexBoxCore.getHostUserId();

            if (ProviderRoutePolicy.isContainerAuthority(authority, NexBoxCore.getHostPkg(), ProxyManifest.FREE_COUNT)) {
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
            AppConfig config = activities.initProcess(providerInfo.packageName, providerInfo.processName, userId);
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
            hostRequest[getAuthIndex()] = ProxyManifest.getProxyAuthorities(config.bpid);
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

        protected int getAuthIndex() {
            
            return 2;
        }

        protected int getUserIndex() {
            return getAuthIndex() + 1;
        }
    }

    @ProxyMethod("isBackgroundRestricted")
    public static class IsBackgroundRestricted extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        if (args[i] instanceof String) {
                            String pkg = (String) args[i];
                            String hostPkg = NexBoxCore.getHostPkg();
                            String vPkg = BActivityThread.getAppPackageName();
                            if (!TextUtils.isEmpty(pkg)
                                    && !TextUtils.isEmpty(hostPkg)
                                    && Objects.equals(pkg, vPkg)
                                    && !Objects.equals(pkg, hostPkg)) {
                                args[i] = hostPkg;
                            }
                            break;
                        }
                    }
                }
                return method.invoke(who, args);
            } catch (Throwable e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                if (cause instanceof IllegalArgumentException) {
                    String msg = cause.getMessage();
                    if (msg != null && msg.contains("cannot query restriction state")) {
                        Slog.w(TAG, "UID/package mismatch in isBackgroundRestricted, returning false: " + msg);
                        return false;
                    }
                }
                throw e;
            }
        }
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            ResolveInfo resolveInfo = NexBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, BActivityThread.getUserId());
            if (resolveInfo == null) {
                return method.invoke(who, args);
            }

            int requireForegroundIndex = getRequireForeground();
            boolean requireForeground = false;
            if (requireForegroundIndex != -1) {
                requireForeground = (boolean) args[requireForegroundIndex];
            }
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
            try {
                Intent intent = (Intent) args[1];
                String resolvedType = (String) args[2];
                
                                        
                        if (intent != null && intent.getComponent() != null) {
                            String servicePackage = intent.getComponent().getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopService: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning false");
                                return false;
                            }
                        }
                
                return NexBoxCore.getBActivityManager().stopService(intent, resolvedType, BActivityThread.getUserId());
            } catch (SecurityException e) {
                Slog.w(TAG, "StopService: SecurityException caught, returning false", e);
                return false;
            } catch (Exception e) {
                Slog.e(TAG, "StopService: Error stopping service", e);
                return false;
            }
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                ComponentName componentName = (ComponentName) args[0];
                IBinder token = (IBinder) args[1];
                
                                        
                        if (componentName != null) {
                            String servicePackage = componentName.getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopServiceToken: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning true");
                                return true;
                            }
                        }
                
                NexBoxCore.getBActivityManager().stopServiceToken(componentName, token, BActivityThread.getUserId());
                return true;
            } catch (SecurityException e) {
                Slog.w(TAG, "StopServiceToken: SecurityException caught, returning true", e);
                return true;
            } catch (Exception e) {
                Slog.e(TAG, "StopServiceToken: Error stopping service token", e);
                return true;
            }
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
        try {
            Intent suppliedIntent = (Intent) request[2];
            Intent intent = suppliedIntent == null ? null : new Intent(suppliedIntent);
            request[2] = intent;
            String resolvedType = (String) request[3];
            IServiceConnection connection = (IServiceConnection) request[4];
            if (intent != null) {
                ComponentName target = intent.getComponent();
                component = target == null ? "" : target.flattenToShortString();
                int requestedUser = intent.getIntExtra("_B_|_UserId", -1);
                if (requestedUser != -1) userId = requestedUser;
                // A failed virtual lookup is not evidence that the service lives on the host.
                IBPackageManagerService packages = BPackageManager.get().getService();
                if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
                ResolveInfo resolved = packages.resolveService(intent, 0, resolvedType, userId);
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
                } else if (connection != null && OaidServiceBinder.matches(intent)) {
                    route = "SYSTEM_OAID";
                    request[4] = ServiceConnectionDelegate.createProxy(connection, intent);
                }
            }
            // System/external bindings keep their instance, full flags and framework dispatcher.
            // A Binder IServiceConnection adapter belongs only in the request, never mConnection.
            stage = "ams";
            Object result = invokeServiceMethod(who, method, request);
            ServiceBindingDiagnostics.report(method.getName(), stage, route, component, callerBefore,
                    callerAfter, userId, flagsBefore, flagsAfter, instanceBefore, instanceAfter, result, null);
            return result;
        } catch (Throwable failure) {
            ServiceBindingDiagnostics.report(method.getName(), stage, route, component, callerBefore,
                    callerAfter, userId, flagsBefore, flagsAfter, instanceBefore, instanceAfter, null, failure);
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
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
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
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningAppProcesses == null) {
                return new ArrayList<>();
            }
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningServices == null) {
                return new ArrayList<>();
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int type = (int) args[0];
            Intent[] intents = (Intent[]) args[getIntentsIndex(args)];
            MethodParameterUtils.replaceFirstAppPkg(args);

            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId != 0 && args.length > 0 && args[args.length - 1] instanceof Integer) {
                int userId = (int) args[args.length - 1];
                if (userId == 0 || userId == -1) {
                    args[args.length - 1] = hostUserId;
                }
            }

            for (int i = 0; i < intents.length; i++) {
                Intent intent = intents[i];
                switch (type) {
                    case ActivityManagerCompat.INTENT_SENDER_ACTIVITY:
                        Intent shadow = new Intent();
                        shadow.setComponent(new ComponentName(NexBoxCore.getHostPkg(), ProxyManifest.getProxyPendingActivity(BActivityThread.getAppPid())));
                        ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                        intents[i] = shadow;
                        break;
                }
            }
            IInterface invoke = (IInterface) method.invoke(who, args);
            if (invoke != null) {
                String[] packagesForUid = BPackageManager.get().getPackagesForUid(BActivityThread.getCallingBUid());
                if (packagesForUid.length < 1) {
                    packagesForUid = new String[]{NexBoxCore.getHostPkg()};
                }
                NexBoxCore.getBActivityManager().getIntentSender(invoke.asBinder(), packagesForUid[0], BActivityThread.getCallingBUid());
            }
            return invoke;
        }

        private int getIntentsIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent[]) {
                    return i;
                }
            }
            return 6;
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
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId != 0 && args != null && args.length > 0) {
                int lastIndex = args.length - 1;
                if (args[lastIndex] instanceof Integer) {
                    int userId = (int) args[lastIndex];
                    if (userId == 0) {
                        args[lastIndex] = hostUserId;
                    }
                }
            }

            int intentIndex = getIntentIndex(args);
            Intent intent = (Intent) args[intentIndex];
            String resolvedType = (String) args[intentIndex + 1];
            Intent proxyIntent = NexBoxCore.getBActivityManager().sendBroadcast(intent, resolvedType, BActivityThread.getUserId());
            if (proxyIntent != null) {
                // The guest Application may not exist yet when an app broadcasts from a very early
                // init path (e.g. a ContentProvider or static initializer that runs before
                // makeApplication). getApplication() is null there, so fall back to the thread's
                // context ClassLoader (the guest LoadedApk's loader during bootstrap) instead of
                // dereferencing null and crashing the whole guest process.
                android.app.Application application = BActivityThread.getApplication();
                ClassLoader extrasLoader = application != null
                        ? application.getClassLoader()
                        : Thread.currentThread().getContextClassLoader();
                if (extrasLoader != null) {
                    proxyIntent.setExtrasClassLoader(extrasLoader);
                }
                ProxyBroadcastRecord.saveStub(proxyIntent, intent, BActivityThread.getUserId());
                args[intentIndex] = proxyIntent;
            }
            
            for (int i = 0; i < args.length; i++) {
                Object o = args[i];
                if (o instanceof String[]) {
                    args[i] = null;
                }
            }
            return method.invoke(who, args);
        }

        int getIntentIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Intent) {
                    return i;
                }
            }
            return 1;
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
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
            return 0;
        }
    }

    
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends MethodHook{
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);

            int hostUserId = NexBoxCore.getHostUserId();
            int userIdIndex = getUserIdIndex();
            if (hostUserId != 0 && userIdIndex >= 0 && userIdIndex < args.length && args[userIdIndex] instanceof Integer) {
                int userId = (int) args[userIdIndex];
                if (userId == 0 || userId == -1) {
                    args[userIdIndex] = hostUserId;
                }
            }

            int receiverIndex = getReceiverIndex();
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            
            if (args[getPermissionIndex()] != null) {
                args[getPermissionIndex()] = null;
            }

            // These flags were introduced in Android 13, not Android 14 (U).
            if (BuildCompat.isTiramisu()) {
                int flagsIndex = args.length - 1;
                int flags = (int)args[flagsIndex];
                if((flags & RECEIVER_NOT_EXPORTED) == 0 && (flags & RECEIVER_EXPORTED) == 0){
                    flags |= RECEIVER_NOT_EXPORTED;
                }
                args[flagsIndex] = flags;
            }

            return method.invoke(who, args);
        }

        public int getReceiverIndex() {
            return 4;
        }

        public int getPermissionIndex() {
            return 6;
        }

        public int getUserIdIndex() {
            return getPermissionIndex() + 1;
        }
    }

    
    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = 2;
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            int permissionIndex = 4;
            
            if (args[permissionIndex] != null) {
                args[permissionIndex] = null;
            }

            int hostUserId = NexBoxCore.getHostUserId();
            int userIdIndex = permissionIndex + 1;
            if (hostUserId != 0 && userIdIndex < args.length && args[userIdIndex] instanceof Integer) {
                int userId = (int) args[userIdIndex];
                if (userId == 0 || userId == -1) {
                    args[userIdIndex] = hostUserId;
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("grantUriPermission")
    public static class GrantUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            for (int i = args.length - 1; i >= 0; i--) {
                if (args[i] instanceof Integer) {
                    args[i] = 0; 
                    break;
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("updateServiceGroup")
    public static class UpdateServiceGroup extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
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
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getCurrentUser")
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object nexBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "NexBox", BRUserInfo.get().FLAG_PRIMARY());
            return nexBox;
        }
    }

    @ProxyMethods({"checkPermission", "checkPermissionForDevice"})
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GuestPermissionChecks.invoke(PermissionCheckPolicy.Backend.ACTIVITY, who, method, args);
        }
    }

    @ProxyMethod("checkUriPermission")
    public static class checkUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PERMISSION_GRANTED;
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
            return 0;
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
