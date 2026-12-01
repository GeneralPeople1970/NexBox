package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Read-only absence of supervision for a full virtual user; no host policy or credentials. */
public final class ISupervisionManagerProxy extends BinderInvocationStub {
    private static final String SERVICE = "supervision";
    private volatile Object mPoliciesCache;

    public ISupervisionManagerProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(SERVICE, "android.app.supervision.ISupervisionManager");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        Object manager = NexBoxCore.getContext().getSystemService(SERVICE);
        if (manager != null) {
            try {
                FrameworkMemberAccess.Member.SUPERVISION_MANAGER_SERVICE.write(manager, proxy);
                if (FrameworkMemberAccess.Member.SUPERVISION_MANAGER_SERVICE.read(manager) != proxy)
                    throw new IllegalStateException("Supervision manager cache read-back failed");
                replacePoliciesCache(manager, proxy);
            }
            catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update supervision service cache", failure);
            }
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            Object manager = NexBoxCore.getContext().getSystemService(SERVICE);
            if (manager == null) return false;
            if (FrameworkMemberAccess.Member.SUPERVISION_MANAGER_SERVICE.read(manager) != getProxyInvocation()) return true;
            return FrameworkMemberAccess.Member.SUPERVISION_MANAGER_POLICIES_CACHE.isPresent()
                    && (mPoliciesCache == null || FrameworkMemberAccess.Member.SUPERVISION_MANAGER_POLICIES_CACHE.read(manager) != mPoliciesCache);
        } catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    private void replacePoliciesCache(Object manager, Object proxy) throws ReflectiveOperationException {
        FrameworkMemberAccess.Member cacheField = FrameworkMemberAccess.Member.SUPERVISION_MANAGER_POLICIES_CACHE;
        // Android 16 has no policy cache; do not require the Android 17 layout there.
        if (!cacheField.isPresent()) return;
        Object context = FrameworkMemberAccess.Member.SUPERVISION_MANAGER_CONTEXT.read(manager);
        if (!(context instanceof Context)) throw new IllegalStateException("Supervision context unavailable");
        Class<?> owner = FrameworkMemberAccess.Member.SUPERVISION_MANAGER_SERVICE.resolve().getDeclaringClass();
        Class<?> serviceType = FrameworkMemberAccess.Member.SUPERVISION_MANAGER_SERVICE.resolve().getType();
        Constructor<?> constructor;
        try { constructor = owner.getDeclaredConstructor(Context.class, serviceType); }
        catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            constructor = HiddenApiBypass.getDeclaredConstructor(owner, Context.class, serviceType);
        }
        constructor.setAccessible(true);
        Object rebound = constructor.newInstance(context, proxy);
        Object cache = cacheField.read(rebound);
        if (cache == null) throw new IllegalStateException("Supervision policy cache unavailable");
        // The original cache's QueryHandler captures the constructor's service parameter.
        // Rebuild it with the proxy; changing mService or disabling the old cache alone
        // would still delegate cache misses to the original real Binder.
        Method disable = localDisableMethod(cache.getClass());
        disable.invoke(cache);
        cacheField.write(manager, cache);
        if (cacheField.read(manager) != cache) throw new IllegalStateException("Supervision policy cache read-back failed");
        mPoliciesCache = cache;
        com.nexbox.core.utils.Slog.d("HookContract", "action=rebindSupervisionPolicyCache stage=configured scope=current_process");
    }

    private static Method localDisableMethod(Class<?> cacheType) throws NoSuchMethodException {
        for (Class<?> owner = cacheType; owner != null; owner = owner.getSuperclass()) {
            if (owner.getClassLoader() != Context.class.getClassLoader())
                throw new IllegalStateException("Unexpected supervision cache owner");
            try {
                Method method;
                try { method = owner.getDeclaredMethod("disableLocal"); }
                catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                    method = HiddenApiBypass.getDeclaredMethod(owner, "disableLocal");
                }
                if (java.lang.reflect.Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class)
                    throw new IllegalStateException("Unexpected local cache disable contract");
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException trySuperclass) { }
        }
        throw new NoSuchMethodException("Supervision policy cache disableLocal");
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if ("asBinder".equals(name)) return this;
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        boolean appConfigBound = BActivityThread.getAppConfig() != null;
        boolean objectMethod = method.getDeclaringClass() == Object.class;
        if (SupervisionCallPolicy.rejectUnboundGuestCall(
                guestProcess, appConfigBound, objectMethod)) {
            ServiceContractDiagnostics.record(
                    "Supervision", name, "rejected", "guest_identity_unavailable");
            throw new SecurityException("A bound guest identity is required for supervision service calls");
        }
        if (!guestProcess || objectMethod) {
            try { return method.invoke(getBase(), args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
        BUserInfo user = VirtualUserQueries.current();
        switch (name) {
            case "isSupervisionEnabledForUser": case "canLaunchPinRecovery": case "hasValidRecoveryMethod":
                ownUser(method, args, user); return false;
            case "createConfirmSupervisionCredentialsIntent":
                if (method.getParameterTypes().length == 0) VirtualUserQueries.signature(method);
                else ownUser(method, args, user);
                return null;
            case "getActiveSupervisionAppPackage":
                ownUser(method, args, user); return null;
            case "getPolicies": case "querySupervisionApprovalActivities":
                ownUser(method, args, user); return Collections.emptyList();
            case "hasSupervisionCredentials": case "shouldAllowBypassingSupervisionRoleQualification":
                VirtualUserQueries.signature(method); return false;
            case "getSupervisionRecoveryInfo":
                VirtualUserQueries.signature(method); return null;
            case "getUsersThatRequirePlatformCredential":
                VirtualUserQueries.signature(method); return Collections.emptyList();
            default:
                ServiceContractDiagnostics.record("Supervision", name, "unsupported", "virtual_user_has_no_supervision_backend");
                throw new UnsupportedOperationException("Virtual user supervision management is unavailable");
        }
    }

    private static void ownUser(Method method, Object[] args, BUserInfo user) {
        VirtualUserQueries.signature(method, int.class);
        VirtualUserQueries.requireOwn(user, (Integer) args[0]);
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (SupervisionRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Supervision", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Supervision transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }
}
