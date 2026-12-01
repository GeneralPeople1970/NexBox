package com.nexbox.core.fake.service;

final class StorageManagerCallPolicy {
    private static final String STORAGE_MANAGER = "android.os.storage.IStorageManager";

    enum Decision {
        ALLOW,
        REJECT_MUTATION,
        OBB_UNAVAILABLE,
        APPFUSE_UNAVAILABLE,
        HOST_VOLUME_STATE_UNAVAILABLE,
        HOST_STORAGE_QUOTA_UNAVAILABLE,
        REGISTER_LISTENER_UNAVAILABLE,
        UNREGISTER_LISTENER_LOCAL,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private StorageManagerCallPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isGatedMethodName(methodName)) return Decision.ALLOW;
        if (!STORAGE_MANAGER.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        switch (methodName) {
            case "mountObb":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "java.lang.String", "android.os.storage.IObbActionListener", "int",
                        "android.content.res.ObbInfo")
                        ? Decision.OBB_UNAVAILABLE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unmountObb":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "boolean",
                        "android.os.storage.IObbActionListener", "int")
                        ? Decision.OBB_UNAVAILABLE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "isObbMounted":
                return matches(returnType, parameterTypes, "boolean", "java.lang.String")
                        ? Decision.OBB_UNAVAILABLE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getMountedObbPath":
                return matches(returnType, parameterTypes, "java.lang.String", "java.lang.String")
                        ? Decision.OBB_UNAVAILABLE : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "mountProxyFileDescriptorBridge":
                return matches(returnType, parameterTypes, "com.android.internal.os.AppFuseMount")
                        ? Decision.APPFUSE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "openProxyFileDescriptor":
                return matches(returnType, parameterTypes, "android.os.ParcelFileDescriptor",
                        "int", "int", "int")
                        ? Decision.APPFUSE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getDisks":
                return matches(returnType, parameterTypes, "android.os.storage.DiskInfo[]")
                        ? Decision.HOST_VOLUME_STATE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getVolumes":
                return matches(returnType, parameterTypes, "android.os.storage.VolumeInfo[]", "int")
                        ? Decision.HOST_VOLUME_STATE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getVolumeRecords":
                return matches(returnType, parameterTypes, "android.os.storage.VolumeRecord[]", "int")
                        ? Decision.HOST_VOLUME_STATE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getPrimaryStorageUuid":
                return matches(returnType, parameterTypes, "java.lang.String")
                        ? Decision.HOST_VOLUME_STATE_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getCacheQuotaBytes":
            case "getCacheSizeBytes":
                return matches(returnType, parameterTypes, "long", "java.lang.String", "int")
                        ? Decision.HOST_STORAGE_QUOTA_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "getAllocatableBytes":
                return matches(returnType, parameterTypes, "long", "java.lang.String", "int",
                        "java.lang.String")
                        ? Decision.HOST_STORAGE_QUOTA_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "allocateBytes":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "long",
                        "int", "java.lang.String")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "registerListener":
                return matches(returnType, parameterTypes, "void",
                        "android.os.storage.IStorageEventListener")
                        ? Decision.REGISTER_LISTENER_UNAVAILABLE
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unregisterListener":
                return matches(returnType, parameterTypes, "void",
                        "android.os.storage.IStorageEventListener")
                        ? Decision.UNREGISTER_LISTENER_LOCAL
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "mount":
            case "unmount":
            case "format":
            case "partitionPublic":
            case "partitionPrivate":
            case "forgetVolume":
                return matches(returnType, parameterTypes, "void", "java.lang.String")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "partitionMixed":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setVolumeNickname":
                return matches(returnType, parameterTypes, "void",
                        "java.lang.String", "java.lang.String")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setVolumeUserFlags":
                return matches(returnType, parameterTypes, "void",
                        "java.lang.String", "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "forgetAllVolumes":
            case "runMaintenance":
            case "runIdleMaintenance":
            case "abortIdleMaintenance":
            case "commitChanges":
                return matches(returnType, parameterTypes, "void")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setPrimaryStorageUuid":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "android.content.pm.IPackageMoveObserver")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "shutdown":
                return matches(returnType, parameterTypes, "void",
                        "android.os.storage.IStorageShutdownObserver")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setDebugFlags":
                return matches(returnType, parameterTypes, "void", "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "createUserStorageKeys":
                return matches(returnType, parameterTypes, "void", "int", "boolean")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "destroyUserStorageKeys":
            case "lockCeStorage":
                return matches(returnType, parameterTypes, "void", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unlockCeStorage":
            case "setCeStorageProtection":
                return matches(returnType, parameterTypes, "void", "int", "[B")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "prepareUserStorage":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "destroyUserStorage":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "benchmark":
            case "fstrim":
                return matches(returnType, parameterTypes, "void",
                        methodName.equals("benchmark") ? new String[]{"java.lang.String",
                                "android.os.IVoldTaskListener"} : new String[]{"int",
                                "android.os.IVoldTaskListener"})
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "startCheckpoint":
                return matches(returnType, parameterTypes, "void", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "abortChanges":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "boolean")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "fixupAppDir":
                return matches(returnType, parameterTypes, "void", "java.lang.String")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "disableAppDataIsolation":
                return matches(returnType, parameterTypes, "void", "java.lang.String", "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setCloudMediaProvider":
                return matches(returnType, parameterTypes, "void", "java.lang.String")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isGatedMethodName(String methodName) {
        switch (methodName) {
            case "mountObb":
            case "unmountObb":
            case "isObbMounted":
            case "getMountedObbPath":
            case "mountProxyFileDescriptorBridge":
            case "openProxyFileDescriptor":
            case "getDisks":
            case "getVolumes":
            case "getVolumeRecords":
            case "getPrimaryStorageUuid":
            case "getCacheQuotaBytes":
            case "getCacheSizeBytes":
            case "getAllocatableBytes":
            case "allocateBytes":
            case "registerListener":
            case "unregisterListener":
            case "mount":
            case "unmount":
            case "format":
            case "partitionPublic":
            case "partitionPrivate":
            case "partitionMixed":
            case "setVolumeNickname":
            case "setVolumeUserFlags":
            case "forgetVolume":
            case "forgetAllVolumes":
            case "setPrimaryStorageUuid":
            case "runMaintenance":
            case "runIdleMaintenance":
            case "abortIdleMaintenance":
            case "shutdown":
            case "setDebugFlags":
            case "createUserStorageKeys":
            case "destroyUserStorageKeys":
            case "unlockCeStorage":
            case "lockCeStorage":
            case "prepareUserStorage":
            case "destroyUserStorage":
            case "setCeStorageProtection":
            case "benchmark":
            case "fstrim":
            case "commitChanges":
            case "startCheckpoint":
            case "abortChanges":
            case "fixupAppDir":
            case "disableAppDataIsolation":
            case "setCloudMediaProvider":
                return true;
            default:
                return false;
        }
    }

    private static boolean matches(String returnType, String[] actual, String expectedReturnType,
            String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < expectedParameterTypes.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
