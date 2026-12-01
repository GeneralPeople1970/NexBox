package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.Collections;

import black.android.app.role.BRIRoleManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.Slog;

public class IRoleManagerProxy extends BinderInvocationStub {
    public IRoleManagerProxy() {
        super(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIRoleManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ROLE_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("isRoleHeld")
    public static class IsRoleHeld extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return false;
        }
    }

    @ProxyMethod("isRoleAvailableAsUser")
    public static class IsRoleAvailableAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Class<?>[] types = method.getParameterTypes();
            if (method.getReturnType() != boolean.class || types.length != 2
                    || types[0] != String.class || types[1] != int.class
                    || args == null || args.length != 2 || !(args[0] instanceof String)
                    || !(args[1] instanceof Integer)) {
                ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                        "unsupported_user_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest RoleManager availability signature");
            }
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                        "guest_generation_unavailable");
                throw new SecurityException("RoleManager guest generation is unavailable");
            }
            int hostUserId = NexBoxCore.getHostUserId();
            int requestedUserId = (Integer) args[1];
            if (hostUserId < 0 || (requestedUserId != 0 && requestedUserId != hostUserId)) {
                ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                        "user_not_owned_by_host_process");
                throw new SecurityException(
                        "RoleManager user must be the current host Android user");
            }
            Object[] mapped = args.clone();
            if (requestedUserId == 0 && hostUserId != 0) mapped[1] = hostUserId;
            return method.invoke(who, mapped);
        }
    }

    @ProxyMethod("isRoleHeldAsUser")
    public static class IsRoleHeldAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return false;
        }
    }

    @ProxyMethod("getRoleHoldersAsUser")
    public static class GetRoleHoldersAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return Collections.emptyList();
        }
    }

    @ProxyMethod("getRoleHolders")
    public static class GetRoleHolders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return Collections.emptyList();
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && RoleManagerRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (!NexBoxCore.get().isGuestProcess()) {
            return super.invoke(proxy, method, args);
        }
        RoleManagerMutationPolicy.Decision mutationDecision =
                RoleManagerMutationPolicy.classify(method.getDeclaringClass().getName(),
                        method.getName(), method.getReturnType().getName(),
                        getParameterTypeNames(method));
        if (mutationDecision == RoleManagerMutationPolicy.Decision.LOCAL_NULL) {
            ServiceContractDiagnostics.record("RoleManager", method.getName(), "defaulted",
                    "guest_role_holder_backend_unavailable");
            return null;
        }
        if (mutationDecision == RoleManagerMutationPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                    RoleManagerMutationPolicy.isRoleMutationName(method.getName())
                            ? "unsupported_role_mutation_signature"
                            : "unsupported_role_holder_read_signature");
            throw new UnsupportedOperationException("Unsupported guest RoleManager signature");
        }
        if (mutationDecision == RoleManagerMutationPolicy.Decision.REJECT_MUTATION) {
            if (!RoleManagerMutationPolicy.hasArguments(method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                        "malformed_role_mutation_arguments");
                throw new IllegalArgumentException("Invalid guest RoleManager mutation request");
            }
            ServiceContractDiagnostics.record("RoleManager", method.getName(), "rejected",
                    "guest_role_holder_backend_unavailable");
            sendMutationFailureResult(method, args[args.length - 1]);
            return null;
        }
        try {
            if (!"isRoleAvailableAsUser".equals(method.getName())) {
                MethodParameterUtils.replaceSequenceAppPkg(args, 1);
                MethodParameterUtils.replaceLastUid(args);
            }
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            Slog.w(TAG, "RoleManager invoke: SecurityException in " + method.getName() + ", returning sandbox-safe default", e);
            return getDefaultReturnValue(method);
        }
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (RoleManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "RoleManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest RoleManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private Object getDefaultReturnValue(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class || returnType == Boolean.class) {
            return false;
        }
        if (returnType == int.class || returnType == Integer.class) {
            return 0;
        }
        if (returnType == long.class || returnType == Long.class) {
            return 0L;
        }
        if (returnType.isAssignableFrom(Collections.emptyList().getClass())
                || java.util.List.class.isAssignableFrom(returnType)) {
            return Collections.emptyList();
        }
        return null;
    }

    private static String[] getParameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }

    private static void sendMutationFailureResult(Method operation, Object callback) throws Throwable {
        Class<?>[] parameterTypes = operation.getParameterTypes();
        if (parameterTypes.length == 0 || callback == null) {
            throw new IllegalArgumentException("RoleManager callback is unavailable");
        }
        Class<?> callbackType = parameterTypes[parameterTypes.length - 1];
        if (!"android.os.RemoteCallback".equals(callbackType.getName())
                || !callbackType.isInstance(callback)) {
            throw new IllegalArgumentException("Unsupported RoleManager callback type");
        }
        Method method;
        try {
            method = callbackType.getDeclaredMethod("sendResult", android.os.Bundle.class);
        } catch (NoSuchMethodException missing) {
            method = org.lsposed.hiddenapibypass.HiddenApiBypass.getDeclaredMethod(
                    callbackType, "sendResult", android.os.Bundle.class);
        }
        if (method == null || method.getReturnType() != void.class
                || method.getParameterTypes().length != 1
                || method.getParameterTypes()[0] != android.os.Bundle.class) {
            throw new IllegalStateException("Unsupported RoleManager callback contract");
        }
        boolean useHiddenApi = false;
        try {
            method.setAccessible(true);
        } catch (RuntimeException accessDenied) {
            useHiddenApi = true;
        }
        if (!useHiddenApi) {
            try {
                method.invoke(callback, new Object[]{null});
                return;
            } catch (IllegalAccessException accessDenied) {
                useHiddenApi = true;
            } catch (java.lang.reflect.InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                if (cause != null) throw cause;
                throw failure;
            }
        }
        if (useHiddenApi) {
            org.lsposed.hiddenapibypass.HiddenApiBypass.invoke(
                    callbackType, callback, "sendResult", new Object[]{null});
        }
    }
}
