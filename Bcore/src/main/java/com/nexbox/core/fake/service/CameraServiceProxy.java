package com.nexbox.core.fake.service;

import android.Manifest;
import android.hardware.camera2.CameraCharacteristics;
import android.os.Parcel;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Process;
import android.os.RemoteException;

import java.io.FileDescriptor;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.AttributionSourceUtils;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Camera attribution transport. Unknown camera-service contracts remain visible and fail closed. */
public final class CameraServiceProxy extends BinderInvocationStub {
    private static final String SERVICE = "media.camera";
    private static final String DESCRIPTOR = "android.hardware.ICameraService";
    private static final String ATTRIBUTION_STATE = "android.content.AttributionSourceState";
    private static final String METADATA = "android.hardware.camera2.impl.CameraMetadataNative";
    private static final String CALLBACKS = "android.hardware.camera2.ICameraDeviceCallbacks";
    private static final String CLIENT = "android.hardware.ICameraClient";
    private static final String COMPAT_INFO = "android.hardware.camera2.CameraCompatibilityInfo";

    private Object cameraManagerGlobal;
    private Field cameraServiceField;
    private volatile CameraServiceTarget cameraServiceTarget;
    private volatile boolean cameraManagerCacheReady;
    private static final Object RECOVERY_LOCK = new Object();

    public CameraServiceProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() {
        Object service = getServiceInterface(SERVICE, DESCRIPTOR);
        if (!(service instanceof IInterface)) return null;
        IBinder binder = ((IInterface) service).asBinder();
        if (binder == null || !binder.isBinderAlive()) return null;
        cameraServiceTarget = new CameraServiceTarget((IInterface) service, binder);
        return service;
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        installCameraManagerCache(proxy, ((IInterface) base).asBinder());
    }

    public boolean isCameraManagerCacheReady() {
        return cameraManagerCacheReady;
    }

    @Override public boolean isBadEnv() {
        synchronized (RECOVERY_LOCK) {
            CameraServiceTarget target = cameraServiceTarget;
            if (!cameraManagerCacheReady || target == null || !target.binder.isBinderAlive()
                    || BRServiceManager.get().getService(SERVICE) != this
                    || cameraManagerGlobal == null || cameraServiceField == null) return true;
            try { return cameraServiceField.get(cameraManagerGlobal) != getProxyInvocation(); }
            catch (IllegalAccessException | RuntimeException failure) { return true; }
        }
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (!NexBoxCore.get().isGuestProcess()) {
            return invokeBase(method, args);
        }
        if (!GuestCameraCapabilityGate.isCameraServiceAvailable()) {
            record(method, "rejected", "camera_service_unavailable");
            throw new RemoteException("Camera service is unavailable in this guest process");
        }
        if (BActivityThread.getAppConfig() == null) {
            ServiceContractDiagnostics.record(
                    "Camera", method.getName(), "rejected", "guest_owner_not_bound");
            throw new SecurityException("A bound guest camera caller is required");
        }
        String name = method.getName();
        if ("connectDevice".equals(name) || "connect".equals(name)) return connect(method, args);
        if ("setTorchMode".equals(name) || "turnOnTorchWithStrengthLevel".equals(name)) {
            return torch(method, args);
        }
        if ("getCameraCharacteristics".equals(name)) return characteristics(method, args);
        if ("warmUp".equals(name)) return warmUp(method, args);
        if (containsAttributionState(method.getParameterTypes())) {
            rejectUnknownGuestAttribution(method, args);
        }
        return invokeBase(method, args);
    }

    private Object connect(Method method, Object[] args) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        if (isModernConnect(method)) {
            if (args == null || args.length != types.length) {
                record(method, "rejected", "invalid_connect_arguments");
                throw new UnsupportedOperationException("Unsupported camera connect arguments");
            }
            Object[] mapped = args.clone();
            mapped[5] = mapAttribution(args[5], true);
            return invokeBase(method, mapped);
        }
        LegacyConnect layout = LegacyConnect.resolve(method);
        if (layout == null || args == null || args.length != types.length) {
            record(method, "rejected", "unsupported_connect_signature");
            throw new UnsupportedOperationException("Unsupported camera connect signature");
        }
        String guestPackage = BActivityThread.getAppPackageName();
        int guestUid = BActivityThread.getUid();
        int fullGuestUid = BUserHandle.getUid(BActivityThread.getUserId(),
                BUserHandle.getAppId(BActivityThread.getBUid()));
        String suppliedPackage = (String) args[layout.packageIndex];
        int suppliedUid = (Integer) args[layout.uidIndex];
        if (!guestPackage.equals(suppliedPackage)
                || suppliedUid != guestUid && suppliedUid != BActivityThread.getBUid()
                        && suppliedUid != fullGuestUid
                || layout.pidIndex >= 0 && (Integer) args[layout.pidIndex] != Process.myPid()) {
            record(method, "rejected", "legacy_caller_identity_mismatch");
            throw new SecurityException("Camera attribution does not belong to the current guest");
        }
        GuestPermissionAccess.enforceCurrent(Manifest.permission.CAMERA, Process.myPid());
        Object[] mapped = args.clone();
        mapped[layout.packageIndex] = NexBoxCore.getHostPkg();
        mapped[layout.uidIndex] = NexBoxCore.getHostUid();
        if (layout.pidIndex >= 0) mapped[layout.pidIndex] = Process.myPid();
        return invokeBase(method, mapped);
    }

    private Object torch(Method method, Object[] args) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        int attributionIndex = attributionIndex(types);
        if (attributionIndex >= 0 && !isModernTorch(method)) {
            record(method, "rejected", "unsupported_torch_attribution_signature");
            throw new UnsupportedOperationException("Unsupported camera torch signature");
        }
        if (attributionIndex < 0) {
            if (attributionIndex == -2 || !isLegacyTorch(method)) {
                record(method, "rejected", "unsupported_torch_signature");
                throw new UnsupportedOperationException("Unsupported camera torch signature");
            }
            if (args == null || args.length == 0) throw new IllegalArgumentException("Missing camera ID");
            GuestPermissionAccess.enforceCurrent(Manifest.permission.CAMERA, Process.myPid());
            return invokeBase(method, args);
        }
        if (!isModernTorch(method) || args == null || args.length != types.length) {
            record(method, "rejected", "unsupported_torch_signature");
            throw new UnsupportedOperationException("Unsupported camera torch signature");
        }
        Object[] mapped = args.clone();
        mapped[attributionIndex] = mapAttribution(args[attributionIndex], true);
        return invokeBase(method, mapped);
    }

    private Object characteristics(Method method, Object[] args) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        int attributionIndex = attributionIndex(types);
        if (attributionIndex >= 0) {
            if (!isModernCharacteristics(method) || args == null || args.length != types.length) {
                record(method, "rejected", "unsupported_characteristics_contract");
                throw new UnsupportedOperationException("Unsupported camera characteristics contract");
            }
            Object[] mapped = args.clone();
            mapped[attributionIndex] = mapAttribution(args[attributionIndex], false);
            Object result = invokeBase(method, mapped);
            if (!hasCameraPermission()) stripPermissionMetadata(result, method);
            return result;
        }
        if (!isLegacyCharacteristics(method)) {
            record(method, "rejected", "unsupported_characteristics_signature");
            throw new UnsupportedOperationException("Unsupported camera characteristics signature");
        }
        Object result = invokeBase(method, args);
        if (!hasCameraPermission()) stripPermissionMetadata(result, method);
        return result;
    }

    private Object warmUp(Method method, Object[] args) throws Throwable {
        int sourceIndex = attributionIndex(method.getParameterTypes());
        if (sourceIndex < 0 || !isModernWarmUp(method)
                || args == null || args.length != method.getParameterTypes().length) {
            record(method, "rejected", "unsupported_warmup_signature");
            throw new UnsupportedOperationException("Unsupported camera warm-up signature");
        }
        Object[] mapped = args.clone();
        mapped[sourceIndex] = mapAttribution(args[sourceIndex], true);
        return invokeBase(method, mapped);
    }

    private Object mapAttribution(Object state, boolean requiresPermission) throws Throwable {
        AttributionSourceUtils.PermissionTransportState mapped =
                AttributionSourceUtils.copyForPermissionTransport(state);
        if (!mapped.currentGuest) {
            record(null, "rejected", "attribution_owner_mismatch");
            throw new SecurityException("Camera attribution does not belong to the current guest");
        }
        if (requiresPermission) {
            GuestPermissionAccess.enforceCurrent(Manifest.permission.CAMERA, Process.myPid());
        }
        return mapped.value;
    }

    private boolean hasCameraPermission() throws Throwable {
        try {
            GuestPermissionAccess.enforceCurrent(Manifest.permission.CAMERA, Process.myPid());
            return true;
        } catch (SecurityException denied) {
            return false;
        }
    }

    private void stripPermissionMetadata(Object value, Method method) throws Throwable {
        if (value == null || !METADATA.equals(value.getClass().getName())) {
            record(method, "rejected", "unexpected_metadata_return_type");
            throw new IllegalStateException("Unexpected camera characteristics return type");
        }
        try {
            Field field = CameraCharacteristics.class.getField("REQUEST_CHARACTERISTIC_KEYS_NEEDING_PERMISSION");
            if (!Modifier.isStatic(field.getModifiers())
                    || !CameraCharacteristics.Key.class.isAssignableFrom(field.getType())) {
                throw new IllegalStateException("Unexpected camera permission-key contract");
            }
            Object key = field.get(null);
            Class<?> metadataClass = value.getClass();
            Method get = metadataClass.getMethod("get", CameraCharacteristics.Key.class);
            Object tags = get.invoke(value, key);
            if (tags == null) return;
            if (!(tags instanceof int[])) throw new IllegalStateException("Unexpected camera permission-key list");
            ConstructorCache cache = ConstructorCache.resolve(metadataClass);
            Object characteristics = createCharacteristicsForInspection(value, cache.metadataCopyConstructor,
                    cache.characteristicsConstructor);
            Object keys = cache.getKeysNeedingPermission.invoke(characteristics);
            if (!(keys instanceof List<?>)) throw new IllegalStateException("Unexpected camera permission-key result");
            Method getNativeKey = CameraCharacteristics.Key.class.getMethod("getNativeKey");
            for (Object item : (List<?>) keys) {
                if (!(item instanceof CameraCharacteristics.Key<?>)) throw new IllegalStateException("Invalid camera metadata key");
                Object nativeKey = getNativeKey.invoke(item);
                Method getTag = nativeKey.getClass().getMethod("getTag");
                int tag = (Integer) getTag.invoke(nativeKey);
                if (Arrays.stream((int[]) tags).noneMatch(valueTag -> valueTag == tag)) continue;
                cache.writeValues.invoke(value, tag, (Object) null);
            }
            record(method, "filtered", "camera_permission_metadata");
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            throw cause == null ? failure : cause;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            record(method, "rejected", "metadata_filter_unavailable");
            throw new IllegalStateException("Cannot filter camera permission metadata", failure);
        }
    }

    static Object createCharacteristicsForInspection(Object metadata, Constructor<?> copyConstructor,
            Constructor<?> characteristicsConstructor) throws ReflectiveOperationException {
        return characteristicsConstructor.newInstance(copyConstructor.newInstance(metadata));
    }

    private void installCameraManagerCache(Object proxy, IBinder baseBinder) {
        cameraManagerCacheReady = false;
        BRServiceManager.get().sCache().put(SERVICE, this);
        try {
            Class<?> globalClass = Class.forName("android.hardware.camera2.CameraManager$CameraManagerGlobal");
            Method get;
            try { get = globalClass.getDeclaredMethod("get"); }
            catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                get = HiddenApiBypass.getDeclaredMethod(globalClass, "get");
            }
            try { get.setAccessible(true); }
            catch (SecurityException ordinaryFailure) { get = HiddenApiBypass.getDeclaredMethod(globalClass, "get"); }
            if (!Modifier.isStatic(get.getModifiers()) || !globalClass.isAssignableFrom(get.getReturnType())) {
                throw new IllegalStateException("Unexpected CameraManagerGlobal singleton getter");
            }
            Object global = get.invoke(null);
            Field lock = exactField(globalClass, "mLock", Object.class);
            Field service = exactField(globalClass, "mCameraService", Class.forName(DESCRIPTOR));
            Object lockObject = lock.get(global);
            if (lockObject == null) throw new IllegalStateException("CameraManagerGlobal lock is unavailable");
            synchronized (lockObject) {
                if (!baseBinder.isBinderAlive()) {
                    throw new RemoteException("Camera service died during cache installation");
                }
                Object previous = service.get(global);
                if (previous != null) {
                    IBinder previousBinder = binderFor(previous);
                    if (previousBinder == null || !baseBinder.equals(previousBinder)) {
                        throw new IllegalStateException("CameraManagerGlobal is bound to another camera service");
                    }
                } else {
                    if (!(global instanceof IBinder.DeathRecipient) || !(proxy instanceof IInterface)
                            || !baseBinder.isBinderAlive()) {
                        throw new IllegalStateException("CameraManagerGlobal death contract is unavailable");
                    }
                    ((IInterface) proxy).asBinder().linkToDeath((IBinder.DeathRecipient) global, 0);
                }
                service.set(global, proxy);
                if (service.get(global) != proxy) throw new IllegalStateException("Camera service cache read-back failed");
                if (!baseBinder.isBinderAlive()) {
                    throw new RemoteException("Camera service died while installing CameraManager cache");
                }
            }
            cameraManagerGlobal = global;
            cameraServiceField = service;
            cameraManagerCacheReady = true;
        } catch (ReflectiveOperationException | RemoteException | RuntimeException failure) {
            BRServiceManager.get().sCache().put(SERVICE, this);
            ServiceContractDiagnostics.record(
                    "Camera", "CameraManagerGlobal", "unavailable", "cache_contract_unavailable");
            Slog.e("CameraServiceProxy", "CameraManagerGlobal cache install failed; retaining proxy cache", failure);
            throw new IllegalStateException("Cannot safely replace CameraManager service cache", failure);
        }
    }

    private static Field exactField(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
        Field field;
        try { field = owner.getDeclaredField(name); }
        catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            field = null;
            for (Field candidate : HiddenApiBypass.getInstanceFields(owner)) {
                if (name.equals(candidate.getName())) { field = candidate; break; }
            }
            if (field == null) throw new NoSuchFieldException(owner.getName() + "." + name);
        }
        if (field.getDeclaringClass() != owner || field.getType() != type || Modifier.isStatic(field.getModifiers())) {
            throw new IllegalStateException("Unexpected CameraManagerGlobal field " + name);
        }
        try { field.setAccessible(true); }
        catch (SecurityException ordinaryFailure) {
            for (Field candidate : HiddenApiBypass.getInstanceFields(owner)) {
                if (name.equals(candidate.getName()) && candidate.getType() == type) {
                    field = candidate;
                    break;
                }
            }
        }
        return field;
    }

    private Object invokeBase(Method method, Object[] args) throws Throwable {
        CameraServiceTarget target;
        synchronized (RECOVERY_LOCK) { target = cameraServiceTarget; }
        if (target == null) throw new RemoteException("Camera service target is unavailable");
        try { return method.invoke(target.service, args); }
        catch (InvocationTargetException failure) { throw failure.getCause() == null ? failure : failure.getCause(); }
    }

    private IBinder binderFor(Object service) {
        if (Proxy.isProxyClass(service.getClass())) {
            java.lang.reflect.InvocationHandler handler = Proxy.getInvocationHandler(service);
            if (handler instanceof CameraServiceProxy) {
                CameraServiceTarget target = ((CameraServiceProxy) handler).getCameraServiceTarget();
                return target == null ? null : target.binder;
            }
        }
        return service instanceof IInterface ? ((IInterface) service).asBinder() : null;
    }

    @Override public String getInterfaceDescriptor() throws RemoteException {
        return currentCameraServiceTarget().binder.getInterfaceDescriptor();
    }

    @Override public boolean pingBinder() {
        CameraServiceTarget target = currentCameraServiceTargetOrNull();
        return target != null && target.binder.pingBinder();
    }

    @Override public boolean isBinderAlive() {
        CameraServiceTarget target = currentCameraServiceTargetOrNull();
        return target != null && target.binder.isBinderAlive();
    }

    @Override public void dump(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawDump("dump");
        currentCameraServiceTarget().binder.dump(fd, args);
    }

    @Override public void dumpAsync(FileDescriptor fd, String[] args) throws RemoteException {
        rejectGuestRawDump("dumpAsync");
        currentCameraServiceTarget().binder.dumpAsync(fd, args);
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (CameraRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Camera", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest camera service transactions are unsupported");
        }
        return currentCameraServiceTarget().binder.transact(code, data, reply, flags);
    }

    @Override public void linkToDeath(DeathRecipient recipient, int flags) throws RemoteException {
        if (recipient == null) throw new NullPointerException("recipient");
        synchronized (RECOVERY_LOCK) {
            CameraServiceTarget target = cameraServiceTarget;
            if (target == null) throw new RemoteException("Camera service target is unavailable");
            if (!target.binder.isBinderAlive()) {
                recoverForCameraManagerLocked(recipient, flags);
                return;
            }
            target.binder.linkToDeath(recipient, flags);
        }
    }

    @Override public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
        synchronized (RECOVERY_LOCK) {
            CameraServiceTarget target = cameraServiceTarget;
            return target != null && target.binder.unlinkToDeath(recipient, flags);
        }
    }

    private CameraServiceTarget recoverForCameraManagerLocked(DeathRecipient recipient, int flags)
            throws RemoteException {
        if (NexBoxCore.get().isGuestProcess()
                && !GuestCameraCapabilityGate.isCameraServiceAvailable()) {
            throw new RemoteException("Camera service is unavailable in this guest process");
        }
        CameraServiceTarget current = cameraServiceTarget;
        if (current != null && current.binder.isBinderAlive()) return current;
        if (!CameraServiceRecoveryPolicy.mayReconnect(
                current != null && current.binder.isBinderAlive(),
                cameraManagerGlobal != null && recipient == cameraManagerGlobal)) {
            throw new RemoteException("Only CameraManagerGlobal may reconnect the camera service proxy");
        }
        RemoteException lastFailure = null;
        for (int attempt = 0; attempt < CameraServiceRecoveryPolicy.MAX_RAW_LOOKUP_ATTEMPTS; attempt++) {
            IBinder raw;
            try {
                raw = getRawCameraService();
            } catch (RemoteException failure) {
                lastFailure = failure;
                continue;
            }
            if (raw == null || raw == this || raw instanceof BinderInvocationStub) {
                lastFailure = new RemoteException("Raw camera service lookup returned no usable Binder");
                continue;
            }
            boolean linked = false;
            try {
                boolean descriptorMatches = DESCRIPTOR.equals(raw.getInterfaceDescriptor());
                if (!CameraServiceRecoveryPolicy.acceptsRawService(
                        true, raw.isBinderAlive(), false, descriptorMatches)) {
                    lastFailure = new RemoteException("Unexpected camera service descriptor or state");
                    continue;
                }
                Object service = getServiceInterface(raw, DESCRIPTOR);
                if (!(service instanceof IInterface) || !raw.equals(((IInterface) service).asBinder())
                        || !raw.isBinderAlive()) {
                    lastFailure = new RemoteException("Camera service changed during reconnect");
                    continue;
                }
                raw.linkToDeath(recipient, flags);
                linked = true;
                if (!raw.isBinderAlive()) {
                    raw.unlinkToDeath(recipient, flags);
                    linked = false;
                    lastFailure = new RemoteException("Camera service died while registering reconnect");
                    continue;
                }
                CameraServiceTarget recovered = new CameraServiceTarget((IInterface) service, raw);
                try {
                    replaceServiceBase(service, raw);
                    cameraServiceTarget = recovered;
                } catch (RuntimeException failure) {
                    raw.unlinkToDeath(recipient, flags);
                    linked = false;
                    RemoteException wrapped = new RemoteException("Cannot publish the restarted camera service");
                    wrapped.initCause(failure);
                    throw wrapped;
                }
                Slog.i("CameraServiceProxy", "action=rebind stage=complete service=media.camera attempt="
                        + (attempt + 1));
                return recovered;
            } catch (RemoteException failure) {
                if (linked) raw.unlinkToDeath(recipient, flags);
                lastFailure = failure;
            } catch (RuntimeException failure) {
                if (linked) raw.unlinkToDeath(recipient, flags);
                RemoteException wrapped = new RemoteException("Cannot bind the restarted camera service");
                wrapped.initCause(failure);
                lastFailure = wrapped;
            }
        }
        if (lastFailure != null) throw lastFailure;
        throw new RemoteException("Could not recover the camera service");
    }

    private static IBinder getRawCameraService() throws RemoteException {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Method rawGet;
            try {
                rawGet = serviceManager.getDeclaredMethod("rawGetService", String.class);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                rawGet = HiddenApiBypass.getDeclaredMethod(serviceManager, "rawGetService", String.class);
            }
            if (!Modifier.isStatic(rawGet.getModifiers()) || rawGet.getReturnType() != IBinder.class) {
                throw new IllegalStateException("Unexpected raw ServiceManager contract");
            }
            try { rawGet.setAccessible(true); }
            catch (RuntimeException ordinaryFailure) {
                rawGet = HiddenApiBypass.getDeclaredMethod(serviceManager, "rawGetService", String.class);
                rawGet.setAccessible(true);
            }
            Object result = rawGet.invoke(null, SERVICE);
            if (result != null && !(result instanceof IBinder)) {
                throw new IllegalStateException("Raw camera service is not a Binder");
            }
            return (IBinder) result;
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            RemoteException wrapped = new RemoteException("Could not query raw camera service");
            wrapped.initCause(cause);
            throw wrapped;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            RemoteException wrapped = new RemoteException("Cannot query raw camera service");
            wrapped.initCause(failure);
            throw wrapped;
        }
    }

    private CameraServiceTarget getCameraServiceTarget() {
        synchronized (RECOVERY_LOCK) { return cameraServiceTarget; }
    }

    private CameraServiceTarget currentCameraServiceTargetOrNull() {
        synchronized (RECOVERY_LOCK) { return cameraServiceTarget; }
    }

    private CameraServiceTarget currentCameraServiceTarget() throws RemoteException {
        CameraServiceTarget target = getCameraServiceTarget();
        if (target == null) throw new RemoteException("Camera service target is unavailable");
        return target;
    }

    private static final class CameraServiceTarget {
        final IInterface service;
        final IBinder binder;
        CameraServiceTarget(IInterface service, IBinder binder) {
            this.service = service;
            this.binder = binder;
        }
    }

    private void rejectUnknownGuestAttribution(Method method, Object[] args) throws Throwable {
        if (args == null || args.length != method.getParameterTypes().length) {
            record(method, "rejected", "unknown_attribution_arguments");
            throw new UnsupportedOperationException("Unsupported camera attribution arguments");
        }
        int index = attributionIndex(method.getParameterTypes());
        if (index < 0 || !(args[index] instanceof android.os.Parcelable)) {
            record(method, "rejected", "unknown_attribution_state");
            throw new UnsupportedOperationException("Unsupported camera attribution state");
        }
        record(method, "rejected", "unsupported_guest_attribution_signature");
        throw new UnsupportedOperationException("Unsupported camera guest attribution signature");
    }

    private static boolean containsAttributionState(Class<?>[] types) {
        for (Class<?> type : types) if (ATTRIBUTION_STATE.equals(type.getName())) return true;
        return false;
    }

    private static int attributionIndex(Class<?>[] types) {
        int index = -1;
        for (int i = 0; i < types.length; i++) {
            if (!ATTRIBUTION_STATE.equals(types[i].getName())) continue;
            if (index >= 0) return -2;
            index = i;
        }
        return index;
    }

    private static boolean isModernConnect(Method method) {
        Class<?>[] types = method.getParameterTypes();
        if ("connectDevice".equals(method.getName())) {
            return types.length == 8 && CALLBACKS.equals(types[0].getName()) && types[1] == String.class
                    && types[2] == int.class && types[3] == int.class
                    && (types[4] == int.class || COMPAT_INFO.equals(types[4].getName()))
                    && ATTRIBUTION_STATE.equals(types[5].getName()) && types[6] == int.class && types[7] == boolean.class
                    && "android.hardware.camera2.ICameraDeviceUser".equals(method.getReturnType().getName());
        }
        return "connect".equals(method.getName()) && types.length == 7 && CLIENT.equals(types[0].getName())
                && types[1] == int.class && types[2] == int.class && types[3] == int.class
                && types[4] == boolean.class && ATTRIBUTION_STATE.equals(types[5].getName())
                && types[6] == int.class && "android.hardware.ICamera".equals(method.getReturnType().getName());
    }

    private static boolean isLegacyCharacteristics(Method method) {
        Class<?>[] types = method.getParameterTypes();
        return METADATA.equals(method.getReturnType().getName()) && types.length == 3
                && types[0] == String.class && types[1] == int.class
                && (types[2] == boolean.class || types[2] == int.class);
    }

    private static boolean isModernCharacteristics(Method method) {
        Class<?>[] types = method.getParameterTypes();
        return "getCameraCharacteristics".equals(method.getName())
                && METADATA.equals(method.getReturnType().getName()) && types.length == 5
                && types[0] == String.class && types[1] == int.class
                && (types[2] == int.class || COMPAT_INFO.equals(types[2].getName()))
                && ATTRIBUTION_STATE.equals(types[3].getName()) && types[4] == int.class;
    }

    private static boolean isModernWarmUp(Method method) {
        Class<?>[] types = method.getParameterTypes();
        return "warmUp".equals(method.getName()) && method.getReturnType() == void.class
                && types.length == 3 && types[0] == String.class
                && ATTRIBUTION_STATE.equals(types[1].getName()) && types[2] == int.class;
    }

    private static boolean isModernTorch(Method method) {
        Class<?>[] types = method.getParameterTypes();
        if ("setTorchMode".equals(method.getName())) {
            return method.getReturnType() == void.class && types.length == 5
                    && types[0] == String.class && types[1] == boolean.class
                    && IBinder.class.isAssignableFrom(types[2])
                    && ATTRIBUTION_STATE.equals(types[3].getName()) && types[4] == int.class;
        }
        if ("turnOnTorchWithStrengthLevel".equals(method.getName())) {
            return method.getReturnType() == void.class && types.length == 5
                    && types[0] == String.class && types[1] == int.class
                    && IBinder.class.isAssignableFrom(types[2])
                    && ATTRIBUTION_STATE.equals(types[3].getName()) && types[4] == int.class;
        }
        return "getTorchStrengthLevel".equals(method.getName()) && method.getReturnType() == int.class
                && types.length == 3 && types[0] == String.class
                && ATTRIBUTION_STATE.equals(types[1].getName()) && types[2] == int.class;
    }

    private static boolean isLegacyTorch(Method method) {
        String name = method.getName();
        Class<?>[] types = method.getParameterTypes();
        if ("setTorchMode".equals(name)) {
            return method.getReturnType() == void.class && types.length == 3 && types[0] == String.class && types[1] == boolean.class
                    && IBinder.class.isAssignableFrom(types[2]);
        }
        if ("turnOnTorchWithStrengthLevel".equals(name)) {
            return method.getReturnType() == void.class && types.length == 3 && types[0] == String.class && types[1] == int.class
                    && IBinder.class.isAssignableFrom(types[2]);
        }
        return "getTorchStrengthLevel".equals(name) && method.getReturnType() == int.class
                && types.length == 1 && types[0] == String.class;
    }

    private void record(Method method, String stage, String reason) {
        ServiceContractDiagnostics.record("Camera", method == null ? "attribution" : method.getName(), stage, reason);
    }

    private static final class LegacyConnect {
        final int packageIndex, uidIndex, pidIndex;
        private LegacyConnect(int packageIndex, int uidIndex, int pidIndex) {
            this.packageIndex = packageIndex; this.uidIndex = uidIndex; this.pidIndex = pidIndex;
        }
        static LegacyConnect resolve(Method method) {
            Class<?>[] types = method.getParameterTypes();
            String name = method.getName();
            if ("connectDevice".equals(name)
                    && "android.hardware.camera2.ICameraDeviceUser".equals(method.getReturnType().getName())
                    && types.length == 8
                    && CALLBACKS.equals(types[0].getName()) && types[1] == String.class
                    && types[2] == String.class && types[3] == String.class
                    && types[4] == int.class && types[5] == int.class
                    && types[6] == int.class && types[7] == boolean.class) return new LegacyConnect(2, 4, -1);
            if ("connect".equals(name) && "android.hardware.ICamera".equals(method.getReturnType().getName())
                    && types.length == 8 && CLIENT.equals(types[0].getName())
                    && types[1] == int.class && types[2] == String.class && types[3] == int.class
                    && types[4] == int.class && types[5] == int.class && types[6] == boolean.class
                    && types[7] == boolean.class) return new LegacyConnect(2, 3, 4);
            return null;
        }
    }

    private static final class ConstructorCache {
        final Method getKeysNeedingPermission;
        final Method writeValues;
        final Constructor<?> characteristicsConstructor;
        final Constructor<?> metadataCopyConstructor;
        private ConstructorCache(Method getKeysNeedingPermission, Method writeValues,
                Constructor<?> characteristicsConstructor, Constructor<?> metadataCopyConstructor) {
            this.getKeysNeedingPermission = getKeysNeedingPermission;
            this.writeValues = writeValues;
            this.characteristicsConstructor = characteristicsConstructor;
            this.metadataCopyConstructor = metadataCopyConstructor;
        }
        static ConstructorCache resolve(Class<?> metadata) throws ReflectiveOperationException {
            if (!METADATA.equals(metadata.getName())) throw new IllegalStateException("Unexpected camera metadata class");
            Class<?> characteristics = CameraCharacteristics.class;
            Method keys = characteristics.getMethod("getKeysNeedingPermission");
            Method write = metadata.getMethod("writeValues", int.class, byte[].class);
            Constructor<?> constructor = characteristics.getConstructor(metadata);
            Constructor<?> metadataCopy = metadata.getConstructor(metadata);
            return new ConstructorCache(keys, write, constructor, metadataCopy);
        }
    }
}
