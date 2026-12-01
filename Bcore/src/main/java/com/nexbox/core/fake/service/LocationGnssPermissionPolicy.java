package com.nexbox.core.fake.service;

final class LocationGnssPermissionPolicy {
    private LocationGnssPermissionPolicy() { }

    static boolean requiresFineLocation(String methodName) {
        return "registerGnssStatusCallback".equals(methodName)
                || "registerGnssNmeaCallback".equals(methodName)
                || "addGnssMeasurementsListener".equals(methodName)
                || "addGnssNavigationMessageListener".equals(methodName);
    }
}
