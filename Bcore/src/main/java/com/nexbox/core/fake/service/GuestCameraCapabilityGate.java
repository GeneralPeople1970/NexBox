package com.nexbox.core.fake.service;

import android.hardware.camera2.CameraAccessException;
import android.content.pm.FeatureInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.system.OsConstants;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.utils.Slog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

public final class GuestCameraCapabilityGate {
    private static final String TAG = "GuestCameraCapabilityGate";
    private static final String CAMERA_MANAGER_GLOBAL =
            "android.hardware.camera2.CameraManager$CameraManagerGlobal";
    private static final String CAMERA_SERVICE_DESCRIPTOR = "android.hardware.ICameraService";
    private static final Set<Method> INSTALLED_METHODS = ConcurrentHashMap.newKeySet();
    private static final IBinder UNAVAILABLE_CAMERA_SERVICE_BINDER =
            new UnavailableCameraServiceBinder();
    private static volatile boolean cameraServiceAvailable;
    private static volatile boolean installAttempted;
    private static volatile boolean installComplete;
    private static volatile boolean cameraServiceBarrierReady;

    private GuestCameraCapabilityGate() { }

    public static void setCameraServiceAvailable(boolean available) {
        cameraServiceAvailable = available;
        if (available) cameraServiceBarrierReady = true;
        if (!available) {
            replaceUnavailableServiceManagerCache();
            if (installAttempted) {
                cameraServiceBarrierReady = clearCameraManagerState();
                if (!cameraServiceBarrierReady) {
                    installComplete = false;
                    ServiceContractDiagnostics.record("Camera", "GuestCameraCapabilityGate",
                            "partial", "unavailable_service_install_failed");
                }
            }
        }
    }

    public static boolean isCameraServiceAvailable() {
        return !NexBoxCore.get().isGuestProcess() || cameraServiceAvailable;
    }

    public static boolean isInstallComplete() {
        return installComplete;
    }

    public static synchronized void installForGuest() {
        if (!NexBoxCore.get().isGuestProcess() || installAttempted) return;
        installAttempted = true;

        boolean serviceLookups = installOptionalCapability(
                "ServiceManager", GuestCameraCapabilityGate::installServiceManagerHooks);
        boolean cameraManager = installOptionalCapability(
                "CameraManagerGlobal", GuestCameraCapabilityGate::installCameraManagerGlobalHooks);
        boolean cameraManagerApis = installOptionalCapability(
                "CameraManager", GuestCameraCapabilityGate::installCameraManagerApiHooks);
        boolean camera1 = installOptionalCapability(
                "Camera1", GuestCameraCapabilityGate::installLegacyCameraHooks);
        boolean packageFeatures = installOptionalCapability(
                "PackageManager", GuestCameraCapabilityGate::installPackageManagerHooks);
        cameraServiceBarrierReady = cameraServiceAvailable || installOptionalCapability(
                "CameraManagerGlobalCache", GuestCameraCapabilityGate::clearCameraManagerState);
        installComplete = serviceLookups && cameraManager && cameraManagerApis && camera1
                && packageFeatures && cameraServiceBarrierReady;

        ServiceContractDiagnostics.record("Camera", "GuestCameraCapabilityGate",
                installComplete ? "installed" : "partial",
                installComplete ? "guest_routes_controlled" : "framework_contract_incomplete");
        if (!installComplete) {
            Slog.w(TAG, "Guest camera capability gate is incomplete; non-camera guest startup continues");
        }
    }

    public static void recordGuestStartupFailure(Throwable failure) {
        cameraServiceAvailable = false;
        installComplete = false;
        cameraServiceBarrierReady = false;
        if (installAttempted) {
            cameraServiceBarrierReady = installOptionalCapability(
                    "CameraManagerGlobalCache", GuestCameraCapabilityGate::clearCameraManagerState);
        }
        recordCameraFailure("GuestCameraCapabilityGate", "partial",
                "framework_contract_incomplete",
                "Guest camera gate initialization failed; non-camera guest startup continues", failure);
    }

    private static boolean installOptionalCapability(String capability, CameraCapabilityInstaller installer) {
        try {
            return installer.install();
        } catch (RuntimeException | LinkageError failure) {
            recordCameraFailure(capability, "partial", "framework_contract_unavailable",
                    "Could not install optional guest camera capability: " + capability, failure);
            return false;
        }
    }

    private static void recordCameraFailure(String method, String state, String reason,
            String message, Throwable failure) {
        try {
            ServiceContractDiagnostics.record("Camera", method, state, reason);
        } catch (RuntimeException | LinkageError ignored) {
        }
        try {
            Slog.w(TAG, message, failure);
        } catch (RuntimeException | LinkageError ignored) {
        }
    }

    private interface CameraCapabilityInstaller {
        boolean install();
    }

    private static boolean installServiceManagerHooks() {
        Class<?> serviceManagerClass;
        try {
            serviceManagerClass = Class.forName("android.os.ServiceManager", false,
                    ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException failure) {
            return false;
        }
        boolean getServiceInstalled = false;
        boolean allMatchedLookupsInstalled = true;
        for (Method method : serviceManagerClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != IBinder.class
                    || !matchesParameters(method, String.class)
                    || !isServiceLookupMethod(method.getName())) continue;
            boolean installed = install(method, new XC_MethodHook(Integer.MAX_VALUE) {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    String serviceName = param.args == null || param.args.length != 1
                            ? null : (String) param.args[0];
                    if (GuestCameraCapabilityPolicy.blocksServiceLookup(
                            !cameraServiceAvailable, serviceName)) {
                        param.setResult(UNAVAILABLE_CAMERA_SERVICE_BINDER);
                    }
                }
            });
            if (!installed) allMatchedLookupsInstalled = false;
            if (installed && "getService".equals(method.getName())) getServiceInstalled = true;
        }
        return getServiceInstalled && allMatchedLookupsInstalled;
    }

    private static boolean isServiceLookupMethod(String methodName) {
        return "getService".equals(methodName) || "checkService".equals(methodName)
                || "waitForService".equals(methodName) || "waitForDeclaredService".equals(methodName)
                || "rawGetService".equals(methodName);
    }

    private static boolean replaceUnavailableServiceManagerCache() {
        try {
            Map<String, IBinder> cache = BRServiceManager.get().sCache();
            cache.put(GuestCameraCapabilityPolicy.CAMERA_SERVICE,
                    UNAVAILABLE_CAMERA_SERVICE_BINDER);
            return cache.get(GuestCameraCapabilityPolicy.CAMERA_SERVICE)
                    == UNAVAILABLE_CAMERA_SERVICE_BINDER;
        } catch (RuntimeException | LinkageError failure) {
            recordCameraFailure("ServiceManager", "partial", "unavailable_service_cache_failed",
                    "Could not replace the unavailable guest camera service cache entry", failure);
            return false;
        }
    }

    private static boolean installCameraManagerGlobalHooks() {
        Class<?> globalClass;
        try {
            globalClass = Class.forName(CAMERA_MANAGER_GLOBAL, false,
                    ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException failure) {
            ServiceContractDiagnostics.record("Camera", "CameraManagerGlobal", "unavailable",
                    "framework_class_missing");
            return false;
        }

        boolean serviceGetterInstalled = false;
        boolean cameraIdListInstalled = false;
        boolean cameraIdListNoLazyInstalled = false;
        boolean reconnectNoArgsInstalled = false;
        boolean reconnectResetListenerInstalled = false;
        boolean concurrentSessionGateInstalled = false;
        boolean availabilityCallbackGateInstalled = false;
        boolean torchCallbackGateInstalled = false;
        boolean cameraStateCallbacksInstalled = false;
        boolean allMatchedHooksInstalled = true;
        for (Method method : globalClass.getDeclaredMethods()) {
            XC_MethodHook callback = cameraManagerGlobalHook(method);
            if (callback == null) continue;
            if (!install(method, callback)) {
                allMatchedHooksInstalled = false;
                continue;
            }
            if (isGlobalServiceGetter(method)) {
                serviceGetterInstalled = true;
            } else if (isGlobalCameraIdList(method)) {
                if ("getCameraIdList".equals(method.getName())) {
                    cameraIdListInstalled = true;
                } else {
                    cameraIdListNoLazyInstalled = true;
                }
            } else if (isGlobalReconnect(method)) {
                if (method.getParameterCount() == 0) {
                    reconnectNoArgsInstalled = true;
                } else {
                    reconnectResetListenerInstalled = true;
                }
            } else if ("isConcurrentSessionConfigurationSupported".equals(method.getName())
                    && method.getReturnType() == Boolean.TYPE && method.getParameterCount() == 4) {
                concurrentSessionGateInstalled = true;
            } else if ("registerAvailabilityCallback".equals(method.getName())
                    && isCameraCallbackRegistration(method)) {
                availabilityCallbackGateInstalled = true;
            } else if ("registerTorchCallback".equals(method.getName())
                    && isCameraCallbackRegistration(method)) {
                torchCallbackGateInstalled = true;
            } else if (isCameraCallbackDelivery(method)) {
                cameraStateCallbacksInstalled = true;
            }
        }
        return allMatchedHooksInstalled && serviceGetterInstalled
                && cameraIdListInstalled && cameraIdListNoLazyInstalled
                && reconnectNoArgsInstalled && reconnectResetListenerInstalled
                && concurrentSessionGateInstalled
                && availabilityCallbackGateInstalled && torchCallbackGateInstalled
                && cameraStateCallbacksInstalled;
    }

    private static boolean installCameraManagerApiHooks() {
        Class<?> cameraManagerClass;
        try {
            cameraManagerClass = Class.forName("android.hardware.camera2.CameraManager", false,
                    ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException failure) {
            ServiceContractDiagnostics.record("Camera", "CameraManager", "unavailable",
                    "framework_class_missing");
            return false;
        }

        boolean cameraIdListInstalled = false;
        boolean characteristicsInstalled = false;
        boolean openRouteInstalled = false;
        boolean allMatchedHooksInstalled = true;
        for (Method method : cameraManagerClass.getDeclaredMethods()) {
            XC_MethodHook callback = cameraManagerApiHook(method);
            if (callback == null) continue;
            boolean installed = install(method, callback);
            if (!installed) allMatchedHooksInstalled = false;
            if (installed && "getCameraIdList".equals(method.getName())
                    && method.getReturnType() == String[].class
                    && method.getParameterCount() == 0) {
                cameraIdListInstalled = true;
            } else if (installed && "getCameraCharacteristics".equals(method.getName())
                    && "android.hardware.camera2.CameraCharacteristics"
                    .equals(method.getReturnType().getName())) {
                characteristicsInstalled = true;
            } else if (installed && ("openCameraImpl".equals(method.getName())
                    || "openCameraDeviceUserAsync".equals(method.getName()))) {
                openRouteInstalled = true;
            }
        }
        return allMatchedHooksInstalled && cameraIdListInstalled && characteristicsInstalled
                && openRouteInstalled;
    }

    private static XC_MethodHook cameraManagerApiHook(Method method) {
        String name = method.getName();
        Class<?> returnType = method.getReturnType();
        if (("getCameraIdList".equals(name) || "getCameraIdListNoLazy".equals(name))
                && returnType == String[].class && method.getParameterCount() == 0) {
            return returnUnavailableValue(new String[0]);
        }
        if ("getConcurrentCameraIds".equals(name) && returnType == Set.class
                && method.getParameterCount() == 0) {
            return returnUnavailableValue(Collections.emptySet());
        }
        if ("getCameraCharacteristics".equals(name)
                && "android.hardware.camera2.CameraCharacteristics".equals(returnType.getName())) {
            return unavailableCameraAccess();
        }
        if ("openCameraImpl".equals(name) || "openCameraDeviceUserAsync".equals(name)) {
            return unavailableOpenCamera(method);
        }
        if ("getCameraExtensionCharacteristics".equals(name)
                && "android.hardware.camera2.CameraExtensionCharacteristics"
                .equals(returnType.getName())) {
            return unavailableCameraAccess();
        }
        if (isCameraManagerServiceOperation(method)) {
            return unavailableCameraAccessForManagerOperation(method);
        }
        if ("getCameraService".equals(name)
                && CAMERA_SERVICE_DESCRIPTOR.equals(returnType.getName())
                && method.getParameterCount() == 0) {
            return returnUnavailableValue(null);
        }
        if ("isCameraServiceDisabled".equals(name) && returnType == Boolean.TYPE
                && method.getParameterCount() == 0) {
            return returnUnavailableValue(Boolean.TRUE);
        }
        if ("isHiddenPhysicalCamera".equals(name) && Modifier.isStatic(method.getModifiers())
                && returnType == Boolean.TYPE && matchesParameters(method, String.class)) {
            return returnUnavailableValue(Boolean.FALSE);
        }
        if ("reportExtensionSessionStats".equals(name)
                && Modifier.isStatic(method.getModifiers()) && returnType == String.class
                && method.getParameterCount() == 1) {
            return returnUnavailableValue("");
        }
        return null;
    }

    private static boolean isCameraManagerServiceOperation(Method method) {
        String name = method.getName();
        if ("getTorchStrengthLevel".equals(name)) {
            return method.getReturnType() == Integer.TYPE;
        }
        if ("setTorchMode".equals(name) || "turnOnTorchWithStrengthLevel".equals(name)
                || "injectCamera".equals(name) || "warmUp".equals(name)
                || "injectSessionParams".equals(name)) {
            return method.getReturnType() == Void.TYPE;
        }
        return false;
    }

    private static XC_MethodHook unavailableOpenCamera(Method method) {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Class<?>[] parameterTypes = method.getParameterTypes();
                if (param.args != null && param.args.length > 0
                        && parameterTypes[0] == String.class && param.args[0] == null) {
                    param.setThrowable(new IllegalArgumentException("cameraId was null"));
                    return;
                }
                for (int index = 0; index < parameterTypes.length; index++) {
                    if ("android.hardware.camera2.CameraDevice$StateCallback"
                            .equals(parameterTypes[index].getName())
                            && (param.args == null || param.args[index] == null)) {
                        param.setThrowable(new IllegalArgumentException("callback was null"));
                        return;
                    }
                }
                if (!cameraServiceAvailable) {
                    param.setThrowable(new CameraAccessException(
                            CameraAccessException.CAMERA_DISCONNECTED,
                            "Camera service is currently unavailable."));
                }
            }
        };
    }

    private static XC_MethodHook unavailableCameraAccessForManagerOperation(Method method) {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length > 0
                        && method.getParameterTypes()[0] == String.class && param.args[0] == null
                        && ("setTorchMode".equals(method.getName())
                        || "turnOnTorchWithStrengthLevel".equals(method.getName())
                        || "getTorchStrengthLevel".equals(method.getName()))) {
                    param.setThrowable(new IllegalArgumentException("cameraId was null"));
                } else if (!cameraServiceAvailable) {
                    param.setThrowable(new CameraAccessException(
                            CameraAccessException.CAMERA_DISCONNECTED,
                            "Camera service is currently unavailable."));
                }
            }
        };
    }

    private static XC_MethodHook cameraManagerGlobalHook(Method method) {
        String name = method.getName();
        Class<?> returnType = method.getReturnType();
        if (isGlobalServiceGetter(method)) {
            return returnUnavailableValue(null);
        }
        if (isGlobalReconnect(method)) {
            return returnUnavailableValue(null);
        }
        if (isGlobalCameraIdList(method)) {
            return returnUnavailableValue(new String[0]);
        }
        if ("getConcurrentCameraIds".equals(name)
                && returnType == Set.class && matchesParameters(method, Integer.TYPE, Integer.TYPE)) {
            return returnUnavailableValue(Collections.emptySet());
        }
        if ("cameraIdHasConcurrentStreams".equals(name)
                && returnType == Boolean.TYPE
                && matchesParameterNames(method, "java.lang.String", "int", "int")) {
            return returnUnavailableValue(Boolean.FALSE);
        }
        if ("isConcurrentSessionConfigurationSupported".equals(name)
                && returnType == Boolean.TYPE && method.getParameterCount() == 4) {
            return returnUnavailableValue(Boolean.FALSE);
        }
        if (returnType == Void.TYPE && isCameraCallbackRegistration(method)) {
            return returnUnavailableValue(null);
        }
        if (returnType == Void.TYPE && isCameraCallbackDelivery(method)) {
            return returnUnavailableValue(null);
        }
        if (isCameraServiceOperation(method)) {
            return unavailableCameraAccess();
        }
        return null;
    }

    private static boolean isCameraCallbackRegistration(Method method) {
        String name = method.getName();
        if ("registerAvailabilityCallback".equals(name)) {
            return matchesParameterNames(method,
                    "android.hardware.camera2.CameraManager$AvailabilityCallback",
                    "java.util.concurrent.Executor", "boolean", "int", "int");
        }
        if ("registerTorchCallback".equals(name)) {
            return matchesParameterNames(method,
                    "android.hardware.camera2.CameraManager$TorchCallback",
                    "java.util.concurrent.Executor", "int", "int");
        }
        return false;
    }

    private static boolean isCameraCallbackDelivery(Method method) {
        String name = method.getName();
        return method.getReturnType() == Void.TYPE
                && ("onStatusChanged".equals(name)
                || "onPhysicalCameraStatusChanged".equals(name)
                || "onTorchStatusChanged".equals(name)
                || "onTorchStrengthLevelChanged".equals(name)
                || "onCameraAccessPrioritiesChanged".equals(name)
                || "onCameraOpened".equals(name)
                || "onCameraOpenedInSharedMode".equals(name)
                || "onCameraClosed".equals(name)
                || "onCameraClosedInSharedMode".equals(name));
    }

    private static boolean isCameraServiceOperation(Method method) {
        String name = method.getName();
        if ("setTorchMode".equals(name)) {
            return method.getReturnType() == Void.TYPE && matchesParameterNames(method,
                    "java.lang.String", "boolean", "android.content.AttributionSourceState", "int");
        }
        if ("turnOnTorchWithStrengthLevel".equals(name)) {
            return method.getReturnType() == Void.TYPE && matchesParameterNames(method,
                    "java.lang.String", "int", "android.content.AttributionSourceState", "int");
        }
        if ("getTorchStrengthLevel".equals(name) || "warmUp".equals(name)) {
            String expectedReturn = "warmUp".equals(name) ? "void" : "int";
            return expectedReturn.equals(method.getReturnType().getName())
                    && matchesParameterNames(method,
                    "java.lang.String", "android.content.AttributionSourceState", "int");
        }
        if ("injectSessionParams".equals(name)) {
            return method.getReturnType() == Void.TYPE && matchesParameterNames(method,
                    "java.lang.String", "android.hardware.camera2.CaptureRequest");
        }
        return false;
    }

    private static boolean isGlobalServiceGetter(Method method) {
        return "getCameraService".equals(method.getName()) && method.getParameterCount() == 0
                && "android.hardware.ICameraService".equals(method.getReturnType().getName());
    }

    private static boolean isGlobalReconnect(Method method) {
        if (!"connectCameraServiceLocked".equals(method.getName())
                || method.getReturnType() != Void.TYPE) return false;
        Class<?>[] parameters = method.getParameterTypes();
        return parameters.length == 0
                || parameters.length == 1 && parameters[0] == Boolean.TYPE;
    }

    private static boolean isGlobalCameraIdList(Method method) {
        String name = method.getName();
        return ("getCameraIdList".equals(name) || "getCameraIdListNoLazy".equals(name))
                && method.getReturnType() == String[].class
                && matchesParameters(method, Integer.TYPE, Integer.TYPE);
    }

    private static boolean matchesParameters(Method method, Class<?>... expected) {
        Class<?>[] actual = method.getParameterTypes();
        if (actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (actual[index] != expected[index]) return false;
        }
        return true;
    }

    private static boolean matchesParameterNames(Method method, String... expected) {
        Class<?>[] actual = method.getParameterTypes();
        if (actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index].getName())) return false;
        }
        return true;
    }

    private static XC_MethodHook returnUnavailableValue(Object value) {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!cameraServiceAvailable) param.setResult(value);
            }
        };
    }

    private static XC_MethodHook unavailableCameraAccess() {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (!cameraServiceAvailable) {
                    param.setThrowable(new CameraAccessException(
                            CameraAccessException.CAMERA_DISCONNECTED,
                            "Camera service is currently unavailable."));
                }
            }
        };
    }

    private static boolean installLegacyCameraHooks() {
        Class<?> cameraClass;
        try {
            cameraClass = Class.forName("android.hardware.Camera", false,
                    ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException failure) {
            return false;
        }

        boolean countInstalled = false;
        boolean infoInstalled = false;
        boolean setupInstalled = false;
        boolean publicCountInstalled = false;
        boolean publicCountForContextInstalled = false;
        boolean publicInfoForContextInstalled = false;
        boolean publicOpenForContextInstalled = false;
        boolean publicOpenWithoutIdInstalled = false;
        for (Method method : cameraClass.getDeclaredMethods()) {
            String name = method.getName();
            Class<?> result = method.getReturnType();
            if ("_getNumberOfCameras".equals(name) && Modifier.isStatic(method.getModifiers())
                    && Modifier.isNative(method.getModifiers()) && result == Integer.TYPE
                    && matchesParameterNames(method, "android.os.Parcel", "int")) {
                countInstalled |= install(method, returnUnavailableValue(
                        GuestCameraCapabilityPolicy.legacyCameraCount(true)));
            } else if ("_getCameraInfo".equals(name) && Modifier.isStatic(method.getModifiers())
                    && Modifier.isNative(method.getModifiers()) && result == Void.TYPE
                    && matchesParameterNames(method, "int", "android.hardware.CameraCompatibilityInfo",
                    "android.os.Parcel", "int", "android.hardware.Camera$CameraInfo")) {
                infoInstalled |= install(method, invalidLegacyCameraInfo());
            } else if ("native_setup".equals(name) && !Modifier.isStatic(method.getModifiers())
                    && Modifier.isNative(method.getModifiers()) && result == Integer.TYPE) {
                setupInstalled |= install(method,
                        rejectLegacyCamera1Setup());
            } else if ("getNumberOfCameras".equals(name)
                    && Modifier.isStatic(method.getModifiers()) && result == Integer.TYPE
                    && method.getParameterCount() == 0) {
                publicCountInstalled |= install(method, returnUnavailableValue(0));
            } else if ("getNumberOfCameras".equals(name)
                    && Modifier.isStatic(method.getModifiers()) && result == Integer.TYPE
                    && matchesParameterNames(method, "android.content.Context")) {
                publicCountForContextInstalled |= install(method, returnUnavailableValue(0));
            } else if ("getCameraInfo".equals(name)
                    && Modifier.isStatic(method.getModifiers()) && result == Void.TYPE
                    && matchesParameterNames(method, "int", "android.content.Context",
                    "android.hardware.CameraCompatibilityInfo",
                    "android.hardware.Camera$CameraInfo")) {
                publicInfoForContextInstalled |= install(method, invalidLegacyCameraInfo());
            } else if ("open".equals(name) && Modifier.isStatic(method.getModifiers())
                    && cameraClass.isAssignableFrom(result)
                    && matchesParameterNames(method, "int", "android.content.Context",
                    "android.hardware.CameraCompatibilityInfo")) {
                publicOpenForContextInstalled |= install(method, rejectLegacyCamera1Open(false));
            } else if ("open".equals(name) && Modifier.isStatic(method.getModifiers())
                    && cameraClass.isAssignableFrom(result) && method.getParameterCount() == 0) {
                publicOpenWithoutIdInstalled |= install(method, rejectLegacyCamera1Open(true));
            }
        }
        boolean countPathInstalled = countInstalled
                || publicCountInstalled && publicCountForContextInstalled;
        boolean infoPathInstalled = infoInstalled || publicInfoForContextInstalled;
        boolean openPathInstalled = setupInstalled || publicOpenForContextInstalled;
        boolean noIdOpenPathInstalled = publicCountInstalled || publicOpenWithoutIdInstalled;
        return countPathInstalled && infoPathInstalled && openPathInstalled
                && noIdOpenPathInstalled;
    }

    private static XC_MethodHook rejectLegacyCamera1Open(boolean noCameraId) {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!GuestCameraCapabilityPolicy.rejectLegacyCamera1Open(
                        NexBoxCore.get().isGuestProcess(), false)) {
                    return;
                }
                ServiceContractDiagnostics.record("Camera", "Camera1.open",
                        "rejected", "guest_camera1_backend_unavailable");
                if (noCameraId) {
                    param.setResult(null);
                } else {
                    param.setThrowable(new RuntimeException("Camera initialization failed"));
                }
            }
        };
    }

    private static XC_MethodHook rejectLegacyCamera1Setup() {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                int setupResult = GuestCameraCapabilityPolicy.legacyCamera1SetupResult(
                        NexBoxCore.get().isGuestProcess(), false);
                if (setupResult == Integer.MIN_VALUE) return;
                ServiceContractDiagnostics.record("Camera", "native_setup",
                        "rejected", "guest_camera1_backend_unavailable");
                param.setResult(setupResult);
            }
        };
    }

    private static boolean installPackageManagerHooks() {
        Class<?> managerClass;
        try {
            managerClass = Class.forName("android.app.ApplicationPackageManager", false,
                    ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException failure) {
            return false;
        }
        boolean singleFeature = false;
        boolean versionedFeature = false;
        boolean availableFeatures = false;
        for (Method method : managerClass.getDeclaredMethods()) {
            if ("hasSystemFeature".equals(method.getName())
                    && method.getReturnType() == Boolean.TYPE
                    && matchesParameters(method, String.class)) {
                singleFeature |= install(method, filterCameraFeature());
            } else if ("hasSystemFeature".equals(method.getName())
                    && method.getReturnType() == Boolean.TYPE
                    && matchesParameters(method, String.class, Integer.TYPE)) {
                versionedFeature |= install(method, filterCameraFeature());
            } else if ("getSystemAvailableFeatures".equals(method.getName())
                    && "[Landroid.content.pm.FeatureInfo;".equals(method.getReturnType().getName())
                    && method.getParameterCount() == 0) {
                availableFeatures |= install(method, filterCameraFeatures());
            }
        }
        return singleFeature && versionedFeature && availableFeatures;
    }

    private static XC_MethodHook filterCameraFeature() {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                String name = param.args == null || param.args.length == 0
                        ? null : (String) param.args[0];
                if (GuestCameraCapabilityPolicy.hidesSystemFeature(!cameraServiceAvailable, name)) {
                    param.setResult(Boolean.FALSE);
                }
            }
        };
    }

    private static XC_MethodHook filterCameraFeatures() {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (cameraServiceAvailable || !(param.getResult() instanceof FeatureInfo[])) return;
                FeatureInfo[] features = (FeatureInfo[]) param.getResult();
                ArrayList<FeatureInfo> filtered = new ArrayList<>(features.length);
                for (FeatureInfo feature : features) {
                    if (feature == null || !GuestCameraCapabilityPolicy.hidesSystemFeature(
                            true, feature.name)) filtered.add(feature);
                }
                param.setResult(filtered.toArray(new FeatureInfo[0]));
            }
        };
    }

    private static XC_MethodHook invalidLegacyCameraInfo() {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!cameraServiceAvailable) {
                    param.setThrowable(new IllegalArgumentException("cameraId out of range"));
                }
            }
        };
    }

    private static boolean install(Method method, XC_MethodHook callback) {
        synchronized (INSTALLED_METHODS) {
            if (INSTALLED_METHODS.contains(method)) return true;
            try {
                XposedBridge.hookMethod(method, callback);
                INSTALLED_METHODS.add(method);
                return true;
            } catch (RuntimeException | LinkageError failure) {
                recordCameraFailure(method.getName(), "unavailable", "framework_hook_install_failed",
                        "Could not install guest camera method gate: " + method.getName(), failure);
                return false;
            }
        }
    }

    private static boolean clearCameraManagerState() {
        boolean serviceReplaced = false;
        try {
            Class<?> globalClass = Class.forName(CAMERA_MANAGER_GLOBAL, false,
                    ClassLoader.getSystemClassLoader());
            Method getter = globalClass.getDeclaredMethod("get");
            getter.setAccessible(true);
            Object global = getter.invoke(null);
            Field lockField = exactInstanceField(globalClass, "mLock");
            Field serviceField = exactInstanceField(globalClass, "mCameraService");
            Object lock = lockField.get(global);
            synchronized (lock) {
                Object unavailableService = createUnavailableCameraService();
                serviceField.set(global, unavailableService);
                serviceReplaced = serviceField.get(global) == unavailableService;
                if (!serviceReplaced) {
                    throw new IllegalStateException("Unavailable camera service read-back failed");
                }
                try {
                    clearCollection(globalClass, global, "mDeviceStatus");
                    clearCollection(globalClass, global, "mUnavailablePhysicalDevices");
                    clearCollection(globalClass, global, "mOpenedDevices");
                    clearCollection(globalClass, global, "mConcurrentCameraIdCombinations");
                    clearCollection(globalClass, global, "mCallbackMap");
                    clearCollection(globalClass, global, "mTorchStatus");
                    clearCollection(globalClass, global, "mTorchCallbackMap");
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    recordCameraFailure("CameraManagerGlobal", "partial", "cached_state_clear_failed",
                            "Could not clear all cached guest camera state", failure);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            recordCameraFailure("CameraManagerGlobal", "unavailable",
                    "unavailable_service_install_failed",
                    "Could not replace cached guest camera service", failure);
        }
        return serviceReplaced;
    }

    private static Object createUnavailableCameraService() throws ClassNotFoundException {
        ClassLoader proxyClassLoader = GuestCameraCapabilityGate.class.getClassLoader();
        Class<?> serviceInterface = Class.forName(
                CAMERA_SERVICE_DESCRIPTOR, false, proxyClassLoader);
        return Proxy.newProxyInstance(proxyClassLoader, new Class<?>[] {serviceInterface},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        if ("toString".equals(method.getName())) return "UnavailableCameraService";
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(method.getName())) {
                            return proxy == (args == null || args.length == 0 ? null : args[0]);
                        }
                    }
                    if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0) {
                        return UNAVAILABLE_CAMERA_SERVICE_BINDER;
                    }
                    throw new RemoteException("Camera service is unavailable in this guest process");
                });
    }

    private static final class UnavailableCameraServiceBinder extends Binder {
        private UnavailableCameraServiceBinder() {
            attachInterface(null, CAMERA_SERVICE_DESCRIPTOR);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == IBinder.INTERFACE_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            if (reply == null || (flags & IBinder.FLAG_ONEWAY) != 0) return false;
            reply.writeException(new RemoteException(
                    "Camera service is unavailable in this guest process"));
            return true;
        }
    }

    private static void clearCollection(Class<?> owner, Object instance, String fieldName)
            throws ReflectiveOperationException {
        Field field = exactInstanceField(owner, fieldName);
        Object value = field.get(instance);
        if (value instanceof Map<?, ?>) ((Map<?, ?>) value).clear();
        else if (value instanceof Collection<?>) ((Collection<?>) value).clear();
        else if (value instanceof Set<?>) ((Set<?>) value).clear();
        else if (value != null) throw new IllegalStateException("Unexpected camera state field type");
    }

    private static Field exactInstanceField(Class<?> owner, String fieldName)
            throws ReflectiveOperationException {
        Field field;
        try {
            field = owner.getDeclaredField(fieldName);
        } catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            field = null;
            for (Field candidate : HiddenApiBypass.getInstanceFields(owner)) {
                if (fieldName.equals(candidate.getName())) {
                    field = candidate;
                    break;
                }
            }
            if (field == null) throw new NoSuchFieldException(owner.getName() + "." + fieldName);
        }
        if (field.getDeclaringClass() != owner || Modifier.isStatic(field.getModifiers())) {
            throw new IllegalStateException("Unexpected camera state field " + fieldName);
        }
        try { field.setAccessible(true); }
        catch (SecurityException ordinaryFailure) {
            Field bypass = HiddenApiBypass.getInstanceFields(owner).stream()
                    .filter(candidate -> fieldName.equals(candidate.getName()))
                    .findFirst().orElseThrow(() -> ordinaryFailure);
            field = bypass;
        }
        return field;
    }
}
