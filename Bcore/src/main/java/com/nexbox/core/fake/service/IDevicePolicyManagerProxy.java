package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;

import black.android.os.BRServiceManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import org.lsposed.hiddenapibypass.HiddenApiBypass;


public class IDevicePolicyManagerProxy extends BinderInvocationStub {
    public IDevicePolicyManagerProxy() {
        super(BRServiceManager.get().getService(Context.DEVICE_POLICY_SERVICE));
    }

    @Override
    protected Object getWho() {
        return getServiceInterface(Context.DEVICE_POLICY_SERVICE, "android.app.admin.IDevicePolicyManager");
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.DEVICE_POLICY_SERVICE);
        Object manager = NexBoxCore.getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (manager != null) {
            try {
                FrameworkMemberAccess.Member.DEVICE_POLICY_MANAGER_SERVICE.write(manager, proxyInvocation);
                if (FrameworkMemberAccess.Member.DEVICE_POLICY_MANAGER_SERVICE.read(manager) != proxyInvocation)
                    throw new IllegalStateException("Device policy cache read-back failed");
                if (NexBoxCore.get().isGuestProcess()) disableLocalPolicyCaches();
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot update device policy cache", failure);
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        if (!isServiceCacheReplaced(Context.DEVICE_POLICY_SERVICE)) return true;
        try {
            Object manager = NexBoxCore.getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            return manager != null && FrameworkMemberAccess.Member.DEVICE_POLICY_MANAGER_SERVICE.read(manager) != getProxyInvocation();
        } catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    private static void disableLocalPolicyCaches() throws ReflectiveOperationException {
        Class<?> owner = FrameworkMemberAccess.Member.DEVICE_POLICY_MANAGER_SERVICE.resolve().getDeclaringClass();
        Method disable;
        try { disable = owner.getDeclaredMethod("disableLocalCaches"); }
        catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            try { disable = HiddenApiBypass.getDeclaredMethod(owner, "disableLocalCaches"); }
            catch (NoSuchMethodException absentOnOlderPlatform) {
                // Android 12 has no binder caches. A renamed API on a cache-bearing ROM
                // must not silently leave old host-policy results in this process.
                for (Field field : HiddenApiBypass.getStaticFields(owner)) {
                    if (field.getDeclaringClass() != owner) continue;
                    for (Class<?> type = field.getType(); type != null; type = type.getSuperclass()) {
                        if ("android.os.IpcDataCache$Config".equals(type.getName())
                                || "android.app.PropertyInvalidatedCache".equals(type.getName())) throw absentOnOlderPlatform;
                    }
                }
                return;
            }
        }
        if (disable.getDeclaringClass() != owner || !Modifier.isStatic(disable.getModifiers())
                || disable.getReturnType() != void.class) throw new IllegalStateException("Unexpected device policy cache contract");
        disable.setAccessible(true);
        disable.invoke(null);
        com.nexbox.core.utils.Slog.d("HookContract", "action=isolateDevicePolicyCaches stage=configured scope=current_process");
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())
                && DevicePolicyRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        DevicePolicyInvocationPolicy.Route route = DevicePolicyInvocationPolicy.classify(
                NexBoxCore.get().isGuestProcess(), BActivityThread.getAppConfig() != null);
        if (route == DevicePolicyInvocationPolicy.Route.HOST_OR_SERVER
                || route == DevicePolicyInvocationPolicy.Route.UNBOUND_GUEST
                        && method.getDeclaringClass() == Object.class) {
            try { return method.invoke(getBase(), args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
        if (route == DevicePolicyInvocationPolicy.Route.UNBOUND_GUEST) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record(
                    "DevicePolicy", method.getName(), "rejected", "guest_owner_not_bound");
            throw new SecurityException("A bound guest is required for device policy access");
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (DevicePolicyRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record(
                    "DevicePolicy", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest DevicePolicy transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("getStorageEncryptionStatus")
    public static class GetStorageEncryptionStatus extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethods({"getDeviceOwnerComponent", "getDeviceOwnerComponentOnUser", "getProfileOwnerAsUser",
            "getProfileOwnerOrDeviceOwnerSupervisionComponent"})
    public static class GetDeviceOwnerComponent extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            requireQueryUser(method, args);
            return null;
        }
    }

    @ProxyMethod("getActiveAdmins")
    public static class GetActiveAdmins extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!DevicePolicyQueryPolicy.isSupported(
                    method.getName(), method.getReturnType().getName(), method.getParameterTypes())) {
                throw VirtualUserQueries.unsupported(method);
            }
            com.nexbox.core.core.system.user.BUserInfo user = VirtualUserQueries.current();
            VirtualUserQueries.requireOwn(user, (Integer) args[0]);
            return Collections.emptyList();
        }
    }

    @ProxyMethod("isAdminActive")
    public static class IsAdminActive extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!DevicePolicyQueryPolicy.isSupported(
                    method.getName(), method.getReturnType().getName(), method.getParameterTypes())) {
                throw VirtualUserQueries.unsupported(method);
            }
            com.nexbox.core.core.system.user.BUserInfo user = VirtualUserQueries.current();
            VirtualUserQueries.requireOwn(user, (Integer) args[1]);
            return false;
        }
    }

    @ProxyMethod("getDeviceOwnerName")
    public static class getDeviceOwnerName extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            requireQueryUser(method, args);
            return null;
        }
    }

    @ProxyMethod("getProfileOwnerName")
    public static class getProfileOwnerName extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            requireQueryUser(method, args);
            return null;
        }
    }

    @ProxyMethod("isDeviceProvisioned")
    public static class isDeviceProvisioned extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            VirtualUserQueries.signature(method);
            VirtualUserQueries.current();
            return true;
        }
    }

    @ProxyMethods({"isDeviceManaged", "isOrganizationOwnedDeviceWithManagedProfile"})
    public static class IsManaged extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            VirtualUserQueries.signature(method);
            VirtualUserQueries.current();
            return false;
        }
    }

    @ProxyMethod("getDeviceOwnerUserId")
    public static class DeviceOwnerUser extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            VirtualUserQueries.signature(method);
            VirtualUserQueries.current();
            return VirtualUserQueries.NO_USER;
        }
    }

    @ProxyMethod("isUsbDataSignalingEnabled")
    public static class IsUsbDataSignalingEnabled extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!DevicePolicyQueryPolicy.isSupported(
                    method.getName(), method.getReturnType().getName(), method.getParameterTypes())) {
                throw VirtualUserQueries.unsupported(method);
            }
            VirtualUserQueries.current();
            ServiceContractDiagnostics.record("DevicePolicy", method.getName(), "defaulted",
                    "guest_device_policy_state_unavailable");
            return false;
        }
    }

    private static void requireQueryUser(Method method, Object[] args)
            throws android.os.RemoteException, ReflectiveOperationException {
        com.nexbox.core.core.system.user.BUserInfo user = VirtualUserQueries.current();
        Class<?>[] types = method.getParameterTypes();
        if (types.length == 0) return;
        if (types.length == 1 && types[0] == boolean.class) return;
        if (types.length == 1 && types[0] == int.class) {
            VirtualUserQueries.requireOwn(user, (Integer) args[0]);
            return;
        }
        if (types.length == 1 && types[0] == android.os.UserHandle.class && args[0] instanceof android.os.UserHandle) {
            VirtualUserQueries.requireOwn(user,
                    FrameworkMemberAccess.Member.USER_HANDLE_IDENTIFIER.readInt(args[0]));
            return;
        }
        throw VirtualUserQueries.unsupported(method);
    }
}
