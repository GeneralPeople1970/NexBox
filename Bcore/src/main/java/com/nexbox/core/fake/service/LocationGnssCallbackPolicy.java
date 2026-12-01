package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;

import java.lang.reflect.Method;

final class LocationGnssCallbackPolicy {
    private static final String STATUS = "android.location.IGnssStatusListener";
    private static final String NMEA = "android.location.IGnssNmeaListener";
    private static final String MEASUREMENTS = "android.location.IGnssMeasurementsListener";
    private static final String ANTENNA = "android.location.IGnssAntennaInfoListener";
    private static final String NAVIGATION = "android.location.IGnssNavigationMessageListener";
    private static final String MEASUREMENT_REQUEST = "android.location.GnssMeasurementRequest";
    private static final String LOCATION_MANAGER = "android.location.ILocationManager";

    private LocationGnssCallbackPolicy() { }

    enum BatchOperationDecision {
        OWNER_BACKEND_UNAVAILABLE,
        SIGNATURE_UNSUPPORTED,
        NONE
    }

    static boolean handles(String methodName) {
        return layoutFor(methodName) != null;
    }

    static BatchOperationDecision classifyUnownedBatchOperation(String declaringClass,
            String methodName, String returnType, String... parameterTypes) {
        if (!"flushGnssBatch".equals(methodName)) return BatchOperationDecision.NONE;
        return LOCATION_MANAGER.equals(declaringClass) && "void".equals(returnType)
                && parameterTypes != null && parameterTypes.length == 0
                ? BatchOperationDecision.OWNER_BACKEND_UNAVAILABLE
                : BatchOperationDecision.SIGNATURE_UNSUPPORTED;
    }

    static boolean isGuestRegistrationMethodName(String methodName) {
        if (methodName == null) return false;
        return "startGnssBatch".equals(methodName)
                || (methodName.startsWith("registerGnss")
                    && (methodName.endsWith("Callback") || methodName.endsWith("Listener")))
                || (methodName.startsWith("addGnss")
                    && (methodName.endsWith("Listener") || methodName.endsWith("Callback")));
    }

    static boolean isGuestRemovalMethodName(String methodName) {
        if (methodName == null) return false;
        return "stopGnssBatch".equals(methodName)
                || methodName.startsWith("unregisterGnss")
                || methodName.startsWith("removeGnss")
                || "unregisterAntennaInfoListener".equals(methodName);
    }

    static void rejectGuestRegistration(Method method) {
        Layout layout = method == null ? null : layoutFor(method.getName());
        String reason = (layout != null && layout.matches(method)
                || method != null && "startGnssBatch".equals(method.getName()))
                ? "gnss_callback_backend_unavailable"
                : "gnss_callback_signature_unsupported";
        ServiceContractDiagnostics.record("LocationManager",
                method == null ? "gnssCallback" : method.getName(), "rejected", reason);
        throw new UnsupportedOperationException("Guest GNSS callbacks are not supported");
    }

    static void validateGuestRemoval(Method method, Object[] arguments) {
        if (method == null || !isGuestRemovalMethodName(method.getName())) {
            reject(method, "gnss_callback_signature_unsupported", true);
        }
        if ("stopGnssBatch".equals(method.getName())) {
            reject(method, "gnss_callback_backend_unavailable", true);
        }
        validateAndRewrite(method, arguments, null, null);
    }

    static void validateAndRewrite(Method method, Object[] arguments, String guestPackage,
            String hostPackage) {
        Layout layout = method == null ? null : layoutFor(method.getName());
        if (layout == null || !layout.matches(method)) {
            reject(method, "gnss_callback_signature_unsupported", true);
        }
        Class<?>[] parameterTypes = method.getParameterTypes();
        int callbackIndex = layout.callbackIndexFor(method);
        int packageIndex = layout.packageIndexFor(method);
        if (packageIndex >= 0) {
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                reject(method, "gnss_guest_generation_unavailable", false);
            }
        }
        if (arguments == null || arguments.length != parameterTypes.length
                || callbackIndex >= arguments.length
                || !(arguments[callbackIndex] instanceof IInterface)) {
            reject(method, "gnss_callback_arguments_invalid", false);
        }
        IInterface callback = (IInterface) arguments[callbackIndex];
        IBinder callbackBinder;
        try {
            callbackBinder = callback.asBinder();
            if (callbackBinder == null || !callbackBinder.isBinderAlive()
                    || !layout.callbackDescriptor.equals(callbackBinder.getInterfaceDescriptor())
                    || callbackBinder.queryLocalInterface(layout.callbackDescriptor) != callback) {
                reject(method, "gnss_callback_not_local", false);
            }
        } catch (SecurityException failure) {
            throw failure;
        } catch (Throwable failure) {
            reject(method, "gnss_callback_not_local", false);
        }
        if (packageIndex < 0) return;
        if (guestPackage == null || guestPackage.isEmpty() || hostPackage == null
                || hostPackage.isEmpty()) {
            reject(method, "gnss_caller_identity_unavailable", false);
        }
        if (arguments[packageIndex] == null
                || !guestPackage.equals(arguments[packageIndex])) {
            reject(method, "gnss_package_not_owned_by_current_guest", false);
        }
        arguments[packageIndex] = hostPackage;
    }

    private static Layout layoutFor(String methodName) {
        switch (methodName) {
            case "registerGnssStatusCallback":
                return Layout.registration(STATUS, 0, 1);
            case "unregisterGnssStatusCallback":
                return Layout.removal(STATUS);
            case "registerGnssNmeaCallback":
                return Layout.registration(NMEA, 0, 1);
            case "unregisterGnssNmeaCallback":
                return Layout.removal(NMEA);
            case "addGnssMeasurementsListener":
                return Layout.measurementRegistration();
            case "removeGnssMeasurementsListener":
                return Layout.removal(MEASUREMENTS);
            case "addGnssAntennaInfoListener":
                return Layout.registration(ANTENNA, 0, 1);
            case "removeGnssAntennaInfoListener":
                return Layout.removal(ANTENNA);
            case "addGnssNavigationMessageListener":
                return Layout.registration(NAVIGATION, 0, 1);
            case "removeGnssNavigationMessageListener":
                return Layout.removal(NAVIGATION);
            default:
                return null;
        }
    }

    private static void reject(Method method, String reason, boolean unsupported) {
        ServiceContractDiagnostics.record("LocationManager",
                method == null ? "gnssCallback" : method.getName(), "rejected", reason);
        if (unsupported) {
            throw new UnsupportedOperationException("Unsupported guest GNSS callback signature");
        }
        throw new SecurityException("GNSS callback must belong to the current guest process");
    }

    private static final class Layout {
        final String callbackDescriptor;
        final int callbackIndex;
        final int packageIndex;
        final boolean allowBooleanResult;
        final boolean measurementRequest;

        private Layout(String callbackDescriptor, int callbackIndex, int packageIndex,
                boolean allowBooleanResult, boolean measurementRequest) {
            this.callbackDescriptor = callbackDescriptor;
            this.callbackIndex = callbackIndex;
            this.packageIndex = packageIndex;
            this.allowBooleanResult = allowBooleanResult;
            this.measurementRequest = measurementRequest;
        }

        static Layout registration(String descriptor, int callbackIndex, int packageIndex) {
            return new Layout(descriptor, callbackIndex, packageIndex, true, false);
        }

        static Layout removal(String descriptor) {
            return new Layout(descriptor, 0, -1, false, false);
        }

        static Layout measurementRegistration() {
            return new Layout(MEASUREMENTS, 0, 1, true, true);
        }

        int callbackIndexFor(Method method) {
            Class<?>[] parameters = method.getParameterTypes();
            return measurementRequest && parameters.length >= 3
                    && MEASUREMENT_REQUEST.equals(parameters[0].getName()) ? 1 : callbackIndex;
        }

        int packageIndexFor(Method method) {
            Class<?>[] parameters = method.getParameterTypes();
            return measurementRequest && parameters.length >= 3
                    && MEASUREMENT_REQUEST.equals(parameters[0].getName()) ? 2 : packageIndex;
        }

        boolean matches(Method method) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getReturnType() != void.class
                    && (!allowBooleanResult || method.getReturnType() != boolean.class)) {
                return false;
            }
            if (packageIndex < 0) {
                return method.getReturnType() == void.class && parameters.length == 1
                        && callbackDescriptor.equals(parameters[0].getName());
            }
            if (measurementRequest && parameters.length >= 3 && parameters.length <= 5
                    && MEASUREMENT_REQUEST.equals(parameters[0].getName())
                    && callbackDescriptor.equals(parameters[1].getName())
                    && parameters[2] == String.class) {
                return onlyStringTail(parameters, 3);
            }
            if (parameters.length < 2 || parameters.length > 4
                    || !callbackDescriptor.equals(parameters[callbackIndex].getName())
                    || parameters[packageIndex] != String.class) {
                if ("addGnssMeasurementsListener".equals(method.getName())
                        && parameters.length >= 3 && parameters.length <= 5
                        && MEASUREMENT_REQUEST.equals(parameters[0].getName())
                        && callbackDescriptor.equals(parameters[1].getName())
                        && parameters[2] == String.class) {
                    return onlyStringTail(parameters, 3);
                }
                return false;
            }
            return onlyStringTail(parameters, 2);
        }

        private static boolean onlyStringTail(Class<?>[] parameters, int firstTailIndex) {
            for (int index = firstTailIndex; index < parameters.length; index++) {
                if (parameters[index] != String.class) return false;
            }
            return true;
        }
    }
}
