package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import black.android.app.BRIUiModeManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.Slog;

public class IUiModeManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IUiModeMgrProxy";
    private static final String SERVICE_NAME = "uimode";
    private final UiModeLocalCallbacks localCallbacks = new UiModeLocalCallbacks();

    public IUiModeManagerProxy() {
        super(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected Object getWho() {
        return BRIUiModeManagerStub.get().asInterface(BRServiceManager.get().getService(SERVICE_NAME));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(SERVICE_NAME);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && UiModeRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            rewriteLegacyArgs(method, args);
            return super.invoke(proxy, method, args);
        }
        UiModeGlobalStatePolicy.Decision globalStateDecision =
                UiModeGlobalStatePolicy.classify(method);
        if (globalStateDecision == UiModeGlobalStatePolicy.Decision.LOCAL_REGISTER) {
            rewriteArgs(method, args);
            localCallbacks.register((IInterface) args[0]);
            Slog.d(TAG, "method=addCallback stage=localRegistered state=fixed");
            return null;
        }
        if (globalStateDecision == UiModeGlobalStatePolicy.Decision.LOCAL_CLEANUP) {
            if ("removeCallback".equals(method.getName())) {
                rewriteArgs(method, args);
                localCallbacks.unregister((IInterface) args[0]);
            }
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "defaulted", "guest_uimode_callback_cleanup_local");
            return null;
        }
        if (globalStateDecision == UiModeGlobalStatePolicy.Decision.LOCAL_DEFAULT) {
            rewriteArgs(method, args);
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "defaulted", "guest_uimode_query_not_virtualized");
            return UiModeGlobalStatePolicy.localDefault(method);
        }
        if (globalStateDecision != UiModeGlobalStatePolicy.Decision.ALLOW) {
            String reason = globalStateDecision
                    == UiModeGlobalStatePolicy.Decision.REJECT_GLOBAL_STATE
                    ? "guest_uimode_state_not_virtualized"
                    : "unsupported_global_state_signature";
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "rejected", reason);
            throw new UnsupportedOperationException(
                    "Guest UiModeManager global state is not virtualized");
        }
        rewriteArgs(method, args);
        try {
            return super.invoke(proxy, method, args);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof SecurityException || cause instanceof IllegalArgumentException) {
                String msg = cause.getMessage();
                if (msg != null && (msg.contains("run as user 0")
                        || msg.contains("INTERACT_ACROSS_USERS")
                        || msg.contains("getForceInvertState")
                        || msg.contains("cannot query")
                        || msg.contains("callingPackage")
                        || msg.contains("does not belong to"))) {
                    Slog.w(TAG, "Bypassing UiMode enforcement for " + method.getName() + ": " + msg);
                    return safeReturnValue(method);
                }
            }
            throw cause;
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (UiModeRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "UiModeManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest UiModeManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private static void rewriteLegacyArgs(Method method, Object[] args) {
        MethodParameterUtils.replaceAllAppPkg(args);
        if (args == null || args.length == 0) {
            return;
        }
        String name = method != null ? method.getName() : "";
        if ("getForceInvertState".equals(name)
                || name.contains("ForUser")
                || name.contains("AsUser")
                || name.contains("NightMode")) {
            for (int index = 0; index < args.length; index++) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, index);
            }
        }
    }

    private static void rewriteArgs(Method method, Object[] args) {
        if (method == null) return;
        boolean callbackRegistration = "addCallback".equals(method.getName());
        boolean callbackRemoval = "removeCallback".equals(method.getName());
        boolean projectionRelease = "releaseProjection".equals(method.getName());
        if (!callbackRemoval && !projectionRelease) {
            requireCurrentGeneration(method);
        }

        if (args == null) {
            if (isPotentiallyUserScoped(method) && !isKnownNonUserSignature(method)) {
                rejectUnknownUserSignature(method);
            }
            if (hasStringArgument(method)) {
                rejectUnknownIdentitySignature(method);
            }
            return;
        }

        if (callbackRegistration || callbackRemoval) {
            requireLocalCallback(method, args);
        }

        int callerPackageIndex = callerPackageIndex(method);
        if (callerPackageIndex >= 0) {
            if (args.length != method.getParameterTypes().length
                    || callerPackageIndex >= args.length
                    || !(args[callerPackageIndex] instanceof String)) {
                rejectUnknownIdentitySignature(method);
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (guestPackage == null || guestPackage.isEmpty()
                    || !guestPackage.equals(args[callerPackageIndex])) {
                ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                        "rejected", "caller_package_mismatch");
                throw new SecurityException(
                        "UiModeManager caller package must match the current guest");
            }
            String hostPackage = NexBoxCore.getHostPkg();
            if (hostPackage == null || hostPackage.isEmpty()) {
                ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                        "rejected", "host_identity_unavailable");
                throw new SecurityException("UiModeManager host identity is unavailable");
            }
            args[callerPackageIndex] = hostPackage;
        } else if (hasStringArgument(method)
                && !isKnownTargetPackageSignature(method)) {
            rejectUnknownIdentitySignature(method);
        }

        int userIdIndex = userIdIndex(method);
        if (userIdIndex >= 0) {
            if (args.length != method.getParameterTypes().length
                    || userIdIndex >= args.length || !(args[userIdIndex] instanceof Integer)) {
                rejectUnknownUserSignature(method);
            }
            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId < 0) {
                ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                        "rejected", "host_user_unavailable");
                throw new SecurityException("UiModeManager host user is unavailable");
            }
            int requestedUserId = (Integer) args[userIdIndex];
            if (requestedUserId != 0 && requestedUserId != hostUserId) {
                ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                        "rejected", "user_not_owned_by_host_process");
                throw new SecurityException(
                        "UiModeManager user must be the current host Android user");
            }
            if (requestedUserId == 0 && hostUserId != 0) {
                args[userIdIndex] = hostUserId;
            }
            return;
        }
        if (isPotentiallyUserScoped(method) && !isKnownNonUserSignature(method)) {
            rejectUnknownUserSignature(method);
        }
    }

    private static void requireCurrentGeneration(Method method) {
        try {
            if (VirtualUserQueries.current() == null) {
                throw new SecurityException("Current guest user is unavailable");
            }
        } catch (Exception failure) {
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "rejected", "guest_generation_unavailable");
            throw new SecurityException("UiModeManager guest generation is unavailable");
        }
    }

    private static void requireLocalCallback(Method method, Object[] args) {
        final String descriptor = "android.app.IUiModeManagerCallback";
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (args == null || args.length != parameterTypes.length || args.length == 0
                || !descriptor.equals(parameterTypes[0].getName())
                || !(args[0] instanceof IInterface)) {
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "rejected", "unsupported_callback_signature");
            throw new UnsupportedOperationException("Unsupported UiModeManager callback signature");
        }
        IInterface callback = (IInterface) args[0];
        try {
            UiModeLocalCallbacks.requireLocal(callback);
        } catch (SecurityException failure) {
            ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                    "rejected", "callback_not_local");
            throw failure;
        }
    }

    private static int callerPackageIndex(Method method) {
        String name = method.getName();
        if ("enableCarMode".equals(name)
                && matchesSignature(method, "void", "int", "int", "java.lang.String")) {
            return 2;
        }
        if ("disableCarModeByCallingPackage".equals(name)
                && matchesSignature(method, "void", "int", "java.lang.String")) {
            return 1;
        }
        if ("requestProjection".equals(name)
                && matchesSignature(method, "boolean", "android.os.IBinder", "int",
                        "java.lang.String")) {
            return 2;
        }
        if ("releaseProjection".equals(name)
                && matchesSignature(method, "boolean", "int", "java.lang.String")) {
            return 1;
        }
        return -1;
    }

    private static boolean hasStringArgument(Method method) {
        for (Class<?> parameterType : method.getParameterTypes()) {
            if (parameterType == String.class) return true;
        }
        return false;
    }

    private static boolean isKnownTargetPackageSignature(Method method) {
        String name = method.getName();
        return ("getForceInvertOverrideState".equals(name)
                    && matchesSignature(method, "int", "int", "java.lang.String"))
                || ("setForceInvertOverrideState".equals(name)
                    && matchesSignature(method, "boolean", "int", "java.lang.String", "int"));
    }

    private static int userIdIndex(Method method) {
        String callback = "android.app.IUiModeManagerCallback";
        String name = method.getName();
        if (("addCallback".equals(name) || "removeCallback".equals(name))
                && matchesSignature(method, "void", callback, "int")) {
            return 1;
        }
        switch (name) {
            case "getForceInvertState":
                return matchesSignature(method, "int", "int") ? 0 : -1;
            case "getContrast":
                return matchesSignature(method, "float", "int") ? 0 : -1;
            case "getAllForceInvertAlwaysDisableApps":
                return matchesSignature(method, "java.util.List", "int") ? 0 : -1;
            case "getForceInvertOverrideState":
                return matchesSignature(method, "int", "int", "java.lang.String") ? 0 : -1;
            case "setForceInvertOverrideState":
                return matchesSignature(method, "boolean", "int", "java.lang.String", "int")
                        ? 0 : -1;
            default:
                return -1;
        }
    }

    private static boolean isPotentiallyUserScoped(Method method) {
        String name = method.getName();
        return name.contains("NightMode") || name.contains("ForUser") || name.contains("AsUser")
                || "addCallback".equals(name) || "removeCallback".equals(name)
                || name.contains("ForceInvert") || name.contains("Contrast");
    }

    private static boolean isKnownNonUserSignature(Method method) {
        String name = method.getName();
        switch (name) {
            case "addCallback":
            case "removeCallback":
                return matchesSignature(method, "void", "android.app.IUiModeManagerCallback");
            case "getNightMode":
                return matchesSignature(method, "int")
                        || matchesSignature(method, "int", "int");
            case "setNightMode":
            case "setApplicationNightMode":
            case "setNightModeCustomType":
                return matchesSignature(method, "void", "int");
            case "getNightModeCustomType":
                return matchesSignature(method, "int");
            case "isNightModeLocked":
                return matchesSignature(method, "boolean");
            case "getForceInvertState":
                return matchesSignature(method, "int");
            case "getContrast":
                return matchesSignature(method, "float");
            case "setNightModeActivatedForCustomMode":
                return matchesSignature(method, "boolean", "int", "boolean");
            case "setNightModeActivated":
                return matchesSignature(method, "boolean", "boolean");
            case "getCustomNightModeStart":
            case "getCustomNightModeEnd":
                return matchesSignature(method, "long");
            case "setCustomNightModeStart":
            case "setCustomNightModeEnd":
                return matchesSignature(method, "void", "long");
            default:
                return false;
        }
    }

    private static boolean matchesSignature(Method method, String returnType,
            String... parameterTypes) {
        if (!returnType.equals(method.getReturnType().getName())) return false;
        Class<?>[] actual = method.getParameterTypes();
        if (actual.length != parameterTypes.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!parameterTypes[index].equals(actual[index].getName())) return false;
        }
        return true;
    }

    private static void rejectUnknownUserSignature(Method method) {
        ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                "rejected", "unsupported_user_signature");
        throw new UnsupportedOperationException("Unsupported guest UiModeManager signature");
    }

    private static void rejectUnknownIdentitySignature(Method method) {
        ServiceContractDiagnostics.record("UiModeManager", method.getName(),
                "rejected", "unsupported_identity_signature");
        throw new UnsupportedOperationException("Unsupported guest UiModeManager identity signature");
    }

    private static Object safeReturnValue(Method method) {
        Class<?> rt = method.getReturnType();
        if (rt == null || rt == Void.TYPE) {
            return null;
        }
        if (rt == Boolean.TYPE) {
            return false;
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
        return null;
    }

    @ProxyMethod("getForceInvertState")
    public static class getForceInvertState extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            // Returning disabled avoids cross-user enforcement crash on Android 16 work profile.
            return 0;
        }
    }
}
