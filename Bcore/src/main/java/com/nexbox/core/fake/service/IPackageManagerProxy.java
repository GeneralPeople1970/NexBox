package com.nexbox.core.fake.service;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import black.android.app.ContextImpl;
import black.android.content.pm.BRPackageManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.env.AppSystemEnv;
import com.nexbox.core.core.env.SamsungHealthCompat;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.FakeCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.fake.service.base.PkgMethodProxy;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.TextInputDiagnostics;
import com.nexbox.core.utils.TextInputDiagnostics.Component;
import com.nexbox.core.utils.compat.BuildCompat;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class IPackageManagerProxy extends BinderInvocationStub {
    public static final String TAG = "PackageManagerStub";
    private static final String CLONE_INSTALLER_PACKAGE = "com.android.vending";

    private static Object invokeOriginal(Object who, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(who, args);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    private static Object querySystemTextUi(Object who, Method method, Object[] args) throws Throwable {
        String packageName = args != null && args.length > 0 && args[0] instanceof String ? (String) args[0] : null;
        String route = SystemTextMenuPolicy.EDITOR_PACKAGE.equals(packageName) ? "ROM_EDITOR" : "ROM_CLIPBOARD_UI";
        int userIndex = SystemTextMenuPolicy.androidUserIndex(method);
        if (args == null || args.length != method.getParameterTypes().length
                || userIndex < 0 || NexBoxCore.getHostUserId() < 0
                || !SystemTextMenuPolicy.isTextUiPackage(packageName)) {
            TextInputDiagnostics.state(Component.NATIVE_MENU, method.getName(),
                    "route=" + route + " available=false reason=unsupportedSignature");
            return null;
        }
        return TextInputDiagnostics.call(Component.NATIVE_MENU, method.getName(), "route=" + route, () -> {
            Object[] request = args.clone();
            request[userIndex] = NexBoxCore.getHostUserId();
            Object result;
            long identity = Binder.clearCallingIdentity();
            try {
                result = invokeOriginal(who, method, request);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
            ApplicationInfo info = result instanceof ApplicationInfo ? (ApplicationInfo) result
                    : result instanceof PackageInfo ? ((PackageInfo) result).applicationInfo : null;
            boolean allowed = info != null && packageName.equals(info.packageName)
                    && SystemTextMenuPolicy.isSystemTextUi(info.packageName, info.flags);
            TextInputDiagnostics.state(Component.NATIVE_MENU, method.getName(),
                    "route=" + route + " available=" + allowed + " reason="
                            + (info == null ? "packageMissing" : allowed ? "systemPackage" : "notSystemPackage"));
            // MIUI loads FloatingActionModeHelper from com.miuix.editor, and creates a
            // com.miui.phrase context for its clipboard dialog. Preserve their real
            // code/resources; component routing and system permission checks stay intact.
            return allowed ? result : null;
        });
    }

    @ProxyMethod("getPackageInstaller")
    public static class GetPackageInstaller extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GuestPackageInstallerProxy.create(method.getReturnType());
        }
    }

    private static final String PKG_SAMSUNG_HEALTH = "com.sec.android.app.shealth";
    private static final String PKG_SAMSUNG_ACCOUNT = "com.osp.app.signin";

    private static boolean shouldHideHostSamsungAccountForSamsungHealth(String queriedPackageName) {
        if (!PKG_SAMSUNG_ACCOUNT.equals(queriedPackageName)) {
            return false;
        }
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (!PKG_SAMSUNG_HEALTH.equals(callerPackage)) {
                return false;
            }
            int userId = BActivityThread.getUserId();
            return !SamsungHealthCompat.isHostSamsungAccountFallbackEnabled(userId, callerPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean shouldHideHostSamsungAccountForSamsungHealth(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            String targetPackage = intent.getPackage();
            if (targetPackage == null) {
                ComponentName cn = intent.getComponent();
                if (cn != null) {
                    targetPackage = cn.getPackageName();
                }
            }
            return shouldHideHostSamsungAccountForSamsungHealth(targetPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean shouldHideHostSamsungAccountForSamsungHealthCaller() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (!PKG_SAMSUNG_HEALTH.equals(callerPackage)) {
                return false;
            }
            int userId = BActivityThread.getUserId();
            return !SamsungHealthCompat.isHostSamsungAccountFallbackEnabled(userId, callerPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static List<ResolveInfo> filterOutSamsungAccountActivities(List<ResolveInfo> resolves) {
        if (resolves == null || resolves.isEmpty()) {
            return resolves;
        }
        ArrayList<ResolveInfo> filtered = new ArrayList<>(resolves.size());
        for (ResolveInfo ri : resolves) {
            if (ri == null) {
                continue;
            }
            ActivityInfo ai = ri.activityInfo;
            if (ai != null && PKG_SAMSUNG_ACCOUNT.equals(ai.packageName)) {
                continue;
            }
            filtered.add(ri);
        }
        return filtered;
    }

    public IPackageManagerProxy() {
        super(black.android.os.BRServiceManager.get().getService("package"));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())
                && PackageManagerBinderPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (NexBoxCore.get().isGuestProcess()) {
            PackageManagerGuestStatePolicy.Decision decision =
                    PackageManagerGuestStatePolicy.classify(method);
            if (decision == PackageManagerGuestStatePolicy.Decision.LOCAL_FALSE
                    || decision == PackageManagerGuestStatePolicy.Decision.LOCAL_NULL
                    || decision == PackageManagerGuestStatePolicy.Decision.LOCAL_INSTALLED) {
                ServiceContractDiagnostics.record("PackageManager", method.getName(),
                        "defaulted", PackageManagerGuestStatePolicy.reason(
                                method.getName(), decision));
                return PackageManagerGuestStatePolicy.localResult(method, args);
            }
            if (decision
                    == PackageManagerGuestStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("PackageManager", method.getName(),
                        "rejected", PackageManagerGuestStatePolicy.reason(
                                method.getName(), decision));
                throw new UnsupportedOperationException(
                        "Unsupported guest package lifecycle state signature");
            }
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (PackageManagerBinderPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "PackageManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest PackageManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    protected Object getWho() {
        return getServiceInterface("package", "android.content.pm.IPackageManager");
    }

    public boolean isHostProvider(ComponentName component, ProviderInfo observed, int userId)
            throws ReflectiveOperationException {
        Object platformService = getBase();
        if (component == null || observed == null || platformService == null) {
            throw new IllegalStateException("Host package service is unavailable");
        }
        for (Method method : platformService.getClass().getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!"getProviderInfo".equals(method.getName()) || parameters.length != 3
                    || parameters[0] != ComponentName.class || parameters[2] != int.class
                    || (parameters[1] != int.class && parameters[1] != long.class)
                    || method.getReturnType() != ProviderInfo.class) continue;
            Object flags = parameters[1] == long.class ? 0L : 0;
            method.setAccessible(true);
            ProviderInfo host = (ProviderInfo) method.invoke(platformService, component, flags, userId);
            return host != null && host.applicationInfo != null
                    && observed.applicationInfo != null
                    && component.getPackageName().equals(host.packageName)
                    && component.getClassName().equals(host.name)
                    && host.packageName.equals(observed.packageName)
                    && host.name.equals(observed.name)
                    && host.applicationInfo.dataDir != null
                    && host.applicationInfo.dataDir.equals(observed.applicationInfo.dataDir);
        }
        throw new NoSuchMethodException("IPackageManager.getProviderInfo");
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRActivityThread.get()._set_sPackageManager(proxyInvocation);
        replaceSystemService("package");
        Object systemContext = BRActivityThread.get(NexBoxCore.mainThread()).getSystemContext();
        BRContextImpl.get(systemContext).getPackageManager();
        PackageManager packageManager = BRContextImpl.get(systemContext).mPackageManager();
        if (packageManager != null) {
            BRPackageManager.get().disableApplicationInfoCache();
            try {
                Reflector.on("android.app.ApplicationPackageManager")
                        .field("mPM")
                        .set(packageManager, proxyInvocation);
            } catch (Exception e) {
                throw new IllegalStateException("Cannot update PackageManager service cache", e);
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return !isServiceCacheReplaced("package") || BRActivityThread.get().sPackageManager() != getProxyInvocation();
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new RejectPermissionChangeListener("addOnPermissionsChangeListener"));
        addMethodHook(new RejectPermissionChangeListener("removeOnPermissionsChangeListener"));
        XiaomiSecurityBypass xiaomiSecurityBypass = new XiaomiSecurityBypass();
        for (String methodName : XiaomiSecurityBypass.XIAOMI_SECURITY_METHODS) {
            addMethodHook(methodName, xiaomiSecurityBypass);
        }
    }

    private static final class RejectPermissionChangeListener extends MethodHook {
        private final String methodName;

        RejectPermissionChangeListener(String methodName) {
            this.methodName = methodName;
        }

        @Override
        protected String getMethodName() {
            return methodName;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            if (!PermissionChangeListenerPolicy.isSupportedListenerMethod(method)) {
                PermissionChangeListenerPolicy.rejectUnknownSignature("PackageManager", methodName);
            }
            if (PermissionChangeListenerPolicy.isRegistration(methodName)) {
                PermissionChangeListenerPolicy.rejectGuestRegistration("PackageManager", methodName);
            }
            PermissionChangeListenerPolicy.ignoreGuestRemoval("PackageManager", methodName);
            return null;
        }
    }

    @ProxyMethod("resolveIntent")
    public static class ResolveIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = intentQueryFlags(method, args);
            Intent intent = (Intent) args[0];

            // Privacy-first Samsung Health behavior: when host Samsung Account fallback is OFF,
            // ensure SaSDK cannot resolve intents into the host Samsung Account app.
            if (shouldHideHostSamsungAccountForSamsungHealth(intent)) {
                return null;
            }

            String resolvedType = (String) args[1];
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ResolveInfo resolveInfo = packages.resolveIntent(intent, resolvedType, flags, NexBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            if (!GuestSystemPackageFallbackPolicy.allowsHostIntentQuery(intent)
                    || NexBoxCore.getHostUserId() < 0) return null;
            MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
            ResolveInfo host = (ResolveInfo) invokeOriginal(who, method, args);
            if (com.nexbox.core.core.GmsCompat.requiresVirtualComponent(
                    intent, host == null ? null : host.activityInfo)) return null;
            return GuestSystemPackageFallbackPolicy.allowActivity(host);
        }
    }

    @ProxyMethod("resolveService")
    public static class ResolveService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = intentQueryFlags(method, args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ResolveInfo resolveInfo = packages.resolveService(intent, flags, resolvedType, NexBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            if (!GuestSystemPackageFallbackPolicy.allowsHostIntentQuery(intent)
                    || NexBoxCore.getHostUserId() < 0) return null;
            MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
            ResolveInfo host = (ResolveInfo) invokeOriginal(who, method, args);
            if (com.nexbox.core.core.GmsCompat.requiresVirtualComponent(
                    intent, host == null ? null : host.serviceInfo)) return null;
            return GuestSystemPackageFallbackPolicy.allowService(host);
        }
    }

    @ProxyMethod("getInstallSourceInfo")
    public static class GetInstallSourceInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args != null && args.length > 0 ? (String) args[0] : null;
            if (packageName == null) {
                return method.invoke(who, args);
            }

            int userId = NexBoxCore.getUserId();
            if (NexBoxCore.get().isInstalled(packageName, userId)) {
                Object info = createCloneInstallSourceInfo();
                if (info != null) {
                    return info;
                }
                // Last resort: behave like "not installed" rather than crashing the caller with NPE.
                throw new PackageManager.NameNotFoundException(packageName);
            }

            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }

            throw new PackageManager.NameNotFoundException(packageName);
        }

        private Object createCloneInstallSourceInfo() {
            // Local imports and host clones share one virtual installer. Do not copy the
            // host installer, and do not invent an initiating signature or update owner.
            try {
                Class<?> cls = Class.forName("android.content.pm.InstallSourceInfo");
                Class<?> signingInfo = Class.forName("android.content.pm.SigningInfo");
                Class<?>[][] signatures = {
                        {String.class, signingInfo, String.class, String.class, String.class, int.class},
                        {String.class, signingInfo, String.class, String.class, int.class},
                        {String.class, signingInfo, String.class, String.class}
                };
                Object[][] arguments = {
                        {CLONE_INSTALLER_PACKAGE, null, null, CLONE_INSTALLER_PACKAGE, null,
                                android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE},
                        {CLONE_INSTALLER_PACKAGE, null, null, CLONE_INSTALLER_PACKAGE,
                                android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE},
                        {CLONE_INSTALLER_PACKAGE, null, null, CLONE_INSTALLER_PACKAGE}
                };
                // Prefer the newest shape so Android 13+ also reports PACKAGE_SOURCE_STORE.
                for (int index = 0; index < signatures.length; index++) {
                    try {
                        Constructor<?> ctor = cls.getDeclaredConstructor(signatures[index]);
                        ctor.setAccessible(true);
                        return ctor.newInstance(arguments[index]);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable error) {
                Slog.w(TAG, "action=getInstallSourceInfo success=false", error);
            }
            Slog.w(TAG, "action=getInstallSourceInfo reason=unsupported_framework_constructor");
            return null;
        }
    }

    @ProxyMethod("setComponentEnabledSetting")
    public static class SetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            String packageName = componentName != null ? componentName.getPackageName() : null;
            if (packageName != null && NexBoxCore.get().isInstalled(packageName, NexBoxCore.getUserId())) {
                return 0;
            }
            if (packageName != null && AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, 3);
                return method.invoke(who, args);
            }
            return 0;
        }
    }

    @ProxyMethod("setApplicationEnabledSetting")
    public static class SetApplicationEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            if (packageName != null && NexBoxCore.get().isInstalled(packageName, NexBoxCore.getUserId())) {
                return null;
            }
            if (packageName != null && AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, 3);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getApplicationEnabledSetting")
    public static class GetApplicationEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            if (packageName != null && NexBoxCore.get().isInstalled(packageName, NexBoxCore.getUserId())) {
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (packageName != null && AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        }
    }

    @ProxyMethod("getComponentEnabledSetting")
    public static class GetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            String packageName = componentName != null ? componentName.getPackageName() : null;
            if (packageName != null && NexBoxCore.get().isInstalled(packageName, NexBoxCore.getUserId())) {
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (packageName != null && AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        }
    }

    @ProxyMethod("getPackageInfo")
    public static class GetPackageInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);

            // Samsung Health SaSDK should not detect the host Samsung Account package unless the
            // explicit per-app fallback toggle is enabled.
            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                return null;
            }
            
            
            // An installed guest (including Play Store querying itself) must see its own
            // version, UID, signatures and declared permissions, not the legacy fake entry.
            // An unavailable virtual service is not proof that the package is absent.
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            PackageInfo packageInfo = packages.getPackageInfo(packageName, flags, NexBoxCore.getUserId());
            if (packageInfo != null) {
                // Preserve the core's declared-manifest / real-host-grant intersection.
                return packageInfo;
            }

            if (com.nexbox.core.core.GmsCompat.isCorePackage(packageName)) return null;
            if (SystemTextMenuPolicy.isTextUiPackage(packageName)) {
                return querySystemTextUi(who, method, args);
            }

            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }

    }

    @ProxyMethod("getPackageUid")
    public static class GetPackageUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) return -1;
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ApplicationInfo info = packages.getApplicationInfo(packageName, 0, BActivityThread.getUserId());
            if (info != null) return info.uid;
            if (com.nexbox.core.core.GmsCompat.isCorePackage(packageName)
                    || !AppSystemEnv.isOpenPackage(packageName)) return -1;
            Object[] request = args.clone();
            MethodParameterUtils.replaceUserIdIfNeeded(request, request.length - 1);
            try {
                return method.invoke(who, request);
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }
    }

    @ProxyMethod("getProviderInfo")
    public static class GetProviderInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ProviderInfo providerInfo = NexBoxCore.getBPackageManager().getProviderInfo(componentName, flags, NexBoxCore.getUserId());
            if (providerInfo != null)
                return providerInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getReceiverInfo")
    public static class GetReceiverInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo receiverInfo = NexBoxCore.getBPackageManager().getReceiverInfo(componentName, flags, NexBoxCore.getUserId());
            if (receiverInfo != null)
                return receiverInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getActivityInfo")
    public static class GetActivityInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo activityInfo = NexBoxCore.getBPackageManager().getActivityInfo(componentName, flags, NexBoxCore.getUserId());
            if (activityInfo != null)
                return activityInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getServiceInfo")
    public static class GetServiceInfo extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ServiceInfo serviceInfo = NexBoxCore.getBPackageManager().getServiceInfo(componentName, flags, NexBoxCore.getUserId());
            if (serviceInfo != null)
                return serviceInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getInstalledApplications")
    public static class GetInstalledApplications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<ApplicationInfo> installedApplications = NexBoxCore.getBPackageManager().getInstalledApplications(flags, NexBoxCore.getUserId());
            return ParceledListSliceCompat.create(method, installedApplications);
        }
    }

    @ProxyMethod("getInstalledPackages")
    public static class GetInstalledPackages extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<PackageInfo> installedPackages = NexBoxCore.getBPackageManager().getInstalledPackages(flags, NexBoxCore.getUserId());
            return ParceledListSliceCompat.create(method, installedPackages);
        }
    }

    @ProxyMethod("getApplicationInfo")
    public static class GetApplicationInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // ActivityThread finishes binding the host Application before a restored proxy's
            // provider can receive AppConfig. This one framework self-query needs no core lease.
            if (PackageManagerBootstrapPolicy.allows(method, args, NexBoxCore.getHostPkg(),
                    NexBoxCore.getHostUserId(), NexBoxCore.get().isGuestProcess(),
                    BActivityThread.getAppConfig() != null,
                    android.os.Looper.myLooper() == android.os.Looper.getMainLooper(),
                    Binder.getCallingPid() == android.os.Process.myPid())) {
                Slog.d("PackageManagerBootstrap", "method=getApplicationInfo stage=hostMetadata"
                        + " reason=unbound_host_application");
                return method.invoke(who, args);
            }
            String packageName = (String) args[0];

            int flags = MethodParameterUtils.toInt(args[1]);

            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                return null;
            }



            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ApplicationInfo applicationInfo = packages.getApplicationInfo(packageName, flags, NexBoxCore.getUserId());
            if (applicationInfo != null) {
                return applicationInfo;
            }
            if (com.nexbox.core.core.GmsCompat.isCorePackage(packageName)) return null;
            if (SystemTextMenuPolicy.isTextUiPackage(packageName)) {
                return querySystemTextUi(who, method, args);
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("queryContentProviders")
    public static class QueryContentProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[2]);
            List<ProviderInfo> providers = NexBoxCore.getBPackageManager().
                    queryContentProviders(NexBoxCore.getAppProcessName(), NexBoxCore.getBUid(), flags, NexBoxCore.getUserId());
            return ParceledListSliceCompat.create(method, providers);
        }
    }

    @ProxyMethod("queryIntentActivities")
    public static class QueryIntentActivities extends MethodHook {
        @Override
        @SuppressWarnings("unchecked")
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = intentQueryFlags(method, args);
            Intent intent = (Intent) args[0];
            String type = (String) args[1];

            List<ResolveInfo> resolves = NexBoxCore.getBPackageManager()
                    .queryIntentActivities(intent, flags, type, BActivityThread.getUserId());

            if (resolves != null && !resolves.isEmpty()) {
                if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                    resolves = filterOutSamsungAccountActivities(resolves);
                }
                return ParceledListSliceCompat.create(method, resolves);
            }

            if (!GuestSystemPackageFallbackPolicy.allowsHostIntentQuery(intent)) {
                return ParceledListSliceCompat.create(method, new ArrayList<>());
            }
            Object[] hostArgs = args.clone();
            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId < 0) {
                return ParceledListSliceCompat.create(method, new ArrayList<>());
            }
            hostArgs[3] = hostUserId;
            Object hostOut = method.invoke(who, hostArgs);
            List<ResolveInfo> hostList = null;
            if (hostOut instanceof List) {
                hostList = (List<ResolveInfo>) hostOut;
            } else if (ParceledListSliceCompat.isParceledListSlice(hostOut)) {
                try {
                    hostList = Reflector.with(hostOut).method("getList").call();
                } catch (Throwable ignored) {
                }
            }
            List<ResolveInfo> visibleHostList =
                    GuestSystemPackageFallbackPolicy.filterHostActivities(hostList);
            if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                visibleHostList = filterOutSamsungAccountActivities(visibleHostList);
            }
            return ParceledListSliceCompat.create(method, visibleHostList);
        }
    }

    @ProxyMethod("queryIntentReceivers")
    public static class QueryBroadcastReceivers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = intentQueryFlags(method, args);
            Intent intent = (Intent) args[0];
            String type = (String) args[1];
            List<ResolveInfo> resolves = NexBoxCore.getBPackageManager().queryBroadcastReceivers(intent, flags, type, BActivityThread.getUserId());
            Slog.dLazy(TAG, () -> "queryIntentReceivers count=" + (resolves == null ? 0 : resolves.size()));

            
            return ParceledListSliceCompat.create(method, resolves);
        }
    }

    private static int intentQueryFlags(Method method, Object[] args) {
        if (!GuestSystemPackageFallbackPolicy.isSupportedIntentQuerySignature(method, args)) {
            throw new UnsupportedOperationException("Unsupported package intent query signature: " + method.getName());
        }
        return MethodParameterUtils.toInt(args[2]);
    }

    private static int providerQueryFlags(Method method, Object[] args) {
        if (!GuestSystemPackageFallbackPolicy.isSupportedProviderQuerySignature(method, args)) {
            throw new UnsupportedOperationException(
                    "Unsupported package provider query signature: " + method.getName());
        }
        return MethodParameterUtils.toInt(args[1]);
    }

    @ProxyMethod("resolveContentProvider")
    public static class ResolveContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = providerQueryFlags(method, args);
            String authority = (String) args[0];
            if (NexBoxMediaContract.PUBLIC_AUTHORITY.equals(authority)) {
                ProviderInfo providerInfo = NexBoxCore.getPackageManager()
                        .resolveContentProvider(NexBoxCore.getHostPkg() + ".nexbox.MediaProvider", flags);
                if (providerInfo != null) {
                    providerInfo = new ProviderInfo(providerInfo);
                    providerInfo.authority = NexBoxMediaContract.PUBLIC_AUTHORITY;
                    return providerInfo;
                }
            }
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) throw new IllegalStateException("Virtual package service unavailable");
            ProviderInfo providerInfo = packages.resolveContentProvider(authority, flags, BActivityThread.getUserId());
            return providerInfo;
        }
    }

    @ProxyMethod("canRequestPackageInstalls")
    public static class CanRequestPackageInstalls extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return method.invoke(who, args);
            }
            Class<?>[] parameterTypes = method.getParameterTypes();
            if (method.getReturnType() != boolean.class || parameterTypes.length != 2
                    || parameterTypes[0] != String.class || parameterTypes[1] != int.class
                    || args == null || args.length != 2 || !(args[0] instanceof String)
                    || !(args[1] instanceof Integer)) {
                ServiceContractDiagnostics.record(
                        "PackageManager", method.getName(), "rejected",
                        "unsupported_install_capability_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest package-install capability signature");
            }
            AppConfig configuration = BActivityThread.getAppConfig();
            if (configuration == null || configuration.packageName == null
                    || configuration.packageName.isEmpty()
                    || !configuration.packageName.equals(args[0])) {
                ServiceContractDiagnostics.record(
                        "PackageManager", method.getName(), "rejected",
                        "package_not_owned_by_current_guest");
                throw new SecurityException(
                        "Install capability query must target the current guest package");
            }
            if ((Integer) args[1] != NexBoxCore.getHostUserId()) {
                ServiceContractDiagnostics.record(
                        "PackageManager", method.getName(), "rejected",
                        "install_capability_user_mismatch");
                throw new SecurityException(
                        "Install capability query must use the host Android user");
            }
            VirtualUserQueries.current();
            return CLONE_INSTALLER_PACKAGE.equals(configuration.packageName);
        }
    }

    @ProxyMethod("getPackagesForUid")
    public static class GetPackagesForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int uid = (Integer) args[0];
            if (uid == NexBoxCore.getHostUid()) {
                args[0] = BActivityThread.getBUid();
                uid = (int) args[0];
            }
            String[] packagesForUid = NexBoxCore.getBPackageManager().getPackagesForUid(uid);
            Slog.dLazy(TAG, () -> args[0] + " , " + BActivityThread.getAppProcessName() + " GetPackagesForUid: " + Arrays.toString(packagesForUid));
            return packagesForUid;
        }
    }

    @ProxyMethod("getInstallerPackageName")
    public static class GetInstallerPackageName extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            return CLONE_INSTALLER_PACKAGE;
        }
    }

    @ProxyMethod("getSharedLibraries")
    public static class GetSharedLibraries extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            return ParceledListSliceCompat.create(method, new ArrayList<>());
        }
    }

    @ProxyMethod("getComponentEnabledSetting")
    public static class GetComponentEnabledSettingV2 extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            String packageName = componentName.getPackageName();
            ApplicationInfo applicationInfo = NexBoxCore.getBPackageManager().getApplicationInfo(packageName,0, BActivityThread.getUserId());





            if(applicationInfo != null){
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            throw new IllegalArgumentException();
        }
    }





    @ProxyMethods({"checkPermission", "checkUidPermission"})
    public static class CheckPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GuestPermissionChecks.invoke(PermissionCheckPolicy.Backend.PACKAGE, who, method, args);
        }
    }

    @ProxyMethod("shouldShowRequestPermissionRationale")
    public static class ShouldShowRequestPermissionRationale extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return invokeOriginal(who, method, args);
            }
            if (!LegacyPackagePermissionRationalePolicy.isSupportedSignature(method)) {
                ServiceContractDiagnostics.record(
                        "PackageManager", method.getName(), "rejected",
                        "unsupported_permission_rationale_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest permission rationale signature");
            }
            if (args == null || args.length != 3 || !(args[0] instanceof String)) {
                throw new UnsupportedOperationException("Invalid permission rationale query");
            }
            AppConfig configuration = NexBoxCore.getAppConfig();
            if (configuration == null) {
                throw new SecurityException("Permission rationale query is not bound to a guest");
            }
            VirtualUserQueries.current();
            if (!GuestPermissionChecks.isDeclared((String) args[0])) {
                return false;
            }
            Object[] hostArgs = LegacyPackagePermissionRationalePolicy.mapArguments(method, args,
                    configuration.packageName, NexBoxCore.getHostPkg(), configuration.userId,
                    NexBoxCore.getHostUserId());
            return invokeOriginal(who, method, hostArgs);
        }
    }

    @ProxyMethod("requestPermissions")
    public static class RequestPermissions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return invokeOriginal(who, method, args);
        }
    }

    @ProxyMethod("getDrawable")
    public static class DisableIconLoading extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            Slog.d(TAG, "Blocking icon loading to prevent resource errors");
            return null; 
        }
    }

    @ProxyMethod("setSplashScreenTheme")
    public static class SetSplashScreenTheme extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            
            String packageName = args.length > 0 ? (String) args[0] : "unknown";
            Slog.d(TAG, "SetSplashScreenTheme: Bypassing UID check for package: " + packageName);
            
            
            boolean isXiaomi = BuildCompat.isMIUI() || 
                              Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                              Build.BRAND.toLowerCase().contains("xiaomi") ||
                              Build.DISPLAY.toLowerCase().contains("hyperos");
                              
            if (isXiaomi) {
                Slog.d(TAG, "SetSplashScreenTheme: Detected Xiaomi/HyperOS, using enhanced bypass");
                
                return null;
            }
            
            
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetSplashScreenTheme: SecurityException caught, bypassing: " + e.getMessage(), e);
                return null;
            } catch (Exception e) {
                
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "SetSplashScreenTheme: SecurityException (wrapped) caught, bypassing: " + e.getCause().getMessage());
                    return null;
                }
                throw e; 
            }
        }
    }

    
    public static class XiaomiSecurityBypass extends MethodHook {
        private static final String[] XIAOMI_SECURITY_METHODS = {
            "setApplicationEnabledSetting",
            "setComponentEnabledSetting", 
            "setInstallLocation",
            "setInstallerPackageName",
            "setPackageStoppedState",
            "setSystemAppState",
            "setApplicationCategoryHint",
            "setApplicationHiddenSettingAsUser",
            "setBlockUninstallForUser",
            "setDefaultBrowserPackageNameAsUser",
            "setDistractingPackageRestrictionsAsUser",
            "setPackagesSuspendedAsUser",
            "setUpdateAvailable",
            "setRequiredForSystemUser",
            "setSystemAppHiddenUntilInstalled",
            "setHarmfulAppWarningEnabled",
            "setKeepUninstalledPackages",
            "verifyIntentFilter",
            "verifyPendingInstall",
            "extendVerificationTimeout",
            "setDefaultHomeActivity",
            "resetApplicationPreferences",
            "clearApplicationProfileData",
            "clearApplicationUserData",
            "deleteApplicationCacheFiles",
            "deleteApplicationCacheFilesAsUser",
            "freeStorageAndNotify",
            "freeStorage",
            "movePackage",
            "movePackageToSd",
            "movePrimaryStorage"
        };

        @Override
        public boolean isEnable() {
            
            return BuildCompat.isMIUI() || 
                   Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                   Build.BRAND.toLowerCase().contains("xiaomi") ||
                   Build.DISPLAY.toLowerCase().contains("hyperos");
        }

        @Override
        public String getMethodName() {
            return null; 
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();
            Slog.d(TAG, "XiaomiSecurityBypass: Intercepting " + methodName + " on Xiaomi/HyperOS");
            if (method.getReturnType() == void.class) return null;
            if (method.getReturnType() == boolean.class) return true;
            if (method.getReturnType() == int.class) return 0;
            return null;
        }
    }
}
