package com.nexbox.core.fake.service;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertisingSetCallback;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.os.Handler;
import android.os.Looper;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.utils.Slog;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

public final class BluetoothGuestCapabilityGate {
    private static final String TAG = "BluetoothGuestCapabilityGate";
    private static final int BLUETOOTH_ACCESS_UNKNOWN = 0;
    private static final Set<Method> INSTALLED_METHODS = ConcurrentHashMap.newKeySet();
    private static volatile boolean installAttempted;
    private static volatile boolean installComplete;
    private static volatile boolean denyBluetoothServiceGetter;
    private static volatile boolean denyGattServiceGetter;
    private static volatile boolean denyScanServiceGetter;
    private static volatile boolean denyAdvertiseServiceGetter;
    private static volatile boolean bluetoothServiceGetterInstalled;
    private static volatile boolean gattServiceGetterInstalled;
    private static volatile boolean scanServiceGetterInstalled;
    private static volatile boolean advertiseServiceGetterInstalled;

    private BluetoothGuestCapabilityGate() { }

    public static synchronized void installForGuest() {
        if (!NexBoxCore.get().isGuestProcess() || installAttempted) return;
        installAttempted = true;
        boolean managerService = BluetoothManagerGuestBinderProxy.installForGuest();
        boolean scanner = installClass(BluetoothLeScanner.class);
        boolean advertiser = installClass(BluetoothLeAdvertiser.class);
        boolean device = installClass(BluetoothDevice.class);
        boolean gatt = installClass(BluetoothGatt.class);
        boolean gattServer = installClass(BluetoothGattServer.class);
        boolean manager = installClass(BluetoothManager.class);
        boolean adapter = installClass(BluetoothAdapter.class);
        boolean socket = installClass(BluetoothSocket.class);
        boolean serverSocket = installClass(BluetoothServerSocket.class);
        installServiceGetterFallbacks();
        installComplete = managerService && scanner && advertiser && device && gatt && gattServer
                && manager && adapter && socket && serverSocket;
        denyScanServiceGetter = true;
        denyAdvertiseServiceGetter = true;
        denyBluetoothServiceGetter = true;
        denyGattServiceGetter = true;
        if (!scanner) recordGetterDenial("getBluetoothScan", scanServiceGetterInstalled);
        if (!advertiser) {
            recordGetterDenial("getBluetoothAdvertise", advertiseServiceGetterInstalled);
        }
        if (!device) recordGetterDenial("getBluetoothService", bluetoothServiceGetterInstalled);
        if (!device || !gatt || !gattServer || !manager) {
            recordGetterDenial("getBluetoothGatt", gattServiceGetterInstalled);
        }
        ServiceContractDiagnostics.record("Bluetooth", "GuestCapabilityGate",
                installComplete ? "installed" : "partial",
                installComplete ? "guest_known_manager_and_framework_gates_installed"
                        : managerService ? "framework_contract_incomplete"
                        : "manager_service_proxy_unavailable");
        if (!installComplete) {
            Slog.w(TAG, "Bluetooth guest route gate is incomplete; some routes may remain open");
        }
    }

    public static boolean isInstallComplete() {
        return installComplete;
    }

    private static void installServiceGetterFallbacks() {
        bluetoothServiceGetterInstalled = installServiceGetterFallback("getBluetoothService");
        gattServiceGetterInstalled = installServiceGetterFallback("getBluetoothGatt");
        scanServiceGetterInstalled = installServiceGetterFallback("getBluetoothScan");
        advertiseServiceGetterInstalled = installServiceGetterFallback("getBluetoothAdvertise");
        installServiceGetterFallback("getBluetoothManager");
        installServiceGetterFallback("getDistanceMeasurement");
    }

    private static boolean installServiceGetterFallback(String name) {
        boolean matched = false;
        try {
            for (Method method : BluetoothAdapter.class.getDeclaredMethods()) {
                if (!name.equals(method.getName())) continue;
                matched = true;
                if (!BluetoothGuestCapabilityPolicy.isServiceGetter(
                        BluetoothAdapter.class.getName(), method.getName(),
                        method.getReturnType().getName(), parameterNames(method))) {
                    continue;
                }
                return install(method, new XC_MethodHook(Integer.MAX_VALUE) {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!NexBoxCore.get().isGuestProcess()
                                || !shouldDenyBluetoothServiceGetter(param.method.getName())) return;
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_hidden_bluetooth_binder_unavailable");
                        param.setResult(null);
                    }
                });
            }
        } catch (Throwable failure) {
            ServiceContractDiagnostics.record("Bluetooth", name, "unavailable",
                    "service_getter_inspection_failed");
            Slog.w(TAG, "Could not inspect Bluetooth service getter: " + name, failure);
            return false;
        }
        ServiceContractDiagnostics.record("Bluetooth", name, "unavailable",
                matched ? "service_getter_signature_unsupported" : "service_getter_signature_missing");
        return false;
    }

    private static boolean shouldDenyBluetoothServiceGetter(String name) {
        switch (name) {
            case "getBluetoothService":
                return denyBluetoothServiceGetter;
            case "getBluetoothGatt":
                return denyGattServiceGetter;
            case "getBluetoothScan":
                return denyScanServiceGetter;
            case "getBluetoothAdvertise":
                return denyAdvertiseServiceGetter;
            case "getBluetoothManager":
            case "getDistanceMeasurement":
                return true;
            default:
                return false;
        }
    }

    private static void recordGetterDenial(String getter, boolean installed) {
        ServiceContractDiagnostics.record("Bluetooth", getter,
                installed ? "denied" : "unavailable",
                installed ? "raw_service_getter_blocked"
                        : "service_getter_fallback_install_failed");
    }

    private static boolean installClass(Class<?> owner) {
        boolean matched = false;
        boolean complete = true;
        try {
            for (Method method : owner.getDeclaredMethods()) {
                String ownerName = owner.getName();
                String[] parameterNames = new String[method.getParameterTypes().length];
                for (int index = 0; index < parameterNames.length; index++) {
                    parameterNames[index] = method.getParameterTypes()[index].getName();
                }
                if (!BluetoothGuestCapabilityPolicy.isGatedApi(ownerName, method.getName(),
                        method.getReturnType().getName(), parameterNames)) {
                    continue;
                }
                matched = true;
                BluetoothGuestCapabilityPolicy.Operation operation =
                        BluetoothGuestCapabilityPolicy.classify(ownerName, method.getName(),
                                method.getReturnType().getName(), parameterNames);
                if (operation == BluetoothGuestCapabilityPolicy.Operation.NONE) {
                    ServiceContractDiagnostics.record("Bluetooth", method.getName(),
                            "unavailable", "gated_method_unclassified");
                    complete = false;
                    continue;
                }
                if (!install(method, registrationHook(operation))) complete = false;
            }
        } catch (Throwable failure) {
            ServiceContractDiagnostics.record("Bluetooth", owner.getSimpleName(),
                    "unavailable", "framework_method_enumeration_failed");
            Slog.w(TAG, "Could not inspect Bluetooth framework API: " + owner.getSimpleName(),
                    failure);
            return false;
        }
        if (!matched) {
            ServiceContractDiagnostics.record("Bluetooth", owner.getSimpleName(), "unavailable",
                    "gated_methods_missing");
            return false;
        }
        return complete;
    }

    private static XC_MethodHook registrationHook(
            BluetoothGuestCapabilityPolicy.Operation operation) {
        return new XC_MethodHook(Integer.MAX_VALUE) {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (!NexBoxCore.get().isGuestProcess()) return;
                switch (operation) {
                    case SCAN_CALLBACK:
                        rejectScanCallback(param);
                        return;
                    case SCAN_PENDING_INTENT:
                        rejectPendingIntentScan(param);
                        return;
                    case LEGACY_SCAN:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_ble_scan_backend_unavailable");
                        param.setResult(Boolean.FALSE);
                        return;
                    case DISCOVERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_discovery_unavailable");
                        param.setResult(Boolean.FALSE);
                        return;
                    case ADVERTISE_CALLBACK:
                        rejectLegacyAdvertisement(param);
                        return;
                    case ADVERTISE_SET:
                        rejectAdvertisingSet(param);
                        return;
                    case GATT_CONNECT:
                        if (validateGattClientArguments(param)) param.setResult(null);
                        return;
                    case GATT_RECONNECT:
                    case GATT_SERVER_CONNECT:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_gatt_backend_unavailable");
                        param.setResult(Boolean.FALSE);
                        return;
                    case GATT_SERVER:
                        if (validateGattServerArguments(param)) param.setResult(null);
                        return;
                    case BONDED_DEVICE_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_backend_unavailable");
                        param.setResult(Collections.emptySet());
                        return;
                    case CONNECTED_DEVICE_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_backend_unavailable");
                        param.setResult(Collections.emptyList());
                        return;
                    case DEVICE_CONNECTION_QUERY:
                    case PROFILE_CONNECTION_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_backend_unavailable");
                        param.setResult(android.bluetooth.BluetoothProfile.STATE_DISCONNECTED);
                        return;
                    case DEVICE_IDENTITY_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_device_identity_unavailable");
                        param.setResult(deviceIdentityValue(param.method.getName()));
                        return;
                    case DEVICE_METADATA_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_device_metadata_unavailable");
                        param.setResult(deviceMetadataValue(param.method.getName()));
                        return;
                    case DEVICE_PERMISSION_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_device_permission_unavailable");
                        param.setResult(BLUETOOTH_ACCESS_UNKNOWN);
                        return;
                    case DEVICE_DETAIL_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_device_detail_unavailable");
                        param.setResult(deviceDetailValue(param.method.getName()));
                        return;
                    case ADAPTER_DETAIL_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_adapter_detail_unavailable");
                        param.setResult(adapterDetailValue(param.method.getName()));
                        return;
                    case ADAPTER_BACKEND_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_adapter_backend_unavailable");
                        param.setResult(-1);
                        return;
                    case SCAN_PENDING_INTENT_STOP:
                        if (param.args == null || param.args.length != 1
                                || param.args[0] == null) {
                            param.setThrowable(new IllegalArgumentException(
                                    "callbackIntent is null"));
                            return;
                        }
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_ble_scan_owner_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth scan owner is unavailable in this guest"));
                        return;
                    case CALLBACK_CLEANUP:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "defaulted", "guest_ble_scan_callback_owner_unavailable");
                        param.setResult(null);
                        return;
                    case DEVICE_PAIRING_MUTATION:
                        if ("createBondOutOfBand".equals(param.method.getName())
                                && param.args != null && param.args.length == 3
                                && param.args[1] == null && param.args[2] == null) {
                            param.setThrowable(new IllegalArgumentException(
                                    "One or both OOB data arguments must be non-null"));
                            return;
                        }
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_pairing_unavailable");
                        param.setResult(Boolean.FALSE);
                        return;
                    case DEVICE_METADATA_MUTATION:
                        if (param.args != null && param.args.length == 1
                                && param.args[0] instanceof String
                                && ((String) param.args[0]).isEmpty()) {
                            param.setThrowable(new IllegalArgumentException("alias cannot be empty"));
                            return;
                        }
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_mutation_unsupported");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth device mutation backend is unavailable in this guest"));
                        return;
                    case HOST_STATE_MUTATION:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_host_bluetooth_state_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth host state is not virtualized in this guest"));
                        return;
                    case CLASSIC_TRANSPORT:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_classic_transport_backend_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth classic transport is unavailable in this guest"));
                        return;
                    case CLASSIC_SERVER_BACKEND:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_classic_server_backend_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth RFCOMM server backend is unavailable in this guest"));
                        return;
                    case SOCKET_CONNECT:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_classic_transport_backend_unavailable");
                        param.setThrowable(new java.io.IOException(
                                "Bluetooth classic transport is unavailable in this guest"));
                        return;
                    case ACTIVE_DEVICE_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_backend_unavailable");
                        param.setResult(Collections.emptyList());
                        return;
                    case ADAPTER_IDENTITY_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_adapter_identity_unavailable");
                        param.setResult("getAddress".equals(param.method.getName())
                                ? "02:00:00:00:00:00" : null);
                        return;
                    case PROFILE_PROXY_REGISTRATION:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_profile_backend_unavailable");
                        param.setResult(Boolean.FALSE);
                        return;
                    case ADAPTER_CONNECTION_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_connection_state_unavailable");
                        param.setResult(BluetoothAdapter.STATE_DISCONNECTED);
                        return;
                    case ADAPTER_RADIO_STATE_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "filtered", "guest_bluetooth_radio_state_unavailable");
                        param.setResult("boolean".equals(((Method) param.method).getReturnType().getName())
                                ? Boolean.FALSE : BluetoothAdapter.STATE_OFF);
                        return;
                    case OOB_DATA_REQUEST:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_pairing_backend_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth pairing data is unavailable in this guest"));
                        return;
                    case HCI_VENDOR_COMMAND:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_hardware_command_unavailable");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth hardware commands are unavailable in this guest"));
                        return;
                    case UNSUPPORTED_MUTATION:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "guest_bluetooth_mutation_unsupported");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth device mutation backend is unavailable in this guest"));
                        return;
                    case UNSUPPORTED_REGISTRATION:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "unsupported_registration_signature");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth registration backend is unavailable in this guest"));
                        return;
                    case UNSUPPORTED_QUERY:
                        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                                "rejected", "unsupported_query_signature");
                        param.setThrowable(new UnsupportedOperationException(
                                "Bluetooth device data is unavailable in this guest"));
                        return;
                    default:
                        return;
                }
            }
        };
    }

    private static void rejectScanCallback(XC_MethodHook.MethodHookParam param) throws Throwable {
        ScanCallback callback = findArgument(param, ScanCallback.class);
        if (callback == null) {
            ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                    "rejected", "scan_callback_unavailable");
            param.setThrowable(new IllegalArgumentException("callback is null"));
            return;
        }
        if ("startScan".equals(param.method.getName())
                || "startScanFromSource".equals(param.method.getName())) {
            String[] types = parameterNames((Method) param.method);
            if (hasType(types, "android.bluetooth.le.ScanSettings")
                    && argumentForType(param, "android.bluetooth.le.ScanSettings") == null) {
                param.setThrowable(new IllegalArgumentException("settings is null"));
                return;
            }
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_ble_scan_backend_unavailable");
        Handler handler = handlerFor(param.thisObject);
        postFailure(handler,
                () -> callback.onScanFailed(ScanCallback.SCAN_FAILED_INTERNAL_ERROR));
        param.setResult(null);
    }

    private static void rejectPendingIntentScan(XC_MethodHook.MethodHookParam param) {
        if (param.args == null || param.args.length != 3 || param.args[2] == null) {
            param.setThrowable(new IllegalArgumentException("callbackIntent is null"));
            return;
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_ble_scan_backend_unavailable");
        param.setResult(ScanCallback.SCAN_FAILED_INTERNAL_ERROR);
    }

    private static void rejectLegacyAdvertisement(XC_MethodHook.MethodHookParam param)
            throws Throwable {
        AdvertiseCallback callback = findArgument(param, AdvertiseCallback.class);
        if (callback == null) {
            param.setThrowable(new IllegalArgumentException("callback cannot be null"));
            return;
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_ble_advertise_backend_unavailable");
        Handler handler = handlerFor(param.thisObject);
        postFailure(handler, () ->
                callback.onStartFailure(AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR));
        param.setResult(null);
    }

    private static void rejectAdvertisingSet(XC_MethodHook.MethodHookParam param) throws Throwable {
        AdvertisingSetCallback callback = findArgument(param, AdvertisingSetCallback.class);
        if (callback == null) {
            param.setThrowable(new IllegalArgumentException("callback cannot be null"));
            return;
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_ble_advertise_backend_unavailable");
        Handler handler = findArgument(param, Handler.class);
        if (handler == null) handler = handlerFor(param.thisObject);
        postFailure(handler, () -> callback.onAdvertisingSetStarted(null, 0,
                AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR));
        param.setResult(null);
    }

    private static void postFailure(Handler handler, Runnable callback) {
        if (handler == null || !handler.post(callback)) {
            ServiceContractDiagnostics.record("Bluetooth", "callbackDelivery", "unavailable",
                    "callback_handler_rejected");
            throw new IllegalStateException("Bluetooth callback handler is unavailable");
        }
    }

    private static boolean validateGattClientArguments(XC_MethodHook.MethodHookParam param) {
        Object[] args = param.args;
        if (args == null) {
            param.setThrowable(new UnsupportedOperationException(
                    "Unsupported Bluetooth GATT client signature"));
            return false;
        }
        Class<?>[] parameterTypes = ((Method) param.method).getParameterTypes();
        for (int index = 0; index < parameterTypes.length && index < args.length; index++) {
            String typeName = parameterTypes[index].getName();
            if ((parameterTypes[index] == BluetoothGattCallback.class
                    || "android.bluetooth.BluetoothGattConnectionSettings".equals(typeName)
                    || "java.util.concurrent.Executor".equals(typeName))
                    && args[index] == null) {
                param.setThrowable(new NullPointerException(
                        typeName.substring(typeName.lastIndexOf('.') + 1) + " == null"));
                return false;
            }
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_gatt_backend_unavailable");
        return true;
    }

    private static boolean validateGattServerArguments(XC_MethodHook.MethodHookParam param) {
        Object[] args = param.args;
        Class<?>[] parameterTypes = ((Method) param.method).getParameterTypes();
        if (args == null || args.length < 2 || parameterTypes.length < 2
                || parameterTypes[0] != android.content.Context.class
                || parameterTypes[1] != BluetoothGattServerCallback.class) {
            param.setThrowable(new UnsupportedOperationException(
                    "Unsupported Bluetooth GATT server signature"));
            return false;
        }
        if (args[0] == null || args[1] == null) {
            param.setThrowable(new IllegalArgumentException("null parameter: context or callback"));
            return false;
        }
        ServiceContractDiagnostics.record("Bluetooth", param.method.getName(),
                "rejected", "guest_gatt_backend_unavailable");
        return true;
    }

    private static Object deviceIdentityValue(String methodName) {
        if ("getAddress".equals(methodName)) return "02:00:00:00:00:00";
        if ("getAnonymizedAddress".equals(methodName)) return "XX:XX:XX:XX:XX:XX";
        return null;
    }

    private static Object deviceMetadataValue(String methodName) {
        switch (methodName) {
            case "getName":
            case "getAlias":
            case "getBluetoothClass":
                return null;
            case "getType":
                return BluetoothDevice.DEVICE_TYPE_UNKNOWN;
            case "getAddressType":
                return BluetoothDevice.ADDRESS_TYPE_UNKNOWN;
            case "getBondState":
                return BluetoothDevice.BOND_NONE;
            case "getBatteryLevel":
                return -1;
            case "getUuids":
                return new android.os.ParcelUuid[0];
            case "getConnectionHandle":
                return BluetoothDevice.ERROR;
            default:
                return Boolean.FALSE;
        }
    }

    private static Object deviceDetailValue(String methodName) {
        switch (methodName) {
            case "canBondWithoutDialog":
            case "isInSilenceMode":
            case "isMicrophonePreferredForCalls":
                return Boolean.FALSE;
            case "getPackageNameOfBondingApplication":
            case "getMetadata":
            case "getEncryptionStatus":
            case "getBondStatus":
                return null;
            case "getKeyMissingCount":
                return BluetoothDevice.ERROR;
            default:
                throw new UnsupportedOperationException(
                        "Bluetooth device detail is unavailable in this guest");
        }
    }

    private static Object adapterDetailValue(String methodName) {
        switch (methodName) {
            case "getUuids":
                return new android.os.ParcelUuid[0];
            case "getUuidsList":
            case "getSupportedProfiles":
                return Collections.emptyList();
            case "getScanMode":
                return BluetoothAdapter.SCAN_MODE_NONE;
            case "getDiscoverableTimeout":
                return java.time.Duration.ZERO;
            case "getDiscoveryEndMillis":
                return 0L;
            case "getBluetoothHciSnoopLoggingMode":
                return 0;
            case "isDiscovering":
            case "isAutoOnSupported":
            case "isAutoOnEnabled":
            case "isBleScanAlwaysAvailable":
                return Boolean.FALSE;
            default:
                throw new UnsupportedOperationException(
                        "Bluetooth adapter detail is unavailable in this guest");
        }
    }

    private static String[] parameterNames(Method method) {
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) names[index] = types[index].getName();
        return names;
    }

    private static boolean hasType(String[] types, String expected) {
        for (String type : types) if (expected.equals(type)) return true;
        return false;
    }

    private static <T> T findArgument(XC_MethodHook.MethodHookParam param, Class<T> type) {
        if (param.args == null) return null;
        for (Object argument : param.args) {
            if (type.isInstance(argument)) return type.cast(argument);
        }
        return null;
    }

    private static Object argumentForType(XC_MethodHook.MethodHookParam param, String typeName) {
        if (param.args == null) return null;
        Class<?>[] types = ((Method) param.method).getParameterTypes();
        for (int index = 0; index < types.length && index < param.args.length; index++) {
            if (typeName.equals(types[index].getName())) return param.args[index];
        }
        return null;
    }

    private static Handler handlerFor(Object receiver) {
        if (receiver == null) return null;
        try {
            for (Field field : HiddenApiBypass.getInstanceFields(receiver.getClass())) {
                if (!"mHandler".equals(field.getName()) || field.getType() != Handler.class) continue;
                Object value = field.get(receiver);
                if (value instanceof Handler) return (Handler) value;
            }
        } catch (Throwable failure) {
            ServiceContractDiagnostics.record("Bluetooth", "callbackHandler", "unavailable",
                    "handler_unavailable");
        }
        return new Handler(Looper.getMainLooper());
    }

    private static boolean install(Method method, XC_MethodHook callback) {
        synchronized (INSTALLED_METHODS) {
            if (INSTALLED_METHODS.contains(method)) return true;
            try {
                XposedBridge.hookMethod(method, callback);
                INSTALLED_METHODS.add(method);
                return true;
            } catch (Throwable failure) {
                ServiceContractDiagnostics.record("Bluetooth", method.getName(), "unavailable",
                        "framework_hook_install_failed");
                Slog.w(TAG, "Could not install Bluetooth guest API gate: " + method.getName(),
                        failure);
                return false;
            }
        }
    }

}
