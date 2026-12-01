package com.nexbox.core.fake.service;

import android.app.AppOpsManager;
import android.app.SyncNotedAppOp;
import android.content.Context;
import android.os.Parcel;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.app.BRAppOpsManager;
import black.android.os.BRServiceManager;
import black.com.android.internal.app.BRIAppOpsServiceStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.pm.IBPackageManagerService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;



import com.nexbox.core.utils.Slog;


public class IAppOpsManagerProxy extends BinderInvocationStub {
    private static final String APP_OPS_SERVICE = "com.android.internal.app.IAppOpsService";

    static final class Operation {
        final int codeIndex;
        final int uidIndex;
        final int packageIndex;
        final int attributionIndex;
        final boolean finish;

        Operation(int codeIndex, int uidIndex, int packageIndex, int attributionIndex, boolean finish) {
            this.codeIndex = codeIndex;
            this.uidIndex = uidIndex;
            this.packageIndex = packageIndex;
            this.attributionIndex = attributionIndex;
            this.finish = finish;
        }
    }

    public IAppOpsManagerProxy() {
        super(BRServiceManager.get().getService(Context.APP_OPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder call = BRServiceManager.get().getService(Context.APP_OPS_SERVICE);
        return BRIAppOpsServiceStub.get().asInterface(call);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        if (BRAppOpsManager.get(null)._check_mService() != null) {
            AppOpsManager appOpsManager = (AppOpsManager) NexBoxCore.getContext().getSystemService(Context.APP_OPS_SERVICE);
            try {
                BRAppOpsManager.get(appOpsManager)._set_mService(getProxyInvocation());
            } catch (Exception e) {
                Slog.e("IAppOpsManagerProxy", "Container operation failed", e);
            }
        }
        replaceSystemService(Context.APP_OPS_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            return invokeOriginal(args == null ? null : args.clone(), method);
        }
        if (NexBoxCore.get().isGuestProcess()
                && GuestPermissionAccess.isCheckingHostPermission()) {
            return invokeOriginal(args == null ? null : args.clone(), method);
        }
        if ("asBinder".equals(method.getName()) && NexBoxCore.get().isGuestProcess()) {
            return this;
        }
        Object[] mapped = args == null ? null : args.clone();
        String name = method.getName();
        if (!NexBoxCore.get().isGuestProcess()) {
            return invokeNonGuestCall(method, mapped, name);
        }
        if ("checkPackage".equals(name)) return checkGuestPackage(method, args);
        AppOpsUnvirtualizedCallPolicy.Kind kind = AppOpsUnvirtualizedCallPolicy.classify(method);
        if (kind != AppOpsUnvirtualizedCallPolicy.Kind.NONE) {
            return handleUnvirtualizedCall(kind, method, args);
        }
        if (AppOpsWatcherPolicy.isRegistration(name)) {
            ServiceContractDiagnostics.record("AppOps", name, "unsupported",
                    "shared_uid_callback_scope_unavailable");
            throw new UnsupportedOperationException("Guest AppOps watcher registration is unavailable");
        }
        if (AppOpsWatcherPolicy.isRemoval(name)) {
            if (!AppOpsWatcherPolicy.isSupportedRemoval(method)) {
                ServiceContractDiagnostics.record("AppOps", name, "unsupported", "unknown_stop_signature");
                throw new UnsupportedOperationException("Unsupported guest AppOps watcher removal signature");
            }
            ServiceContractDiagnostics.record("AppOps", name, "handled", "guest_watcher_not_registered");
            return null;
        }
        if (name.startsWith("isOperationActive")) {
            String reason = isOperationActiveSignature(method)
                    ? "virtual_state_unavailable" : "unknown_signature";
            ServiceContractDiagnostics.record("AppOps", name, "unsupported", reason);
            throw new UnsupportedOperationException("Guest AppOps active-state query is unavailable");
        }
        Operation operation = operation(method);
        if (operation == null) {
            if (isOperationMethod(name)) {
                ServiceContractDiagnostics.record("AppOps", name, "unsupported", "unknown_signature");
                throw new UnsupportedOperationException("Unsupported guest AppOps operation signature");
            }
            return handleUnclassifiedGuestMethod(method, args);
        }
        AppConfig configuration = BActivityThread.getAppConfig();
        if (configuration == null || configuration.packageName == null || configuration.packageName.isEmpty()
                || configuration.userId < 0 || configuration.userGeneration <= 0 || configuration.buid <= 0
                || NexBoxCore.getHostPkg() == null || NexBoxCore.getHostPkg().isEmpty()
                || NexBoxCore.getHostUid() <= 0 || args == null
                || configuration.token == null || !configuration.token.isBinderAlive()
                || args.length != method.getParameterTypes().length
                || !(args[operation.codeIndex] instanceof Integer)
                || !(args[operation.uidIndex] instanceof Integer)
                || !(args[operation.packageIndex] instanceof String)
                || operation.finish && !(args[0] instanceof IBinder)
                || isStartOperation(method)
                        && (!(args[0] instanceof IBinder)
                        || !((IBinder) args[0]).isBinderAlive())) {
            if (args != null && args.length > 0 && args[0] instanceof IBinder
                    && !((IBinder) args[0]).isBinderAlive()
                    && (operation.finish || isStartOperation(method))) {
                AppOpsActiveOperationRegistry.removeClientToken(args[0]);
            }
            return rejectGuestOperation(method, "guest_identity_unavailable");
        }
        if (!configuration.packageName.equals(args[operation.packageIndex])) {
            return rejectGuestOperation(method, "owner_package_mismatch");
        }

        int requestedUid = (Integer) args[operation.uidIndex];
        int guestFullUid = BUserHandle.getUid(configuration.userId, BUserHandle.getAppId(configuration.buid));
        if (requestedUid != configuration.buid && requestedUid != guestFullUid
                && requestedUid != NexBoxCore.getHostUid()) {
            return rejectGuestOperation(method, "owner_uid_mismatch");
        }
        if (isStartOperation(method) || operation.finish) {
            if (!isCurrentGuestOwner(configuration)) {
                return rejectGuestOperation(method, "owner_generation_unavailable");
            }
        } else {
            try {
                VirtualUserQueries.current();
            } catch (RuntimeException | android.os.RemoteException expired) {
                return rejectGuestOperation(method, "owner_generation_unavailable");
            }
        }
        if (!operation.finish) {
            String permission;
            try {
                permission = PermissionAttributionTransport.permissionForOp((Integer) args[operation.codeIndex]);
            } catch (Throwable unavailable) {
                return rejectGuestOperation(method, "permission_mapping_unavailable");
            }
            if (permission != null) {
                boolean declared;
                try {
                    declared = GuestPermissionChecks.isDeclared(permission);
                } catch (RuntimeException | android.os.RemoteException unavailable) {
                    ServiceContractDiagnostics.record("AppOps", name, "rejected", "guest_manifest_unavailable");
                    return denied(method, permission);
                }
                if (!declared) {
                    ServiceContractDiagnostics.record("AppOps", name, "rejected", "guest_permission_not_declared");
                    return denied(method, permission);
                }
            }
        }
        if (operation.finish) {
            AppOpsActiveOperationRegistry.removeClientToken(args[0]);
        }
        return rejectUnvirtualizedGuestOperation(method, args, operation);
    }

    private Object invokeNonGuestCall(Method method, Object[] mapped, String name)
            throws Throwable {
        if ("checkPackage".equals(name) && mapped != null && mapped.length == 2
                && mapped[0] instanceof Integer && mapped[1] instanceof String
                && (Integer) mapped[0] != NexBoxCore.getHostUid()) {
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) {
                throw new IllegalStateException("Virtual package service unavailable");
            }
            android.content.pm.PackageInfo info = packages.getPackageInfo((String) mapped[1], 0,
                    BActivityThread.getUserId());
            return info != null && info.applicationInfo != null
                    && info.applicationInfo.uid == (Integer) mapped[0]
                    ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_ERRORED;
        }

        int uidIndex = -1;
        int packageIndex = -1;
        int attributionIndex = -1;
        switch (name) {
            case "checkPackage":
                uidIndex = 0;
                packageIndex = 1;
                break;
            case "checkOperation":
            case "checkOperationRaw":
            case "checkOperationForDevice":
            case "checkOperationRawForDevice":
            case "noteOperation":
            case "noteOperationForDevice":
                uidIndex = 1;
                packageIndex = 2;
                attributionIndex = 3;
                break;
            case "startOperation":
            case "startOperationForDevice":
            case "finishOperation":
            case "finishOperationForDevice":
                uidIndex = 2;
                packageIndex = 3;
                attributionIndex = 4;
                break;
            default:
                break;
        }
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (mapped != null && mapped.length == parameterTypes.length && uidIndex >= 0
                && packageIndex < parameterTypes.length
                && parameterTypes[uidIndex] == int.class
                && parameterTypes[packageIndex] == String.class
                && mapped[uidIndex] instanceof Integer) {
            String guestPackage = BActivityThread.getAppPackageName();
            String hostPackage = NexBoxCore.getHostPkg();
            int uid = (Integer) mapped[uidIndex];
            if (guestPackage != null && !guestPackage.isEmpty()
                    && (guestPackage.equals(mapped[packageIndex])
                    || hostPackage.equals(mapped[packageIndex]))
                    && (uid == BActivityThread.getBUid()
                    || uid == NexBoxCore.getHostUid())) {
                mapped[uidIndex] = NexBoxCore.getHostUid();
                mapped[packageIndex] = hostPackage;
                if (attributionIndex >= 0 && attributionIndex < parameterTypes.length
                        && parameterTypes[attributionIndex] == String.class) {
                    mapped[attributionIndex] = null;
                }
            }
        }
        return invokeOriginal(mapped, method);
    }

    private static Object rejectUnvirtualizedGuestOperation(Method method, Object[] args,
            Operation operation) {
        String name = method.getName();
        if (operation.finish) {
            ServiceContractDiagnostics.record("AppOps", name, "handled",
                    "guest_operation_backend_unavailable_local_cleanup");
            return null;
        }
        if (method.getReturnType() == int.class) {
            ServiceContractDiagnostics.record("AppOps", name, "defaulted",
                    "guest_operation_backend_unavailable");
            return AppOpsManager.MODE_IGNORED;
        }
        if (SyncNotedAppOp.class.isAssignableFrom(method.getReturnType())) {
            int operationCode = (Integer) args[operation.codeIndex];
            String attributionTag = operation.attributionIndex >= 0
                    && args[operation.attributionIndex] instanceof String
                    ? (String) args[operation.attributionIndex] : null;
            try {
                ServiceContractDiagnostics.record("AppOps", name, "defaulted",
                        "guest_operation_backend_unavailable");
                return new SyncNotedAppOp(operationCode, attributionTag);
            } catch (IllegalArgumentException invalidOperation) {
                ServiceContractDiagnostics.record("AppOps", name, "rejected",
                        "invalid_operation_code");
                throw new SecurityException("Unsupported guest AppOps operation");
            }
        }
        ServiceContractDiagnostics.record("AppOps", name, "unsupported",
                "unsupported_operation_return_type");
        throw new UnsupportedOperationException("Unsupported guest AppOps operation result");
    }

    private static boolean isStartOperation(Method method) {
        return "startOperation".equals(method.getName())
                || "startOperationForDevice".equals(method.getName());
    }

    private static boolean isCurrentGuestOwner(AppConfig configuration) {
        if (configuration == null || configuration.token == null
                || !configuration.token.isBinderAlive()) {
            return false;
        }
        try {
            com.nexbox.core.core.system.am.IBActivityManagerService service =
                    BActivityManager.get().getService();
            if (service == null) return false;
            AppConfig live = service.resolveProviderCaller(Process.myPid(), configuration.token);
            return live != null && configuration.packageName.equals(live.packageName)
                    && configuration.processName.equals(live.processName)
                    && configuration.uid == live.uid && configuration.buid == live.buid
                    && configuration.userId == live.userId
                    && configuration.userGeneration == live.userGeneration
                    && configuration.token.equals(live.token);
        } catch (RuntimeException | android.os.RemoteException expired) {
            return false;
        }
    }

    private static int deviceId(Method method, Object[] args) {
        int index = "startOperationForDevice".equals(method.getName())
                || "finishOperationForDevice".equals(method.getName()) ? 5 : -1;
        return index >= 0 && args != null && index < args.length && args[index] instanceof Integer
                ? (Integer) args[index] : -1;
    }

    private Object handleUnclassifiedGuestMethod(Method method, Object[] args) throws Throwable {
        AppOpsGuestMethodPolicy.Kind kind = AppOpsGuestMethodPolicy.classify(method);
        switch (kind) {
            case SHOULD_COLLECT_NOTES:
                return Boolean.FALSE;
            case PROXY_QUERY:
                return Boolean.FALSE;
            case VALIDATION_NOOP:
                return null;
            case SERVICE_METADATA:
                return invokeOriginal(args == null ? null : args.clone(), method);
            default:
                String name = method.getName();
                String reason = isAppOpsMutationMethod(name)
                        ? "guest_state_mutation_backend_unavailable"
                        : isAppOpsStateQueryMethod(name)
                        ? "guest_state_query_backend_unavailable"
                        : "guest_method_backend_unavailable";
                ServiceContractDiagnostics.record("AppOps", name, "unsupported", reason);
                throw new UnsupportedOperationException(
                        "Guest AppOps API has no virtual backend");
        }
    }

    private static boolean isAppOpsMutationMethod(String name) {
        return name.startsWith("set") || name.startsWith("reset")
                || name.startsWith("remove") || name.startsWith("clear")
                || name.startsWith("add") || name.startsWith("offset")
                || name.startsWith("reboot") || name.startsWith("reload");
    }

    private static boolean isAppOpsStateQueryMethod(String name) {
        return name.startsWith("get") || name.startsWith("query")
                || name.startsWith("is") || name.startsWith("has");
    }

    private int checkGuestPackage(Method method, Object[] args) throws Throwable {
        if (!GuestAppOpsPackageCheckPolicy.isSupportedDescriptor(
                method.getDeclaringClass().getName(), method.getName(),
                method.getReturnType().getName(), getParameterTypeNames(method))) {
            ServiceContractDiagnostics.record("AppOps", method.getName(), "rejected",
                    "unsupported_check_package_signature");
            throw new UnsupportedOperationException("Unsupported guest AppOps checkPackage signature");
        }
        if (args == null || args.length != 2 || !(args[0] instanceof Integer)
                || !(args[1] instanceof String) || ((String) args[1]).isEmpty()) {
            ServiceContractDiagnostics.record("AppOps", method.getName(), "rejected",
                    "malformed_check_package_arguments");
            return AppOpsManager.MODE_ERRORED;
        }

        int requestedUid = (Integer) args[0];
        String packageName = (String) args[1];
        AppConfig configuration = BActivityThread.getAppConfig();
        int hostUid = NexBoxCore.getHostUid();
        if (configuration == null || configuration.packageName == null
                || configuration.packageName.isEmpty() || configuration.userId < 0
                || configuration.userGeneration <= 0 || configuration.buid <= 0
                || configuration.uid != hostUid || hostUid <= 0) {
            return rejectGuestPackageCheck("guest_identity_unavailable");
        }
        if (requestedUid != hostUid) {
            return rejectGuestPackageCheck("guest_uid_not_host_alias");
        }
        if (NexBoxCore.getHostPkg() == null
                || NexBoxCore.getHostPkg().equals(packageName)) {
            return rejectGuestPackageCheck("host_package_namespace_unavailable");
        }

        try {
            BUserInfo user = VirtualUserQueries.current();
            if (user.id != configuration.userId || user.createTime != configuration.userGeneration) {
                return rejectGuestPackageCheck("guest_generation_stale");
            }
            IBPackageManagerService packages = NexBoxCore.getBPackageManager().getService();
            if (packages == null) {
                return rejectGuestPackageCheck("virtual_package_manager_unavailable");
            }
            boolean installed = packages.isInstalled(packageName, configuration.userId);
            android.content.pm.PackageInfo info = installed
                    ? packages.getPackageInfo(packageName, 0, configuration.userId) : null;
            if (info == null || !packageName.equals(info.packageName)
                    || info.applicationInfo == null
                    || !packageName.equals(info.applicationInfo.packageName)) {
                return rejectGuestPackageCheck("virtual_package_not_installed");
            }
            int packageUid = info.applicationInfo.uid;
            int packageAppId = BUserHandle.getAppId(packageUid);
            int expectedVirtualUid = BUserHandle.getUid(configuration.userId, packageAppId);
            boolean packageUidMatchesCurrentUser = BUserHandle.isApp(packageAppId)
                    && GuestAppOpsPackageCheckPolicy.packageUidMatchesVirtualUser(
                            packageUid, packageAppId, expectedVirtualUid);
            boolean allowed = GuestAppOpsPackageCheckPolicy.isAllowedHostUidAlias(
                    requestedUid, hostUid, installed, packageUidMatchesCurrentUser);
            BUserInfo currentUser = VirtualUserQueries.current();
            if (currentUser.createTime != user.createTime) {
                return rejectGuestPackageCheck("guest_generation_stale");
            }
            if (!allowed) {
                return rejectGuestPackageCheck("virtual_package_uid_mismatch");
            }
            return AppOpsManager.MODE_ALLOWED;
        } catch (android.os.RemoteException | RuntimeException unavailable) {
            return rejectGuestPackageCheck("virtual_package_query_unavailable");
        }
    }

    private static int rejectGuestPackageCheck(String reason) {
        ServiceContractDiagnostics.record("AppOps", "checkPackage", "rejected", reason);
        return AppOpsManager.MODE_ERRORED;
    }

    private static String[] getParameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }

    private Object handleUnvirtualizedCall(AppOpsUnvirtualizedCallPolicy.Kind kind, Method method,
            Object[] args) {
        String name = method.getName();
        if (kind == AppOpsUnvirtualizedCallPolicy.Kind.BATCH_NOTE) {
            ServiceContractDiagnostics.record("AppOps", name, "handled",
                    "guest_batch_note_backend_unavailable");
            return null;
        }
        if (kind == AppOpsUnvirtualizedCallPolicy.Kind.PROXY_NOTE
                || kind == AppOpsUnvirtualizedCallPolicy.Kind.PROXY_START) {
            int opIndex = kind == AppOpsUnvirtualizedCallPolicy.Kind.PROXY_NOTE ? 0 : 1;
            if (args == null || args.length != method.getParameterTypes().length
                    || !(args[opIndex] instanceof Integer)) {
                ServiceContractDiagnostics.record("AppOps", name, "rejected",
                        "guest_proxy_op_identity_unavailable");
                throw new SecurityException("Guest AppOps proxy operation is unavailable");
            }
            try {
                SyncNotedAppOp denied = new SyncNotedAppOp((Integer) args[opIndex], null);
                ServiceContractDiagnostics.record("AppOps", name, "rejected",
                        "guest_proxy_op_backend_unavailable");
                return denied;
            } catch (IllegalArgumentException invalidOperation) {
                ServiceContractDiagnostics.record("AppOps", name, "rejected",
                        "guest_proxy_op_identity_unavailable");
                throw new SecurityException("Guest AppOps proxy operation is unavailable");
            }
        }
        if (kind == AppOpsUnvirtualizedCallPolicy.Kind.PROXY_FINISH) {
            ServiceContractDiagnostics.record("AppOps", name, "handled",
                    "guest_proxy_operation_not_started");
            return null;
        }
        ServiceContractDiagnostics.record("AppOps", name, "unsupported",
                "unknown_unvirtualized_signature");
        throw new UnsupportedOperationException("Unsupported guest AppOps proxy operation");
    }

    static Operation operation(Method method) {
        return operation(method.getDeclaringClass().getName(), method);
    }

    static Operation operation(String declaringClass, Method method) {
        if (!APP_OPS_SERVICE.equals(declaringClass)) return null;
        String name = method.getName();
        if ("checkOperation".equals(name)
                && signature(method, int.class, int.class, int.class, String.class)) {
            return new Operation(0, 1, 2, -1, false);
        }
        if ("checkAudioOperation".equals(name)
                && signature(method, int.class, int.class, int.class, int.class, String.class)) {
            return new Operation(0, 2, 3, -1, false);
        }
        if ("checkOperationRaw".equals(name)
                && signature(method, int.class, int.class, int.class, String.class, String.class)) {
            return new Operation(0, 1, 2, 3, false);
        }
        if ("checkOperationForDevice".equals(name)) {
            if (signature(method, int.class, int.class, int.class, String.class, int.class)) {
                return new Operation(0, 1, 2, -1, false);
            }
            if (signature(method, int.class, int.class, int.class, String.class, String.class, int.class)) {
                return new Operation(0, 1, 2, 3, false);
            }
        }
        if ("checkOperationRawForDevice".equals(name)
                && signature(method, int.class, int.class, int.class, String.class, String.class, int.class)) {
            return new Operation(0, 1, 2, 3, false);
        }
        if ("noteOperation".equals(name)
                && signature(method, "android.app.SyncNotedAppOp", int.class, int.class, String.class,
                String.class, boolean.class, String.class, boolean.class)) {
            return new Operation(0, 1, 2, 3, false);
        }
        if ("noteOperationForDevice".equals(name)
                && signature(method, "android.app.SyncNotedAppOp", int.class, int.class, String.class,
                String.class, int.class, boolean.class, String.class, boolean.class)) {
            return new Operation(0, 1, 2, 3, false);
        }
        if ("startOperation".equals(name)
                && signature(method, "android.app.SyncNotedAppOp", IBinder.class, int.class, int.class,
                String.class, String.class, boolean.class, boolean.class, String.class, boolean.class,
                int.class, int.class)) {
            return new Operation(1, 2, 3, 4, false);
        }
        if ("startOperationForDevice".equals(name)
                && signature(method, "android.app.SyncNotedAppOp", IBinder.class, int.class, int.class,
                String.class, String.class, int.class, boolean.class, boolean.class, String.class,
                boolean.class, int.class, int.class)) {
            return new Operation(1, 2, 3, 4, false);
        }
        if ("finishOperation".equals(name)
                && signature(method, void.class, IBinder.class, int.class, int.class, String.class, String.class)) {
            return new Operation(1, 2, 3, 4, true);
        }
        if ("finishOperationForDevice".equals(name)
                && signature(method, void.class, IBinder.class, int.class, int.class, String.class,
                String.class, int.class)) {
            return new Operation(1, 2, 3, 4, true);
        }
        return null;
    }

    private static boolean signature(Method method, Class<?> result, Class<?>... parameters) {
        return result.equals(method.getReturnType()) && java.util.Arrays.equals(method.getParameterTypes(), parameters);
    }

    private static boolean signature(Method method, String result, Class<?>... parameters) {
        return result.equals(method.getReturnType().getName())
                && java.util.Arrays.equals(method.getParameterTypes(), parameters);
    }

    static boolean isOperationActiveSignature(Method method) {
        return "isOperationActive".equals(method.getName())
                && signature(method, boolean.class, int.class, int.class, String.class);
    }

    static boolean isOperationMethod(String name) {
        return !"noteOperationsInBatch".equals(name)
                && (name.startsWith("checkOperation") || name.startsWith("checkAudioOperation")
                || name.startsWith("noteOperation")
                || name.startsWith("startOperation") || name.startsWith("finishOperation")
                || name.startsWith("isOperationActive"));
    }

    private static Object rejectGuestOperation(Method method, String reason) {
        ServiceContractDiagnostics.record("AppOps", method.getName(), "rejected", reason);
        throw new SecurityException("Guest AppOps operation cannot be safely attributed");
    }

    private static Object denied(Method method, String permission) {
        if (method.getReturnType() == int.class) return AppOpsManager.MODE_ERRORED;
        throw new SecurityException("The guest has not declared the permission for this app op: " + permission);
    }

    private Object invokeOriginal(Object[] args, Method method) throws Throwable {
        try {
            return method.invoke(getBase(), args);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (AppOpsRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record("AppOps", "transact", "rejected",
                    "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest AppOps transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
