package com.nexbox.core.fake.service;

final class BluetoothGuestCapabilityPolicy {
    enum Operation {
        SCAN_CALLBACK,
        SCAN_PENDING_INTENT,
        LEGACY_SCAN,
        DISCOVERY,
        ADVERTISE_CALLBACK,
        ADVERTISE_SET,
        GATT_CONNECT,
        GATT_RECONNECT,
        GATT_SERVER,
        GATT_SERVER_CONNECT,
        BONDED_DEVICE_QUERY,
        CONNECTED_DEVICE_QUERY,
        DEVICE_CONNECTION_QUERY,
        PROFILE_CONNECTION_QUERY,
        DEVICE_IDENTITY_QUERY,
        DEVICE_METADATA_QUERY,
        DEVICE_PAIRING_MUTATION,
        DEVICE_METADATA_MUTATION,
        HOST_STATE_MUTATION,
        CLASSIC_TRANSPORT,
        SOCKET_CONNECT,
        ACTIVE_DEVICE_QUERY,
        ADAPTER_IDENTITY_QUERY,
        ADAPTER_RADIO_STATE_QUERY,
        ADAPTER_DETAIL_QUERY,
        ADAPTER_BACKEND_QUERY,
        DEVICE_PERMISSION_QUERY,
        DEVICE_DETAIL_QUERY,
        PROFILE_PROXY_REGISTRATION,
        ADAPTER_CONNECTION_QUERY,
        SCAN_PENDING_INTENT_STOP,
        CALLBACK_CLEANUP,
        CLASSIC_SERVER_BACKEND,
        OOB_DATA_REQUEST,
        HCI_VENDOR_COMMAND,
        UNSUPPORTED_REGISTRATION,
        UNSUPPORTED_QUERY,
        UNSUPPORTED_MUTATION,
        NONE
    }

    private static final String SCAN_CALLBACK = "android.bluetooth.le.ScanCallback";
    private static final String SCAN_SETTINGS = "android.bluetooth.le.ScanSettings";
    private static final String SCAN_FILTERS = "java.util.List";
    private static final String PENDING_INTENT = "android.app.PendingIntent";
    private static final String WORK_SOURCE = "android.os.WorkSource";
    private static final String ADVERTISE_SETTINGS = "android.bluetooth.le.AdvertiseSettings";
    private static final String ADVERTISE_DATA = "android.bluetooth.le.AdvertiseData";
    private static final String ADVERTISE_CALLBACK = "android.bluetooth.le.AdvertiseCallback";
    private static final String ADVERTISING_SET_PARAMETERS =
            "android.bluetooth.le.AdvertisingSetParameters";
    private static final String PERIODIC_PARAMETERS =
            "android.bluetooth.le.PeriodicAdvertisingParameters";
    private static final String ADVERTISING_SET_CALLBACK =
            "android.bluetooth.le.AdvertisingSetCallback";
    private static final String GATT_CALLBACK = "android.bluetooth.BluetoothGattCallback";
    private static final String GATT_SETTINGS =
            "android.bluetooth.BluetoothGattConnectionSettings";
    private static final String GATT_SERVER_CALLBACK =
            "android.bluetooth.BluetoothGattServerCallback";
    private static final String EXECUTOR = "java.util.concurrent.Executor";
    private static final String CONTEXT = "android.content.Context";
    private static final String HANDLER = "android.os.Handler";
    private static final String DURATION = "java.time.Duration";
    private static final String BLUETOOTH_SOCKET = "android.bluetooth.BluetoothSocket";
    private static final String BLUETOOTH_SERVER_SOCKET =
            "android.bluetooth.BluetoothServerSocket";

    private BluetoothGuestCapabilityPolicy() { }

    static Operation classify(String owner, String name, String returnType,
            String... parameterTypes) {
        if ("android.bluetooth.BluetoothAdapter".equals(owner)) {
            if (isAdapterMutationName(name)) {
                return isAdapterMutationSignature(name, returnType, parameterTypes)
                        ? Operation.HOST_STATE_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if (name.startsWith("listenUsing")) {
                return BLUETOOTH_SERVER_SOCKET.equals(returnType)
                        ? Operation.CLASSIC_TRANSPORT : Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("getProfileProxy".equals(name)) {
                return matches(returnType, parameterTypes, "boolean", CONTEXT,
                        "android.bluetooth.BluetoothProfile$ServiceListener", "int")
                        ? Operation.PROFILE_PROXY_REGISTRATION
                        : Operation.UNSUPPORTED_REGISTRATION;
            }
            if (isAdapterCallbackRegistrationName(name)) {
                return Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("getAddress".equals(name)) {
                return matches(returnType, parameterTypes, "java.lang.String")
                        ? Operation.ADAPTER_IDENTITY_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getName".equals(name)) {
                return matches(returnType, parameterTypes, "java.lang.String")
                        ? Operation.ADAPTER_IDENTITY_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getActiveDevices".equals(name)) {
                return matches(returnType, parameterTypes, "java.util.List", "int")
                        ? Operation.ACTIVE_DEVICE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getMostRecentlyConnectedDevices".equals(name)) {
                return matches(returnType, parameterTypes, "java.util.List")
                        ? Operation.ACTIVE_DEVICE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getConnectionState".equals(name)) {
                return matches(returnType, parameterTypes, "int")
                        ? Operation.ADAPTER_CONNECTION_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getState".equals(name) || "getLeState".equals(name)) {
                return matches(returnType, parameterTypes, "int")
                        ? Operation.ADAPTER_RADIO_STATE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("isEnabled".equals(name) || "isLeEnabled".equals(name)) {
                return matches(returnType, parameterTypes, "boolean")
                        ? Operation.ADAPTER_RADIO_STATE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("generateLocalOobData".equals(name)) {
                return matches(returnType, parameterTypes, "void", "int",
                        EXECUTOR, "android.bluetooth.BluetoothAdapter$OobDataCallback")
                        ? Operation.OOB_DATA_REQUEST : Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("sendBluetoothHciVendorSpecificCommand".equals(name)) {
                return matches(returnType, parameterTypes, "void", "int", "[B")
                        ? Operation.HCI_VENDOR_COMMAND : Operation.UNSUPPORTED_MUTATION;
            }
            if ("startRfcommServer".equals(name)) {
                return matches(returnType, parameterTypes, "int", "java.lang.String",
                        "java.util.UUID", PENDING_INTENT)
                        ? Operation.CLASSIC_SERVER_BACKEND
                        : Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("stopRfcommServer".equals(name)) {
                return matches(returnType, parameterTypes, "int", "java.util.UUID")
                        ? Operation.CLASSIC_SERVER_BACKEND
                        : Operation.UNSUPPORTED_MUTATION;
            }
            if ("retrieveConnectedRfcommSocket".equals(name)) {
                return matches(returnType, parameterTypes, BLUETOOTH_SOCKET, "java.util.UUID")
                        ? Operation.CLASSIC_SERVER_BACKEND
                        : Operation.UNSUPPORTED_QUERY;
            }
            if (isAdapterDetailQueryName(name)) {
                return isAdapterDetailQuery(name, returnType, parameterTypes)
                        ? Operation.ADAPTER_DETAIL_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getNameLengthForAdvertise".equals(name)
                    || "getMaxConnectedAudioDevices".equals(name)) {
                return matches(returnType, parameterTypes, "int")
                        ? Operation.ADAPTER_BACKEND_QUERY : Operation.UNSUPPORTED_QUERY;
            }
        }
        if ("android.bluetooth.BluetoothSocket".equals(owner) && "connect".equals(name)) {
            return matches(returnType, parameterTypes, "void")
                    ? Operation.SOCKET_CONNECT : Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothServerSocket".equals(owner)
                && "accept".equals(name)) {
            return matches(returnType, parameterTypes, BLUETOOTH_SOCKET)
                    || matches(returnType, parameterTypes, BLUETOOTH_SOCKET, "int")
                    ? Operation.CLASSIC_TRANSPORT : Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.le.BluetoothLeScanner".equals(owner)) {
            if ("startScan".equals(name)) {
                if (matches(returnType, parameterTypes, "void", SCAN_CALLBACK)) {
                    return Operation.SCAN_CALLBACK;
                }
                if (matches(returnType, parameterTypes, "void",
                        SCAN_FILTERS, SCAN_SETTINGS, SCAN_CALLBACK)) {
                    return Operation.SCAN_CALLBACK;
                }
                if (matches(returnType, parameterTypes, "int",
                        SCAN_FILTERS, SCAN_SETTINGS, PENDING_INTENT)) {
                    return Operation.SCAN_PENDING_INTENT;
                }
                return Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("stopScan".equals(name)) {
                if (matches(returnType, parameterTypes, "void", SCAN_CALLBACK)) {
                    return Operation.CALLBACK_CLEANUP;
                }
                if (matches(returnType, parameterTypes, "void", PENDING_INTENT)) {
                    return Operation.SCAN_PENDING_INTENT_STOP;
                }
                return Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("startTruncatedScan".equals(name)) {
                return Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("startScanFromSource".equals(name)) {
                if (matches(returnType, parameterTypes, "void", WORK_SOURCE, SCAN_CALLBACK)
                        || matches(returnType, parameterTypes, "void",
                        SCAN_FILTERS, SCAN_SETTINGS, WORK_SOURCE, SCAN_CALLBACK)) {
                    return Operation.SCAN_CALLBACK;
                }
                return Operation.UNSUPPORTED_REGISTRATION;
            }
        }
        if ("android.bluetooth.le.BluetoothLeAdvertiser".equals(owner)) {
            if ("startAdvertising".equals(name)) {
                if (matches(returnType, parameterTypes, "void",
                        ADVERTISE_SETTINGS, ADVERTISE_DATA, ADVERTISE_CALLBACK)
                        || matches(returnType, parameterTypes, "void",
                        ADVERTISE_SETTINGS, ADVERTISE_DATA, ADVERTISE_DATA, ADVERTISE_CALLBACK)) {
                    return Operation.ADVERTISE_CALLBACK;
                }
                return Operation.UNSUPPORTED_REGISTRATION;
            }
            if ("startAdvertisingSet".equals(name)) {
                if ("void".equals(returnType) && isAdvertisingSetSignature(parameterTypes)) {
                    return Operation.ADVERTISE_SET;
                }
                return Operation.UNSUPPORTED_REGISTRATION;
            }
        }
        if ("android.bluetooth.BluetoothDevice".equals(owner)
                && "connectGatt".equals(name)) {
            if ("android.bluetooth.BluetoothGatt".equals(returnType)
                    && (matches(parameterTypes, CONTEXT, "boolean", GATT_CALLBACK)
                    || matches(parameterTypes, CONTEXT, "boolean", GATT_CALLBACK, "int")
                    || matches(parameterTypes, CONTEXT, "boolean", GATT_CALLBACK, "int", "int")
                    || matches(parameterTypes, CONTEXT, "boolean", GATT_CALLBACK, "int", "int",
                    HANDLER)
                    || matches(parameterTypes, CONTEXT, "boolean", GATT_CALLBACK, "int",
                    "boolean", "int", EXECUTOR)
                    || matches(parameterTypes, GATT_SETTINGS, EXECUTOR, GATT_CALLBACK))) {
                return Operation.GATT_CONNECT;
            }
            return Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothDevice".equals(owner)) {
            if (isIdentityQueryName(name)) {
                return isIdentityQuery(name, returnType, parameterTypes)
                        ? Operation.DEVICE_IDENTITY_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getIdentityAddressWithType".equals(name)) {
                return Operation.UNSUPPORTED_QUERY;
            }
            if (isDeviceMetadataQueryName(name)) {
                return isDeviceMetadataQuery(name, returnType, parameterTypes)
                        ? Operation.DEVICE_METADATA_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if (isDevicePermissionQueryName(name)) {
                return isDevicePermissionQuery(name, returnType, parameterTypes)
                        ? Operation.DEVICE_PERMISSION_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if (isDeviceDetailQueryName(name)) {
                return isDeviceDetailQuery(name, returnType, parameterTypes)
                        ? Operation.DEVICE_DETAIL_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("createBondOutOfBand".equals(name)) {
                return matches(returnType, parameterTypes, "boolean", "int",
                        "android.bluetooth.OobData", "android.bluetooth.OobData")
                        ? Operation.DEVICE_PAIRING_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if ("connect".equals(name) || "disconnect".equals(name)) {
                return matches(returnType, parameterTypes, "int")
                        ? Operation.HOST_STATE_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if ("setPin".equals(name)) {
                return matches(returnType, parameterTypes, "boolean", "[B")
                        || matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Operation.DEVICE_PAIRING_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if ("setPairingConfirmation".equals(name)) {
                return matches(returnType, parameterTypes, "boolean", "boolean")
                        ? Operation.DEVICE_PAIRING_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if ("createBond".equals(name) || "removeBond".equals(name)
                    || "cancelBondProcess".equals(name) || "fetchUuidsWithSdp".equals(name)
                    || "fetchUuids".equals(name) || "sdpSearch".equals(name)) {
                return matches(returnType, parameterTypes, "boolean")
                        || matches(returnType, parameterTypes, "boolean", "int")
                        || matches(returnType, parameterTypes, "boolean",
                        "android.os.ParcelUuid")
                        ? Operation.DEVICE_PAIRING_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if ("setAlias".equals(name)) {
                return matches(returnType, parameterTypes, "int", "java.lang.String")
                        ? Operation.DEVICE_METADATA_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if (isDeviceStateMutationName(name)) {
                return isDeviceStateMutationSignature(name, returnType, parameterTypes)
                        ? Operation.HOST_STATE_MUTATION : Operation.UNSUPPORTED_MUTATION;
            }
            if (isClassicSocketFactory(name)) {
                return isClassicSocketFactorySignature(name, returnType, parameterTypes)
                        ? Operation.CLASSIC_TRANSPORT : Operation.UNSUPPORTED_REGISTRATION;
            }
        }
        if ("android.bluetooth.BluetoothGatt".equals(owner) && "connect".equals(name)) {
            return matches(returnType, parameterTypes, "boolean")
                    ? Operation.GATT_RECONNECT : Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothGattServer".equals(owner) && "connect".equals(name)) {
            return matches(returnType, parameterTypes, "boolean",
                    "android.bluetooth.BluetoothDevice", "boolean")
                    ? Operation.GATT_SERVER_CONNECT : Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothManager".equals(owner)
                && "openGattServer".equals(name)) {
            if ("android.bluetooth.BluetoothGattServer".equals(returnType)
                    && (matches(parameterTypes, CONTEXT, GATT_SERVER_CALLBACK)
                    || matches(parameterTypes, CONTEXT, GATT_SERVER_CALLBACK, "int")
                    || matches(parameterTypes, CONTEXT, GATT_SERVER_CALLBACK, "boolean")
                    || matches(parameterTypes, CONTEXT, GATT_SERVER_CALLBACK, "int", "boolean"))) {
                return Operation.GATT_SERVER;
            }
            return Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothManager".equals(owner)) {
            if ("getConnectionState".equals(name)) {
                return matches(returnType, parameterTypes, "int",
                        "android.bluetooth.BluetoothDevice", "int")
                        ? Operation.DEVICE_CONNECTION_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getConnectedDevices".equals(name)) {
                return matches(returnType, parameterTypes, "java.util.List", "int")
                        ? Operation.CONNECTED_DEVICE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
            if ("getDevicesMatchingConnectionStates".equals(name)) {
                return matches(returnType, parameterTypes, "java.util.List",
                        "int", "int[]")
                        ? Operation.CONNECTED_DEVICE_QUERY : Operation.UNSUPPORTED_QUERY;
            }
        }
        if ("android.bluetooth.BluetoothAdapter".equals(owner)
                && "startDiscovery".equals(name)) {
            return matches(returnType, parameterTypes, "boolean")
                    ? Operation.DISCOVERY : Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothAdapter".equals(owner)
                && "startLeScan".equals(name)) {
            if (matches(returnType, parameterTypes, "boolean",
                    "android.bluetooth.BluetoothAdapter$LeScanCallback")
                    || matches(returnType, parameterTypes, "boolean",
                    "java.util.UUID[]", "android.bluetooth.BluetoothAdapter$LeScanCallback")) {
                return Operation.LEGACY_SCAN;
            }
            return Operation.UNSUPPORTED_REGISTRATION;
        }
        if ("android.bluetooth.BluetoothAdapter".equals(owner)
                && "getBondedDevices".equals(name)) {
            return matches(returnType, parameterTypes, "java.util.Set")
                    ? Operation.BONDED_DEVICE_QUERY : Operation.UNSUPPORTED_QUERY;
        }
        if ("android.bluetooth.BluetoothAdapter".equals(owner)
                && "getProfileConnectionState".equals(name)) {
            return matches(returnType, parameterTypes, "int", "int")
                    ? Operation.PROFILE_CONNECTION_QUERY : Operation.UNSUPPORTED_QUERY;
        }
        return Operation.NONE;
    }

    private static boolean isIdentityQuery(String name, String returnType,
            String[] parameterTypes) {
        if (!"java.lang.String".equals(returnType) || parameterTypes.length != 0) return false;
        return "getAddress".equals(name) || "getAnonymizedAddress".equals(name)
                || "getIdentityAddress".equals(name);
    }

    private static boolean isIdentityQueryName(String name) {
        return "getAddress".equals(name) || "getAnonymizedAddress".equals(name)
                || "getIdentityAddress".equals(name);
    }

    private static boolean isDeviceMetadataQueryName(String name) {
        return "getName".equals(name) || "getAlias".equals(name)
                || "getType".equals(name) || "getAddressType".equals(name)
                || "getBondState".equals(name) || "getBatteryLevel".equals(name)
                || "getBluetoothClass".equals(name) || "getUuids".equals(name)
                || "isConnected".equals(name) || "isEncrypted".equals(name)
                || "isBondingInitiatedLocally".equals(name)
                || "getConnectionHandle".equals(name);
    }

    private static boolean isDeviceMetadataQuery(String name, String returnType,
            String[] parameterTypes) {
        if ("getName".equals(name) || "getAlias".equals(name)) {
            return "java.lang.String".equals(returnType) && parameterTypes.length == 0;
        }
        if ("getType".equals(name) || "getAddressType".equals(name)
                || "getBondState".equals(name) || "getBatteryLevel".equals(name)) {
            return "int".equals(returnType) && parameterTypes.length == 0;
        }
        if ("getConnectionHandle".equals(name)) {
            return "int".equals(returnType) && matches(parameterTypes, "int");
        }
        if ("getBluetoothClass".equals(name)) {
            return "android.bluetooth.BluetoothClass".equals(returnType)
                    && parameterTypes.length == 0;
        }
        if ("getUuids".equals(name)) {
            return "[Landroid.os.ParcelUuid;".equals(returnType) && parameterTypes.length == 0;
        }
        if ("isConnected".equals(name) || "isEncrypted".equals(name)
                || "isBondingInitiatedLocally".equals(name)) {
            return "boolean".equals(returnType) && (parameterTypes.length == 0
                    || ("isConnected".equals(name) && matches(parameterTypes, "int")));
        }
        return false;
    }

    private static boolean isDevicePermissionQueryName(String name) {
        return "getPhonebookAccessPermission".equals(name)
                || "getMessageAccessPermission".equals(name)
                || "getSimAccessPermission".equals(name);
    }

    private static boolean isDevicePermissionQuery(String name, String returnType,
            String[] parameterTypes) {
        return isDevicePermissionQueryName(name)
                && matches(returnType, parameterTypes, "int");
    }

    private static boolean isDeviceDetailQueryName(String name) {
        return "canBondWithoutDialog".equals(name)
                || "getPackageNameOfBondingApplication".equals(name)
                || "isInSilenceMode".equals(name) || "getMetadata".equals(name)
                || "isMicrophonePreferredForCalls".equals(name)
                || "getEncryptionStatus".equals(name) || "getBondStatus".equals(name)
                || "getKeyMissingCount".equals(name);
    }

    private static boolean isDeviceDetailQuery(String name, String returnType,
            String[] parameterTypes) {
        if ("canBondWithoutDialog".equals(name) || "isInSilenceMode".equals(name)
                || "isMicrophonePreferredForCalls".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("getPackageNameOfBondingApplication".equals(name)) {
            return matches(returnType, parameterTypes, "java.lang.String");
        }
        if ("getMetadata".equals(name)) {
            return matches(returnType, parameterTypes, "[B", "int");
        }
        if ("getEncryptionStatus".equals(name)) {
            return matches(returnType, parameterTypes,
                    "android.bluetooth.BluetoothDevice$EncryptionStatus", "int");
        }
        if ("getBondStatus".equals(name)) {
            return matches(returnType, parameterTypes,
                    "android.bluetooth.BluetoothDevice$BondStatus", "int");
        }
        if ("getKeyMissingCount".equals(name)) {
            return matches(returnType, parameterTypes, "int");
        }
        return false;
    }

    private static boolean isAdapterDetailQueryName(String name) {
        return "getUuids".equals(name) || "getUuidsList".equals(name)
                || "getSupportedProfiles".equals(name) || "getScanMode".equals(name)
                || "getDiscoverableTimeout".equals(name)
                || "getDiscoveryEndMillis".equals(name) || "isDiscovering".equals(name)
                || "isBleScanAlwaysAvailable".equals(name)
                || "isAutoOnSupported".equals(name) || "isAutoOnEnabled".equals(name)
                || "getBluetoothHciSnoopLoggingMode".equals(name);
    }

    private static boolean isAdapterDetailQuery(String name, String returnType,
            String[] parameterTypes) {
        if ("getUuids".equals(name)) {
            return matches(returnType, parameterTypes, "[Landroid.os.ParcelUuid;");
        }
        if ("getUuidsList".equals(name) || "getSupportedProfiles".equals(name)) {
            return matches(returnType, parameterTypes, "java.util.List");
        }
        if ("getScanMode".equals(name)) {
            return matches(returnType, parameterTypes, "int");
        }
        if ("getBluetoothHciSnoopLoggingMode".equals(name)) {
            return matches(returnType, parameterTypes, "int");
        }
        if ("isAutoOnSupported".equals(name) || "isAutoOnEnabled".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("isBleScanAlwaysAvailable".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("getDiscoverableTimeout".equals(name)) {
            return matches(returnType, parameterTypes, "java.time.Duration");
        }
        if ("getDiscoveryEndMillis".equals(name)) {
            return matches(returnType, parameterTypes, "long");
        }
        return "isDiscovering".equals(name)
                && matches(returnType, parameterTypes, "boolean");
    }

    static boolean isGatedApi(String owner, String name) {
        if ("android.bluetooth.le.BluetoothLeScanner".equals(owner)) {
            return "startScan".equals(name) || "startScanFromSource".equals(name)
                    || "startTruncatedScan".equals(name) || "stopScan".equals(name);
        }
        if ("android.bluetooth.le.BluetoothLeAdvertiser".equals(owner)) {
            return "startAdvertising".equals(name) || "startAdvertisingSet".equals(name);
        }
        if ("android.bluetooth.BluetoothDevice".equals(owner)) {
            return "connectGatt".equals(name)
                    || "getAddress".equals(name) || "getAnonymizedAddress".equals(name)
                    || "getIdentityAddress".equals(name) || "getIdentityAddressWithType".equals(name)
                    || "getName".equals(name) || "getAlias".equals(name)
                    || "getType".equals(name) || "getAddressType".equals(name)
                    || "getBondState".equals(name) || "getBatteryLevel".equals(name)
                    || "getBluetoothClass".equals(name) || "getUuids".equals(name)
                    || "isConnected".equals(name) || "isEncrypted".equals(name)
                    || "isBondingInitiatedLocally".equals(name)
                    || "getConnectionHandle".equals(name)
                    || "createBond".equals(name) || "createBondOutOfBand".equals(name)
                    || "removeBond".equals(name)
                    || "cancelBondProcess".equals(name) || "fetchUuidsWithSdp".equals(name)
                    || "fetchUuids".equals(name) || "sdpSearch".equals(name)
                    || "setAlias".equals(name) || isDevicePermissionQueryName(name)
                    || isDeviceDetailQueryName(name)
                    || "connect".equals(name) || "disconnect".equals(name)
                    || "setPin".equals(name) || "setPairingConfirmation".equals(name)
                    || isDeviceStateMutationName(name) || isClassicSocketFactory(name);
        }
        if ("android.bluetooth.BluetoothGatt".equals(owner)) return "connect".equals(name);
        if ("android.bluetooth.BluetoothGattServer".equals(owner)) return "connect".equals(name);
        if ("android.bluetooth.BluetoothManager".equals(owner)) {
            return "openGattServer".equals(name) || "getConnectionState".equals(name)
                    || "getConnectedDevices".equals(name)
                    || "getDevicesMatchingConnectionStates".equals(name);
        }
        if ("android.bluetooth.BluetoothAdapter".equals(owner)) {
            return "startDiscovery".equals(name) || "cancelDiscovery".equals(name)
                    || "startLeScan".equals(name)
                    || "getBondedDevices".equals(name)
                    || "getProfileConnectionState".equals(name)
                    || isAdapterMutationName(name) || name.startsWith("listenUsing")
                    || "getProfileProxy".equals(name)
                    || isAdapterCallbackRegistrationName(name)
                    || "getAddress".equals(name)
                    || "getName".equals(name) || "getActiveDevices".equals(name)
                    || "getMostRecentlyConnectedDevices".equals(name)
                    || "getConnectionState".equals(name)
                    || "getState".equals(name) || "getLeState".equals(name)
                    || "isEnabled".equals(name) || "isLeEnabled".equals(name)
                    || "generateLocalOobData".equals(name)
                    || "sendBluetoothHciVendorSpecificCommand".equals(name)
                    || "startRfcommServer".equals(name)
                    || "stopRfcommServer".equals(name)
                    || "retrieveConnectedRfcommSocket".equals(name)
                    || isAdapterDetailQueryName(name)
                    || "getNameLengthForAdvertise".equals(name)
                    || "getMaxConnectedAudioDevices".equals(name);
        }
        if ("android.bluetooth.BluetoothSocket".equals(owner)) {
            return "connect".equals(name);
        }
        if ("android.bluetooth.BluetoothServerSocket".equals(owner)) {
            return "accept".equals(name);
        }
        return false;
    }

    static boolean isGatedApi(String owner, String name, String returnType,
            String... parameterTypes) {
        if ("android.bluetooth.le.BluetoothLeScanner".equals(owner)
                && "stopScan".equals(name)) return true;
        return isGatedApi(owner, name);
    }

    private static boolean isAdapterMutationName(String name) {
        switch (name) {
            case "enable":
            case "disable":
            case "enableBLE":
            case "disableBLE":
            case "enableNoAutoConnect":
            case "cancelDiscovery":
            case "setName":
            case "setScanMode":
            case "setDiscoverableTimeout":
            case "clearBluetooth":
            case "factoryReset":
            case "setActiveDevice":
            case "removeActiveDevice":
            case "setPreferredAudioProfiles":
            case "notifyActiveDeviceChangeApplied":
            case "setAutoOnEnabled":
            case "setBluetoothHciSnoopLoggingMode":
                return true;
            default:
                return false;
        }
    }

    private static boolean isAdapterMutationSignature(String name, String returnType,
            String[] parameterTypes) {
        if ("enable".equals(name) || "disableBLE".equals(name)
                || "enableBLE".equals(name) || "enableNoAutoConnect".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("clearBluetooth".equals(name) || "factoryReset".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("cancelDiscovery".equals(name)) {
            return matches(returnType, parameterTypes, "boolean");
        }
        if ("disable".equals(name)) {
            return matches(returnType, parameterTypes, "boolean")
                    || matches(returnType, parameterTypes, "boolean", "boolean");
        }
        if ("setName".equals(name)) {
            return matches(returnType, parameterTypes, "boolean", "java.lang.String");
        }
        if ("setScanMode".equals(name) || "setBluetoothHciSnoopLoggingMode".equals(name)) {
            return matches(returnType, parameterTypes, "int", "int");
        }
        if ("setDiscoverableTimeout".equals(name)) {
            return matches(returnType, parameterTypes, "int", DURATION);
        }
        if ("setActiveDevice".equals(name)) {
            return matches(returnType, parameterTypes, "boolean",
                    "android.bluetooth.BluetoothDevice", "int");
        }
        if ("setPreferredAudioProfiles".equals(name)) {
            return matches(returnType, parameterTypes, "int",
                    "android.bluetooth.BluetoothDevice", "android.os.Bundle");
        }
        if ("notifyActiveDeviceChangeApplied".equals(name)) {
            return matches(returnType, parameterTypes, "int",
                    "android.bluetooth.BluetoothDevice");
        }
        if ("removeActiveDevice".equals(name)) {
            return matches(returnType, parameterTypes, "boolean", "int");
        }
        if ("setAutoOnEnabled".equals(name)) {
            return matches(returnType, parameterTypes, "void", "boolean");
        }
        return false;
    }

    private static boolean isDeviceStateMutationName(String name) {
        switch (name) {
            case "setPhonebookAccessPermission":
            case "setMessageAccessPermission":
            case "setSimAccessPermission":
            case "setSilenceMode":
            case "setMetadata":
            case "setLowLatencyAudioAllowed":
            case "setActiveAudioDevicePolicy":
            case "setMicrophonePreferredForCalls":
            case "setOnHeadDetectionEnabled":
            case "setOnHead":
                return true;
            default:
                return false;
        }
    }

    private static boolean isDeviceStateMutationSignature(String name, String returnType,
            String[] parameterTypes) {
        switch (name) {
            case "setPhonebookAccessPermission":
            case "setMessageAccessPermission":
                return matches(returnType, parameterTypes, "boolean", "int");
            case "setSimAccessPermission":
                return matches(returnType, parameterTypes, "boolean", "int");
            case "setSilenceMode":
            case "setLowLatencyAudioAllowed":
                return matches(returnType, parameterTypes, "boolean", "boolean");
            case "setMetadata":
                return matches(returnType, parameterTypes, "boolean", "int", "[B");
            case "setActiveAudioDevicePolicy":
                return matches(returnType, parameterTypes, "int", "int");
            case "setMicrophonePreferredForCalls":
                return matches(returnType, parameterTypes, "int", "boolean");
            case "setOnHeadDetectionEnabled":
            case "setOnHead":
                return matches(returnType, parameterTypes, "int", "boolean");
            default:
                return false;
        }
    }

    private static boolean isClassicSocketFactory(String name) {
        return name.startsWith("createRfcommSocket")
                || name.startsWith("createInsecureRfcommSocket")
                || name.startsWith("createL2cap")
                || name.startsWith("createInsecureL2cap")
                || "createUsingSocketSettings".equals(name)
                || "createScoSocket".equals(name);
    }

    private static boolean isClassicSocketFactorySignature(String name, String returnType,
            String[] parameterTypes) {
        if (!BLUETOOTH_SOCKET.equals(returnType)) return false;
        switch (name) {
            case "createRfcommSocket":
            case "createL2capSocket":
            case "createInsecureL2capSocket":
            case "createInsecureRfcommSocket":
            case "createL2capChannel":
            case "createInsecureL2capChannel":
                return matches(parameterTypes, "int");
            case "createRfcommSocketToServiceRecord":
            case "createInsecureRfcommSocketToServiceRecord":
                return matches(parameterTypes, "java.util.UUID");
            case "createUsingSocketSettings":
                return matches(parameterTypes, "android.bluetooth.BluetoothSocketSettings");
            case "createScoSocket":
                return matches(parameterTypes);
            default:
                return false;
        }
    }

    private static boolean isAdapterCallbackRegistrationName(String name) {
        return "addOnMetadataChangedListener".equals(name)
                || "requestControllerActivityEnergyInfo".equals(name)
                || "registerBluetoothConnectionCallback".equals(name)
                || "registerPreferredAudioProfilesChangedCallback".equals(name)
                || "registerBluetoothQualityReportReadyCallback".equals(name)
                || "registerBluetoothHciVendorSpecificCallback".equals(name);
    }

    static boolean isServiceGetter(String owner, String name, String returnType,
            String... parameterTypes) {
        if (!"android.bluetooth.BluetoothAdapter".equals(owner)
                || parameterTypes.length != 0) return false;
        return ("getBluetoothService".equals(name)
                && "android.bluetooth.IBluetooth".equals(returnType))
                || ("getBluetoothGatt".equals(name)
                && "android.bluetooth.IBluetoothGatt".equals(returnType))
                || ("getBluetoothScan".equals(name)
                && "android.bluetooth.IBluetoothScan".equals(returnType))
                || ("getBluetoothAdvertise".equals(name)
                && "android.bluetooth.IBluetoothAdvertise".equals(returnType))
                || ("getBluetoothManager".equals(name)
                && "android.bluetooth.IBluetoothManager".equals(returnType))
                || ("getDistanceMeasurement".equals(name)
                && "android.bluetooth.IDistanceMeasurement".equals(returnType));
    }

    private static boolean matches(String actualReturnType, String[] actualParameters,
            String returnType, String... parameters) {
        if (!returnType.equals(actualReturnType) || actualParameters.length != parameters.length) {
            return false;
        }
        for (int index = 0; index < parameters.length; index++) {
            if (!parameters[index].equals(actualParameters[index])) return false;
        }
        return true;
    }

    private static boolean matches(String[] actualParameters, String... parameters) {
        if (actualParameters.length != parameters.length) return false;
        for (int index = 0; index < parameters.length; index++) {
            if (!parameters[index].equals(actualParameters[index])) return false;
        }
        return true;
    }

    private static boolean isAdvertisingSetSignature(String[] parameters) {
        return matches(parameters, ADVERTISING_SET_PARAMETERS, ADVERTISE_DATA, ADVERTISE_DATA,
                PERIODIC_PARAMETERS, ADVERTISE_DATA, ADVERTISING_SET_CALLBACK)
                || matches(parameters, ADVERTISING_SET_PARAMETERS, ADVERTISE_DATA, ADVERTISE_DATA,
                PERIODIC_PARAMETERS, ADVERTISE_DATA, ADVERTISING_SET_CALLBACK, HANDLER)
                || matches(parameters, ADVERTISING_SET_PARAMETERS, ADVERTISE_DATA, ADVERTISE_DATA,
                PERIODIC_PARAMETERS, ADVERTISE_DATA, "int", "int", ADVERTISING_SET_CALLBACK)
                || matches(parameters, ADVERTISING_SET_PARAMETERS, ADVERTISE_DATA, ADVERTISE_DATA,
                PERIODIC_PARAMETERS, ADVERTISE_DATA, "int", "int", ADVERTISING_SET_CALLBACK,
                HANDLER)
                || matches(parameters, ADVERTISING_SET_PARAMETERS, ADVERTISE_DATA, ADVERTISE_DATA,
                PERIODIC_PARAMETERS, ADVERTISE_DATA, "int", "int",
                "android.bluetooth.BluetoothGattServer", ADVERTISING_SET_CALLBACK, HANDLER);
    }
}
