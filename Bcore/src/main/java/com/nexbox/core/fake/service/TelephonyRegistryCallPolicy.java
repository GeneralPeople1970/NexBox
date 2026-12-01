package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import java.lang.reflect.Method;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;

final class TelephonyRegistryCallPolicy {
    private static final String LISTENER = "com.android.internal.telephony.IPhoneStateListener";
    private static final String LISTENER_DESCRIPTOR = LISTENER;
    private static final String SUBSCRIPTIONS_LISTENER =
            "com.android.internal.telephony.IOnSubscriptionsChangedListener";
    private static final String SATELLITE_STATE_LISTENER =
            "com.android.internal.telephony.ISatelliteStateChangeListener";
    private static final String CARRIER_PRIVILEGES_CALLBACK =
            "com.android.internal.telephony.ICarrierPrivilegesCallback";
    private static final String CARRIER_CONFIG_LISTENER =
            "com.android.internal.telephony.ICarrierConfigChangeListener";
    private static final String INT_ARRAY = "[I";

    private TelephonyRegistryCallPolicy() { }

    enum StateListenerDecision {
        REGISTRATION_UNAVAILABLE,
        REMOVAL_LOCAL,
        SIGNATURE_UNSUPPORTED,
        NONE
    }

    enum SubscriptionListenerKind {
        SUBSCRIPTIONS,
        OPPORTUNISTIC,
        ANY
    }

    static final class SubscriptionListenerLayout {
        final int packageIndex;
        final int listenerIndex;
        final SubscriptionListenerKind kind;
        final boolean registration;

        SubscriptionListenerLayout(int packageIndex, int listenerIndex,
                SubscriptionListenerKind kind, boolean registration) {
            this.packageIndex = packageIndex;
            this.listenerIndex = listenerIndex;
            this.kind = kind;
            this.registration = registration;
        }
    }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }

    static StateListenerDecision classifyStateListener(String declaringClass, String methodName,
            String returnType, String... parameterTypes) {
        if (!isStateListenerMethod(methodName)) return StateListenerDecision.NONE;
        if (!"com.android.internal.telephony.ITelephonyRegistry".equals(declaringClass)) {
            return StateListenerDecision.SIGNATURE_UNSUPPORTED;
        }
        if (!"void".equals(returnType)) return StateListenerDecision.SIGNATURE_UNSUPPORTED;
        switch (methodName) {
            case "addSatelliteStateChangeListener":
                return matches(parameterTypes, SATELLITE_STATE_LISTENER,
                        "java.lang.String", "java.lang.String")
                        ? StateListenerDecision.REGISTRATION_UNAVAILABLE
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            case "removeSatelliteStateChangeListener":
                return matches(parameterTypes, SATELLITE_STATE_LISTENER, "java.lang.String")
                        ? StateListenerDecision.REMOVAL_LOCAL
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            case "addCarrierPrivilegesCallback":
                return matches(parameterTypes, "int", CARRIER_PRIVILEGES_CALLBACK,
                        "java.lang.String", "java.lang.String")
                        ? StateListenerDecision.REGISTRATION_UNAVAILABLE
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            case "removeCarrierPrivilegesCallback":
                return matches(parameterTypes, CARRIER_PRIVILEGES_CALLBACK, "java.lang.String")
                        ? StateListenerDecision.REMOVAL_LOCAL
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            case "addCarrierConfigChangeListener":
                return matches(parameterTypes, CARRIER_CONFIG_LISTENER,
                        "java.lang.String", "java.lang.String")
                        ? StateListenerDecision.REGISTRATION_UNAVAILABLE
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            case "removeCarrierConfigChangeListener":
                return matches(parameterTypes, CARRIER_CONFIG_LISTENER, "java.lang.String")
                        ? StateListenerDecision.REMOVAL_LOCAL
                        : StateListenerDecision.SIGNATURE_UNSUPPORTED;
            default:
                return StateListenerDecision.SIGNATURE_UNSUPPORTED;
        }
    }

    static boolean isStateListenerMethod(String methodName) {
        if (methodName == null) return false;
        switch (methodName) {
            case "addSatelliteStateChangeListener":
            case "removeSatelliteStateChangeListener":
            case "addCarrierPrivilegesCallback":
            case "removeCarrierPrivilegesCallback":
            case "addCarrierConfigChangeListener":
            case "removeCarrierConfigChangeListener":
                return true;
            default:
                return false;
        }
    }

    static SubscriptionListenerLayout subscriptionListenerLayout(Method method) {
        if (method == null || method.getReturnType() != void.class) return null;
        Class<?>[] types = method.getParameterTypes();
        String name = method.getName();
        if ("addOnSubscriptionsChangedListener".equals(name)
                || "addOnOpportunisticSubscriptionsChangedListener".equals(name)) {
            SubscriptionListenerKind kind =
                    "addOnOpportunisticSubscriptionsChangedListener".equals(name)
                            ? SubscriptionListenerKind.OPPORTUNISTIC
                            : SubscriptionListenerKind.SUBSCRIPTIONS;
            if (matches(types, String.class, SUBSCRIPTIONS_LISTENER)) {
                return new SubscriptionListenerLayout(0, 1, kind, true);
            }
            if (matches(types, String.class, String.class, SUBSCRIPTIONS_LISTENER)) {
                return new SubscriptionListenerLayout(0, 2, kind, true);
            }
            return null;
        }
        if ("removeOnSubscriptionsChangedListener".equals(name)
                || "removeOnOpportunisticSubscriptionsChangedListener".equals(name)) {
            SubscriptionListenerKind kind =
                    "removeOnOpportunisticSubscriptionsChangedListener".equals(name)
                            ? SubscriptionListenerKind.OPPORTUNISTIC
                            : SubscriptionListenerKind.ANY;
            return matches(types, String.class, SUBSCRIPTIONS_LISTENER)
                    ? new SubscriptionListenerLayout(0, 1, kind, false) : null;
        }
        return null;
    }

    static void rewriteSubscriptionListenerPackage(Method method, Object[] arguments,
            SubscriptionListenerLayout layout) {
        if (layout == null || arguments == null || layout.packageIndex >= arguments.length
                || !(arguments[layout.packageIndex] instanceof String)) {
            rejectSubscriptionListener(method, "unsupported_listener_signature",
                    "Unsupported TelephonyRegistry subscription-listener signature");
        }
        String guestPackage = BActivityThread.getAppPackageName();
        String packageName = (String) arguments[layout.packageIndex];
        String hostPackage = NexBoxCore.getHostPkg();
        if (guestPackage == null || guestPackage.isEmpty() || !guestPackage.equals(packageName)) {
            rejectSubscriptionListener(method, "package_not_owned_by_current_guest",
                    "TelephonyRegistry package must match the current guest");
        }
        if (hostPackage == null || hostPackage.isEmpty()) {
            rejectSubscriptionListener(method, "host_identity_unavailable",
                    "TelephonyRegistry host identity is unavailable");
        }
        arguments[layout.packageIndex] = hostPackage;
    }

    static void rejectSubscriptionListener(Method method, String reason, String message) {
        ServiceContractDiagnostics.record("TelephonyRegistry",
                method == null ? "subscriptionListener" : method.getName(), "rejected", reason);
        throw new SecurityException(message);
    }

    static int eventListPackageIndex(Method method) {
        if (method == null || !isEventListMethod(method.getName())
                || method.getReturnType() != void.class) return -1;
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (matches(parameterTypes, boolean.class, boolean.class, int.class,
                String.class, String.class, LISTENER, INT_ARRAY, boolean.class)) {
            return 3;
        }
        if (matches(parameterTypes, int.class, String.class, String.class,
                LISTENER, INT_ARRAY, boolean.class)) {
            return 1;
        }
        return -1;
    }

    static int legacyPackageIndex(Method method) {
        if (method == null || method.getReturnType() != void.class) return -1;
        Class<?>[] types = method.getParameterTypes();
        String name = method.getName();
        if ("listen".equals(name)) {
            return matches(types, String.class, LISTENER, int.class, boolean.class) ? 0 : -1;
        }
        if (!"listenForSubscriber".equals(name)) return -1;
        if (matches(types, int.class, String.class, LISTENER, int.class, boolean.class)) {
            return 1;
        }
        if (matches(types, int.class, String.class, String.class,
                LISTENER, int.class, boolean.class)) {
            return 1;
        }
        return -1;
    }

    static void rewriteLegacyPackage(Method method, Object[] arguments) {
        rewriteKnownPackage(method, arguments, legacyPackageIndex(method));
    }

    static void rewriteEventListPackage(Method method, Object[] arguments) {
        int packageIndex = eventListPackageIndex(method);
        if (packageIndex < 0) {
            if (NexBoxCore.get().isGuestProcess() && method != null
                    && isEventListMethod(method.getName())) {
                ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                        "rejected", "unsupported_event_list_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest TelephonyRegistry event-list signature");
            }
            return;
        }
        rewriteKnownPackage(method, arguments, packageIndex);
    }

    static boolean shouldRejectGuestPhoneStateRegistration(Method method, Object[] arguments,
            boolean guestProcess) {
        if (!guestProcess || method == null || !isPhoneStateListenerRegistrationMethod(
                method.getName())) return false;
        int eventIndex = eventIndex(method);
        if (eventIndex < 0 || arguments == null || eventIndex >= arguments.length) return true;
        return hasActiveEvents(method.getName(), arguments, eventIndex);
    }

    static boolean shouldRejectGuestPhoneStateRegistration(String methodName,
            String[] parameterTypes, Object[] arguments, boolean guestProcess) {
        if (!guestProcess || !isPhoneStateListenerRegistrationMethod(methodName)) return false;
        int eventIndex = eventIndex(methodName, parameterTypes);
        if (eventIndex < 0 || arguments == null || eventIndex >= arguments.length) return true;
        return hasActiveEvents(methodName, arguments, eventIndex);
    }

    static boolean isPhoneStateListenerRegistrationMethod(String methodName) {
        return "listen".equals(methodName) || "listenForSubscriber".equals(methodName)
                || isEventListMethod(methodName);
    }

    private static void rewriteKnownPackage(Method method, Object[] arguments, int packageIndex) {
        if (packageIndex < 0) {
            if (NexBoxCore.get().isGuestProcess() && method != null
                    && isRegistrationMethod(method.getName())) {
                ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                        "rejected", "unsupported_registration_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest TelephonyRegistry registration signature");
            }
            return;
        }
        if (NexBoxCore.get().isGuestProcess()
                && (arguments == null || packageIndex >= arguments.length
                        || !(arguments[packageIndex] instanceof String))) {
            rejectGuestPackage(method, "package_not_owned_by_current_guest");
        }
        if (arguments == null || packageIndex >= arguments.length
                || !(arguments[packageIndex] instanceof String)) return;
        String packageName = (String) arguments[packageIndex];
        if (NexBoxCore.get().isGuestProcess()) {
            String guestPackage = BActivityThread.getAppPackageName();
            if (guestPackage == null || guestPackage.isEmpty() || !guestPackage.equals(packageName)) {
                rejectGuestPackage(method, "package_not_owned_by_current_guest");
            }
            int callbackIndex = callbackIndex(method);
            int eventIndex = eventIndex(method);
            if (eventIndex < 0) {
                rejectGuestPackage(method, "unsupported_registration_signature");
            }
            if (hasActiveEvents(method.getName(), arguments, eventIndex)) {
                try {
                    VirtualUserQueries.current();
                } catch (Exception failure) {
                    rejectGuestPackage(method, "guest_generation_unavailable");
                }
            }
            String hostPackage = NexBoxCore.getHostPkg();
            if (hostPackage == null || hostPackage.isEmpty()) {
                rejectGuestPackage(method, "host_identity_unavailable");
            }
            requireLocalPhoneStateListener(method, arguments, callbackIndex);
            arguments[packageIndex] = hostPackage;
            return;
        }
        if (NexBoxCore.get().isInstalled(packageName, NexBoxCore.getUserId())) {
            arguments[packageIndex] = NexBoxCore.getHostPkg();
        }
    }

    private static void rejectGuestPackage(Method method, String reason) {
        ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                "rejected", reason);
        throw new SecurityException("TelephonyRegistry package must match the current guest");
    }

    private static int callbackIndex(Method method) {
        if (method == null || method.getReturnType() != void.class) return -1;
        Class<?>[] types = method.getParameterTypes();
        if ("listen".equals(method.getName())
                && matches(types, String.class, LISTENER, int.class, boolean.class)) {
            return 1;
        }
        if ("listenForSubscriber".equals(method.getName())) {
            if (matches(types, int.class, String.class, LISTENER, int.class, boolean.class)) {
                return 2;
            }
            if (matches(types, int.class, String.class, String.class,
                    LISTENER, int.class, boolean.class)) {
                return 3;
            }
        }
        if ("listenWithEventList".equals(method.getName())
                || "listenWithEventListForSubscriber".equals(method.getName())) {
            if (matches(types, boolean.class, boolean.class, int.class, String.class,
                    String.class, LISTENER, INT_ARRAY, boolean.class)) {
                return 5;
            }
            if (matches(types, int.class, String.class, String.class,
                    LISTENER, INT_ARRAY, boolean.class)) {
                return 3;
            }
        }
        return -1;
    }

    static boolean hasActiveEvents(String methodName, Object[] arguments, int eventIndex) {
        if (arguments == null || eventIndex < 0 || eventIndex >= arguments.length) {
            return false;
        }
        Object eventValue = arguments[eventIndex];
        if (isEventListMethod(methodName)) {
            return !(eventValue instanceof int[]) || ((int[]) eventValue).length > 0;
        }
        return eventValue instanceof Integer && (Integer) eventValue != 0;
    }

    static int eventIndex(Method method) {
        if (method == null || method.getReturnType() != void.class) return -1;
        Class<?>[] types = method.getParameterTypes();
        String[] typeNames = new String[types.length];
        for (int index = 0; index < types.length; index++) {
            typeNames[index] = types[index].getName();
        }
        return eventIndex(method.getName(), typeNames);
    }

    static int eventIndex(String name, String[] types) {
        if (name == null || types == null) return -1;
        if ("listen".equals(name)
                && matches(types, "java.lang.String", LISTENER, "int", "boolean")) {
            return 2;
        }
        if ("listenForSubscriber".equals(name)) {
            if (matches(types, "int", "java.lang.String", LISTENER, "int", "boolean")) {
                return 3;
            }
            if (matches(types, "int", "java.lang.String", "java.lang.String",
                    LISTENER, "int", "boolean")) {
                return 4;
            }
        }
        if ("listenWithEventList".equals(name) || "listenWithEventListForSubscriber".equals(name)) {
            if (matches(types, "boolean", "boolean", "int", "java.lang.String",
                    "java.lang.String", LISTENER, INT_ARRAY, "boolean")) {
                return 6;
            }
            if (matches(types, "int", "java.lang.String", "java.lang.String",
                    LISTENER, INT_ARRAY, "boolean")) {
                return 4;
            }
        }
        return -1;
    }

    private static void requireLocalPhoneStateListener(Method method, Object[] arguments,
            int callbackIndex) {
        if (arguments == null || arguments.length != method.getParameterTypes().length
                || callbackIndex < 0 || callbackIndex >= arguments.length
                || !(arguments[callbackIndex] instanceof IInterface)) {
            rejectCallback(method, "unsupported_callback_signature");
        }
        IInterface callback = (IInterface) arguments[callbackIndex];
        IBinder binder = callback.asBinder();
        if (binder == null || !binder.isBinderAlive()
                || !LISTENER_DESCRIPTOR.equals(safeDescriptor(binder))
                || binder.queryLocalInterface(LISTENER_DESCRIPTOR) != callback) {
            rejectCallback(method, "callback_not_local");
        }
    }

    private static String safeDescriptor(IBinder binder) {
        try {
            return binder.getInterfaceDescriptor();
        } catch (RemoteException failure) {
            return null;
        }
    }

    private static void rejectCallback(Method method, String reason) {
        ServiceContractDiagnostics.record("TelephonyRegistry", method.getName(),
                "rejected", reason);
        throw new SecurityException(
                "TelephonyRegistry callback must belong to the current guest process");
    }

    static boolean shouldRecordRegistrationFailure(String methodName, Throwable failure) {
        if (!isRegistrationMethod(methodName) || failure == null) return false;
        return failure instanceof SecurityException || failure instanceof IllegalArgumentException;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, String second) {
        return actual.length == 2 && actual[0] == first && second.equals(actual[1].getName());
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, String second,
            Class<?> third, Class<?> fourth) {
        return actual.length == 4 && actual[0] == first && second.equals(actual[1].getName())
                && actual[2] == third && actual[3] == fourth;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second,
            Class<?> third, Class<?> fourth) {
        return actual.length == 4 && actual[0] == first && second.equals(actual[1].getName())
                && actual[2] == third && actual[3] == fourth;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second,
            String third, Class<?> fourth, Class<?> fifth) {
        return actual.length == 5 && actual[0] == first && actual[1] == second
                && third.equals(actual[2].getName()) && actual[3] == fourth
                && actual[4] == fifth;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second,
            Class<?> third, String fourth, Class<?> fifth, Class<?> sixth) {
        return actual.length == 6 && actual[0] == first && actual[1] == second
                && actual[2] == third && fourth.equals(actual[3].getName())
                && actual[4] == fifth && actual[5] == sixth;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second,
            String third) {
        return actual.length == 3 && actual[0] == first && actual[1] == second
                && third.equals(actual[2].getName());
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second, Class<?> third,
            Class<?> fourth, Class<?> fifth, String sixth, String seventh, Class<?> eighth) {
        return actual.length == 8 && actual[0] == first && actual[1] == second && actual[2] == third
                && actual[3] == fourth && actual[4] == fifth
                && sixth.equals(actual[5].getName()) && seventh.equals(actual[6].getName())
                && actual[7] == eighth;
    }

    private static boolean matches(Class<?>[] actual, Class<?> first, Class<?> second, Class<?> third,
            String fourth, String fifth, Class<?> sixth) {
        return actual.length == 6 && actual[0] == first && actual[1] == second && actual[2] == third
                && fourth.equals(actual[3].getName()) && fifth.equals(actual[4].getName())
                && actual[5] == sixth;
    }

    private static boolean isEventListMethod(String methodName) {
        return "listenWithEventList".equals(methodName)
                || "listenWithEventListForSubscriber".equals(methodName);
    }

    private static boolean isRegistrationMethod(String methodName) {
        if (methodName == null) return false;
        return "listen".equals(methodName)
                || "listenForSubscriber".equals(methodName)
                || "listenWithEventList".equals(methodName)
                || "listenWithEventListForSubscriber".equals(methodName)
                || isSubscriptionListenerRegistrationMethod(methodName);
    }

    private static boolean isSubscriptionListenerRegistrationMethod(String methodName) {
        return "addOnSubscriptionsChangedListener".equals(methodName)
                || "addOnOpportunisticSubscriptionsChangedListener".equals(methodName);
    }
}
