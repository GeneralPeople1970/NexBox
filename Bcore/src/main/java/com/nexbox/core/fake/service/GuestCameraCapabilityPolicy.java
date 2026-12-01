package com.nexbox.core.fake.service;

import android.system.OsConstants;

final class GuestCameraCapabilityPolicy {
    static final String CAMERA_SERVICE = "media.camera";

    private GuestCameraCapabilityPolicy() { }

    static boolean blocksServiceLookup(boolean cameraUnavailable, String serviceName) {
        return cameraUnavailable && CAMERA_SERVICE.equals(serviceName);
    }

    static boolean hidesSystemFeature(boolean cameraUnavailable, String featureName) {
        return cameraUnavailable && featureName != null
                && featureName.startsWith("android.hardware.camera");
    }

    static int legacyCameraCount(boolean cameraUnavailable) {
        return cameraUnavailable ? 0 : -1;
    }

    static int legacySetupResult(boolean cameraUnavailable) {
        return cameraUnavailable ? -OsConstants.ENODEV : Integer.MIN_VALUE;
    }

    static boolean rejectLegacyCamera1Open(boolean guestProcess,
            boolean virtualCameraBackendAvailable) {
        return guestProcess && !virtualCameraBackendAvailable;
    }

    static int legacyCamera1SetupResult(boolean guestProcess,
            boolean virtualCameraBackendAvailable) {
        return rejectLegacyCamera1Open(guestProcess, virtualCameraBackendAvailable)
                ? -OsConstants.ENODEV : Integer.MIN_VALUE;
    }
}
