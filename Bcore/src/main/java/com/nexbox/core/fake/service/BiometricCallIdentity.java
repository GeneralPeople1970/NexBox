package com.nexbox.core.fake.service;

import android.os.Parcel;
import android.os.Parcelable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.utils.SystemCallIdentity;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Only verified ordinary biometric operations are delegated to the host's real hardware. */
final class BiometricCallIdentity {
    private static final String BINDER = "android.os.IBinder";
    private static final String STRING = "java.lang.String";
    private static final String FINGER_RECEIVER = "android.hardware.fingerprint.IFingerprintServiceReceiver";
    private static final String AUTH_RECEIVER = "android.hardware.biometrics.IBiometricServiceReceiver";
    private static final String OPTIONS = "android.hardware.fingerprint.FingerprintAuthenticateOptions";
    private static final String FINGERPRINT_SERVICE = "android.hardware.fingerprint.IFingerprintService";
    private static final String AUTH_SERVICE = "android.hardware.biometrics.IAuthService";

    private BiometricCallIdentity() { }

    static Object[] map(boolean fingerprint, Method method, Object[] args) throws Throwable {
        if (isFrameworkMetadataSignature(fingerprint, method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType(), method.getParameterTypes())) {
            return args == null ? new Object[0] : args.clone();
        }
        String name = method.getName();
        if (fingerprint && contains(name, "enroll", "cancelEnrollment", "remove", "removeAll", "rename",
                "generateChallenge", "revokeChallenge", "resetLockout", "invalidateAuthenticatorId",
                "prepareForAuthentication", "startPreparedClient", "cancelAuthenticationFromService",
                "detectFingerprint", "cancelFingerprintDetect")
                || !fingerprint && contains(name, "invalidateAuthenticatorIds", "resetLockout",
                "resetLockoutTimeBound", "setIdentityCheckTestStatus", "createTestSession")) {
            ServiceContractDiagnostics.record("Biometric", name, "rejected", "system_management_operation");
            throw new SecurityException("Guest biometric management is unavailable");
        }
        if (fingerprint) {
            if ("authenticate".equals(name)) {
                if (matches(method, BINDER, "long", FINGER_RECEIVER, OPTIONS)) {
                    requirePermission(true, method);
                    Object[] mapped = args.clone();
                    mapped[3] = options(args[3]);
                    return mapped;
                }
                if (matches(method, BINDER, "long", "int", "int", FINGER_RECEIVER, STRING)) {
                    return arguments(method, args, true, 5, -1, 3);
                }
                if (matches(method, BINDER, "long", "int", "int", FINGER_RECEIVER, STRING, STRING, "boolean")) {
                    return arguments(method, args, true, 5, 6, 3);
                }
            } else if ("cancelAuthentication".equals(name)) {
                if (matches(method, BINDER, STRING)) return arguments(method, args, true, 1, -1, -1);
                if (matches(method, BINDER, STRING, "long")) return arguments(method, args, true, 1, -1, -1);
                if (matches(method, BINDER, STRING, STRING, "long")) return arguments(method, args, true, 1, 2, -1);
            } else if (contains(name, "getEnrolledFingerprints", "hasEnrolledFingerprintsDeprecated")) {
                if (matches(method, "int", STRING)) return arguments(method, args, true, 1, -1, 0);
                if (matches(method, "int", STRING, STRING)) return arguments(method, args, true, 1, 2, 0);
            } else if ("hasEnrolledFingerprints".equals(name) && matches(method, "int", STRING)) {
                return arguments(method, args, true, 1, -1, 0);
            } else if (contains(name, "isHardwareDetected", "isHardwareDetectedDeprecated")) {
                if (matches(method, STRING)) return arguments(method, args, true, 0, -1, -1);
                if (matches(method, STRING, STRING)) return arguments(method, args, true, 0, 1, -1);
            } else if ("getSensorPropertiesInternal".equals(name) && matches(method, STRING)) {
                return arguments(method, args, true, 0, -1, -1);
            }
        } else {
            if ("authenticate".equals(name) && matches(method, BINDER, "long", "int", AUTH_RECEIVER,
                    STRING, "android.hardware.biometrics.PromptInfo")) {
                return arguments(method, args, false, 4, -1, 2);
            }
            if ("cancelAuthentication".equals(name)) {
                if (matches(method, BINDER, STRING)) return arguments(method, args, false, 1, -1, -1);
                if (matches(method, BINDER, STRING, "long")) return arguments(method, args, false, 1, -1, -1);
            }
            if ("canAuthenticate".equals(name)) {
                if (matches(method, STRING, "int", "int") || matches(method, STRING, "int", "int", "int")) {
                    return arguments(method, args, false, 0, -1, 1);
                }
            }
            if (contains(name, "hasEnrolledBiometrics", "getEnrollmentStatusList") && matches(method, "int", STRING)) {
                return arguments(method, args, false, 1, -1, 0);
            }
            if (contains(name, "getSensorProperties", "getBiometricSensorStrengths") && matches(method, STRING)) {
                return arguments(method, args, false, 0, -1, -1);
            }
            if (contains(name, "getButtonLabel", "getPromptMessage", "getSettingName")
                    && (matches(method, "int", STRING, "int") || matches(method, "int", STRING, "int", "int"))) {
                return arguments(method, args, false, 1, -1, 0);
            }
            if ("getAuthenticatorIds".equals(name) && matches(method, "int")) {
                // Keystore may query these IDs without USE_BIOMETRIC; only cross-user
                // access is privileged. Keep the real IDs and platform's authorization.
                VirtualUserQueries.current();
                requireUser((Integer) args[0]);
                Object[] mapped = args.clone();
                mapped[0] = NexBoxCore.getHostUserId();
                return mapped;
            }
            if ("getLastAuthenticationTime".equals(name) && matches(method, "int", "int")) {
                return arguments(method, args, false, -1, -1, 0);
            }
        }
        ServiceContractDiagnostics.record("Biometric", name, "rejected", "unsupported_method_signature");
        throw new SecurityException("Unsupported guest biometric method signature");
    }

    static boolean isFrameworkMetadataSignature(boolean fingerprint, String declaringClass,
            String methodName, Class<?> returnType, Class<?>[] parameterTypes) {
        String expectedService = fingerprint ? FINGERPRINT_SERVICE : AUTH_SERVICE;
        return expectedService.equals(declaringClass) && parameterTypes.length == 0
                && (("getInterfaceVersion".equals(methodName) && returnType == int.class)
                || ("getInterfaceHash".equals(methodName) && returnType == String.class));
    }

    private static Object[] arguments(Method method, Object[] args, boolean fingerprint,
            int packageIndex, int tagIndex, int userIndex) throws Throwable {
        requirePermission(fingerprint, method);
        Object[] mapped;
        if (packageIndex >= 0) {
            requirePackage(args[packageIndex]);
            mapped = SystemCallIdentity.packageArguments(args, packageIndex, tagIndex, "biometric." + method.getName());
        } else mapped = args.clone();
        if (userIndex >= 0) {
            requireUser((Integer) args[userIndex]);
            if (mapped == args) mapped = args.clone();
            mapped[userIndex] = NexBoxCore.getHostUserId();
        }
        return mapped;
    }

    static List<Set<String>> requiredGuestPermissionGroups(boolean fingerprint, String method) {
        if (fingerprint) {
            if ("authenticate".equals(method) || "cancelAuthentication".equals(method)) {
                return Collections.singletonList(setOf(
                        "android.permission.USE_FINGERPRINT", "android.permission.USE_BIOMETRIC"));
            }
            if (contains(method, "getEnrolledFingerprints", "hasEnrolledFingerprints",
                    "hasEnrolledFingerprintsDeprecated", "isHardwareDetected",
                    "isHardwareDetectedDeprecated")) {
                return Collections.singletonList(Collections.singleton("android.permission.USE_FINGERPRINT"));
            }
            if ("getSensorPropertiesInternal".equals(method)) {
                return Collections.singletonList(Collections.singleton("android.permission.USE_BIOMETRIC_INTERNAL"));
            }
            return Collections.emptyList();
        }
        if (contains(method, "authenticate", "cancelAuthentication", "canAuthenticate",
                "getButtonLabel",
                "getPromptMessage", "getSettingName", "getLastAuthenticationTime")) {
            return Collections.singletonList(Collections.singleton("android.permission.USE_BIOMETRIC"));
        }
        if ("hasEnrolledBiometrics".equals(method)) {
            return Collections.singletonList(Collections.singleton("android.permission.USE_BIOMETRIC_INTERNAL"));
        }
        if ("getEnrollmentStatusList".equals(method)) {
            return Collections.singletonList(Collections.singleton("android.permission.SET_BIOMETRIC_DIALOG_ADVANCED"));
        }
        if ("getSensorProperties".equals(method)) {
            return Collections.singletonList(Collections.singleton("android.permission.TEST_BIOMETRIC"));
        }
        if ("getBiometricSensorStrengths".equals(method)) {
            ArrayList<Set<String>> groups = new ArrayList<>(2);
            groups.add(Collections.singleton("android.permission.USE_BIOMETRIC"));
            groups.add(Collections.singleton("android.permission.ACCESS_BIOMETRIC_SENSOR_STRENGTHS"));
            return Collections.unmodifiableList(groups);
        }
        return Collections.emptyList();
    }

    private static void requirePermission(boolean fingerprint, Method method) throws Throwable {
        List<Set<String>> groups = requiredGuestPermissionGroups(fingerprint, method.getName());
        if (groups.isEmpty()) {
            ServiceContractDiagnostics.record("Biometric", method.getName(), "rejected",
                    "missing_guest_permission_policy");
            throw new SecurityException("Biometric guest permission policy is unavailable");
        }
        for (Set<String> group : groups) {
            GuestPermissionChecks.requireDeclaredAny(group.toArray(new String[0]));
        }
    }

    private static Set<String> setOf(String... values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(values)));
    }

    private static void requirePackage(Object packageName) {
        if (!BActivityThread.getAppPackageName().equals(packageName) && !NexBoxCore.getHostPkg().equals(packageName)) {
            throw new SecurityException("Biometric caller is not the bound guest");
        }
    }

    private static void requireUser(int userId) {
        if (userId != BActivityThread.getUserId() && userId != NexBoxCore.getHostUserId()) {
            throw new SecurityException("Biometric request targets another Android user");
        }
    }

    private static Object options(Object original) throws Throwable {
        if (!(original instanceof Parcelable) || !OPTIONS.equals(original.getClass().getName())
                || original.getClass().getClassLoader() != Parcel.class.getClassLoader()) {
            throw new IllegalArgumentException("Invalid fingerprint authenticate options");
        }
        Class<?> type = original.getClass();
        requirePackage(call(type, "getOpPackageName", original, new Class<?>[0]));
        requireUser((Integer) call(type, "getUserId", original, new Class<?>[0]));
        Field creatorField;
        try { creatorField = type.getDeclaredField("CREATOR"); }
        catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            creatorField = null;
            for (Field candidate : HiddenApiBypass.getStaticFields(type)) if ("CREATOR".equals(candidate.getName())) creatorField = candidate;
            if (creatorField == null) throw ordinaryFailure;
        }
        if (creatorField.getDeclaringClass() != type || !java.lang.reflect.Modifier.isStatic(creatorField.getModifiers())) {
            throw new IllegalStateException("Unexpected fingerprint options codec owner");
        }
        creatorField.setAccessible(true);
        Object codec = creatorField.get(null);
        if (!(codec instanceof Parcelable.Creator<?>)) throw new IllegalStateException("Fingerprint options codec unavailable");
        Parcel parcel = Parcel.obtain();
        Object copy;
        try {
            ((Parcelable) original).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            copy = ((Parcelable.Creator<?>) codec).createFromParcel(parcel);
            if (copy == null || copy == original || copy.getClass() != type || parcel.dataPosition() != parcel.dataSize()) {
                throw new IllegalStateException("Fingerprint options copy failed");
            }
        } finally { parcel.recycle(); }
        FrameworkMemberAccess.Member.FINGERPRINT_AUTH_USER.write(copy, NexBoxCore.getHostUserId());
        call(type, "setOpPackageName", copy, new Class<?>[]{String.class}, NexBoxCore.getHostPkg());
        call(type, "setAttributionTag", copy, new Class<?>[]{String.class}, (Object) null);
        if ((Integer) call(type, "getUserId", copy, new Class<?>[0]) != NexBoxCore.getHostUserId()
                || !NexBoxCore.getHostPkg().equals(call(type, "getOpPackageName", copy, new Class<?>[0]))
                || call(type, "getAttributionTag", copy, new Class<?>[0]) != null) {
            throw new IllegalStateException("Fingerprint transport identity did not update");
        }
        return copy;
    }

    private static Object call(Class<?> type, String name, Object receiver, Class<?>[] parameters,
            Object... values) throws ReflectiveOperationException {
        Method method;
        try { method = type.getDeclaredMethod(name, parameters); }
        catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            method = HiddenApiBypass.getDeclaredMethod(type, name, parameters);
        }
        method.setAccessible(true);
        return method.invoke(receiver, values);
    }

    private static boolean matches(Method method, String... expected) {
        Class<?>[] types = method.getParameterTypes();
        String[] actual = new String[types.length];
        for (int i = 0; i < types.length; i++) actual[i] = types[i].getName();
        return Arrays.equals(actual, expected);
    }

    private static boolean contains(String value, String... expected) {
        for (String candidate : expected) if (candidate.equals(value)) return true;
        return false;
    }
}
