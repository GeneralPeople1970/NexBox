package com.nexbox.core.fake.service;

import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.storage.OnObbStateChangeListener;
import android.os.storage.StorageVolume;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import black.android.os.storage.BRIStorageManagerStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;


public class IStorageManagerProxy extends BinderInvocationStub {

    public IStorageManagerProxy() {
        super(BRServiceManager.get().getService("mount"));
    }

    @Override
    protected Object getWho() {
        IInterface mount;
        mount = BRIStorageManagerStub.get().asInterface(BRServiceManager.get().getService("mount"));
        return mount;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("mount");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (StorageManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "StorageManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest StorageManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("getVolumeList")
    public static class GetVolumeList extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = 0;
            if (args != null && args.length != 0) {
                if ((args.length != 3 && args.length != 4) || !(args[0] instanceof Integer)
                        || (args[1] != null && !(args[1] instanceof String)) || !(args[2] instanceof Integer)
                        || (args.length == 4 && !(args[3] instanceof Integer))) {
                    throw new UnsupportedOperationException("Unsupported virtual storage volume query");
                }
                flags = (Integer) args[2];
            }
            StorageVolume[] volumes = NexBoxCore.getBStorageManager().getVolumeList(
                    BActivityThread.getBUid(), BActivityThread.getAppPackageName(), flags, BActivityThread.getUserId());
            if (volumes == null) throw new IllegalStateException("Virtual storage returned no volume receipt");
            // Never turn a denied/failed virtual query into a view of real phone storage.
            return volumes;
        }
    }

    @ProxyMethod("mkdirs")
    public static class mkdirs extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null || args.length != 2 || !(args[0] instanceof String)
                    || !(args[1] instanceof String)
                    || method.getReturnType() != void.class
                    || method.getParameterTypes().length != 2
                    || method.getParameterTypes()[0] != String.class
                    || method.getParameterTypes()[1] != String.class) {
                throw new UnsupportedOperationException("Unsupported StorageManager.mkdirs signature");
            }
            AppConfig owner = BActivityThread.getAppConfig();
            String packageName = (String) args[0];
            if (owner == null || !owner.packageName.equals(packageName)) {
                throw new SecurityException("Storage mkdirs caller does not match the current guest");
            }
            String path = (String) args[1];
            boolean created = NexBoxCore.getBStorageManager().mkdirs(
                    owner.buid, packageName, path, owner.userId, owner.userGeneration);
            if (!created) throw new IllegalStateException("Virtual storage directory was not created");
            return null;
        }
    }

    @ProxyMethods({
            "mountObb", "unmountObb", "isObbMounted", "getMountedObbPath",
            "mountProxyFileDescriptorBridge", "openProxyFileDescriptor",
            "getDisks", "getVolumes", "getVolumeRecords", "getPrimaryStorageUuid",
            "getCacheQuotaBytes", "getCacheSizeBytes", "getAllocatableBytes", "allocateBytes",
            "registerListener", "unregisterListener",
            "mount", "unmount", "format", "partitionPublic", "partitionPrivate",
            "partitionMixed", "setVolumeNickname", "setVolumeUserFlags",
            "forgetVolume", "forgetAllVolumes", "setPrimaryStorageUuid",
            "runMaintenance", "runIdleMaintenance", "abortIdleMaintenance", "shutdown",
            "setDebugFlags", "createUserStorageKeys", "destroyUserStorageKeys",
            "unlockCeStorage", "lockCeStorage", "prepareUserStorage", "destroyUserStorage",
            "setCeStorageProtection", "benchmark", "fstrim", "commitChanges",
            "startCheckpoint", "abortChanges", "fixupAppDir", "disableAppDataIsolation",
            "setCloudMediaProvider"
    })
    public static class GuestStorageManagerCall extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String[] parameterTypes = new String[method.getParameterTypes().length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterTypes[index] = method.getParameterTypes()[index].getName();
            }
            StorageManagerCallPolicy.Decision decision = StorageManagerCallPolicy.classify(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), parameterTypes);
            switch (decision) {
                case OBB_UNAVAILABLE:
                    if ("isObbMounted".equals(method.getName())) return Boolean.FALSE;
                    if ("getMountedObbPath".equals(method.getName())) return null;
                    return rejectObbOperation(method, args);
                case APPFUSE_UNAVAILABLE:
                    recordRejected(method, "guest_appfuse_backend_unavailable");
                    return null;
                case HOST_VOLUME_STATE_UNAVAILABLE:
                    recordRejected(method, "guest_host_volume_state_unavailable");
                    return method.getReturnType().isArray()
                            ? java.lang.reflect.Array.newInstance(
                                    method.getReturnType().getComponentType(), 0)
                            : null;
                case HOST_STORAGE_QUOTA_UNAVAILABLE:
                    recordRejected(method, "guest_storage_quota_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Host storage quota state is unavailable in this guest");
                case REGISTER_LISTENER_UNAVAILABLE:
                    recordRejected(method, "guest_storage_event_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Guest storage event callbacks are unavailable");
                case UNREGISTER_LISTENER_LOCAL:
                    recordRejected(method, "guest_storage_listener_owner_unavailable");
                    return null;
                case REJECT_MUTATION:
                    recordRejected(method, "guest_storage_mutation_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Host storage mutation is unavailable in this guest");
                case REJECT_UNSUPPORTED_SIGNATURE:
                    recordRejected(method, "unsupported_storage_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest StorageManager signature");
                case ALLOW:
                default:
                    return method.invoke(who, args);
            }
        }

        private static Object rejectObbOperation(Method method, Object[] args) throws Throwable {
            recordRejected(method, "guest_obb_backend_unavailable");
            int callbackIndex = 2;
            int nonceIndex = 3;
            if (args == null || args.length <= Math.max(callbackIndex, nonceIndex)
                    || !(args[0] instanceof String) || !(args[callbackIndex] instanceof IInterface)
                    || !(args[nonceIndex] instanceof Integer)) {
                throw new UnsupportedOperationException("Malformed guest OBB request");
            }
            if (!dispatchObbFailure((IInterface) args[callbackIndex], (String) args[0],
                    (Integer) args[nonceIndex])) {
                recordRejected(method, "guest_obb_failure_callback_unavailable");
                throw new IllegalStateException("Could not complete the rejected OBB request");
            }
            return null;
        }

        private static boolean dispatchObbFailure(IInterface listener, String path, int nonce) {
            try {
                Class<?> listenerType = Class.forName("android.os.storage.IObbActionListener",
                        false, IInterface.class.getClassLoader());
                if (!listenerType.isInstance(listener)) return false;
                Method onObbResult = listenerType.getMethod("onObbResult",
                        String.class, int.class, int.class);
                onObbResult.invoke(listener, path, nonce,
                        OnObbStateChangeListener.ERROR_PERMISSION_DENIED);
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                return false;
            }
        }

        private static void recordRejected(Method method, String reason) {
            ServiceContractDiagnostics.record("StorageManager", method.getName(),
                    "rejected", reason);
        }
    }
}
