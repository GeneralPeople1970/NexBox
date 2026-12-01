package com.nexbox.core.fake.service;

import android.os.IInterface;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.FrameworkMemberAccess.Member;
import com.nexbox.core.utils.compat.ParcelCompat;
import com.nexbox.reflection.utils.MemberCache;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Geocoder identity belongs to the host Binder transport; query data belongs to the guest. */
final class GeocoderIdentity {
    private static final String TAG = "GeocoderIdentity";
    private static final String ERROR = "NexBox geocoder identity adaptation failed";
    private static final AtomicLong NEXT_FAILURE_LOG = new AtomicLong();
    private static volatile Method legacyErrorCallback;
    private static volatile Method modernErrorCallback;

    private GeocoderIdentity() {}

    static boolean handles(String name) {
        return "getFromLocation".equals(name) || "getFromLocationName".equals(name)
                || "forwardGeocode".equals(name) || "reverseGeocode".equals(name);
    }

    static Object invoke(Object who, Method method, Object[] args) throws Throwable {
        Object[] mapped;
        try {
            mapped = rewrite(method, args);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            logFailure(method, "adaptIdentity", failure);
            return completeError(method, args, failure);
        }
        Slog.dLazy(TAG, () -> "action=" + method.getName()
                + " stage=" + (mapped == args ? "identityUnchanged" : "identityMapped")
                + (mapped == args ? " reason=not_owned"
                : " transportUid=" + NexBoxCore.getHostUid() + " transportPackage=" + NexBoxCore.getHostPkg()));
        try {
            return method.invoke(who, mapped);
        } catch (InvocationTargetException failure) {
            // A dispatched request may already own the callback. Do not synthesize a second result.
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            logFailure(method, "systemCall", cause);
            throw cause;
        }
    }

    private static Object[] rewrite(Method method, Object[] args) throws ReflectiveOperationException {
        Class<?>[] parameters = method.getParameterTypes();
        if (args == null || args.length != parameters.length) {
            throw new IllegalArgumentException("Invalid geocoder argument layout");
        }
        int requestIndex = -1;
        Member uid = null;
        Member packageName = null;
        Member attribution = null;
        for (int i = 0; i < parameters.length; i++) {
            Member nextUid;
            Member nextPackage;
            Member nextAttribution;
            switch (parameters[i].getName()) {
                case "android.location.GeocoderParams":
                    nextUid = Member.GEOCODER_UID;
                    nextPackage = Member.GEOCODER_PACKAGE;
                    nextAttribution = Member.GEOCODER_ATTRIBUTION;
                    break;
                case "android.location.provider.ForwardGeocodeRequest":
                    nextUid = Member.FORWARD_GEOCODE_UID;
                    nextPackage = Member.FORWARD_GEOCODE_PACKAGE;
                    nextAttribution = Member.FORWARD_GEOCODE_ATTRIBUTION;
                    break;
                case "android.location.provider.ReverseGeocodeRequest":
                    nextUid = Member.REVERSE_GEOCODE_UID;
                    nextPackage = Member.REVERSE_GEOCODE_PACKAGE;
                    nextAttribution = Member.REVERSE_GEOCODE_ATTRIBUTION;
                    break;
                default:
                    continue;
            }
            if (requestIndex >= 0) throw new IllegalArgumentException("Ambiguous geocoder request layout");
            requestIndex = i;
            uid = nextUid;
            packageName = nextPackage;
            attribution = nextAttribution;
        }
        if (requestIndex < 0 || !(args[requestIndex] instanceof Parcelable)) {
            throw new IllegalArgumentException("Unsupported geocoder request layout");
        }
        Object original = args[requestIndex];
        String guest = BActivityThread.getAppPackageName();
        if (!NexBoxCore.get().isGuestProcess() || BActivityThread.getAppConfig() == null
                || guest == null || guest.isEmpty()) return args;
        Object callerPackage = packageName.read(original);
        int callerUid = uid.readInt(original);
        if ((!guest.equals(callerPackage) && !NexBoxCore.getHostPkg().equals(callerPackage))
                || (callerUid != NexBoxCore.getHostUid() && callerUid != BActivityThread.getBUid()
                && callerUid != BActivityThread.getUid()
                && callerUid != BUserHandle.getUid(BActivityThread.getUserId(), BActivityThread.getBUid()))) {
            // A foreign attribution is not ours to authorize. Preserve the original
            // request so the real service can validate its caller and complete it.
            return args;
        }
        Object request = copy((Parcelable) args[requestIndex], parameters[requestIndex]);
        uid.write(request, NexBoxCore.getHostUid());
        packageName.write(request, NexBoxCore.getHostPkg());
        // A guest tag is not declared by the host package. Null is the host's default attribution.
        attribution.write(request, null);
        if (uid.readInt(request) != NexBoxCore.getHostUid()
                || !NexBoxCore.getHostPkg().equals(packageName.read(request))
                || attribution.read(request) != null) {
            throw new IllegalStateException("Geocoder identity write was not retained");
        }
        Object[] mapped = args.clone();
        mapped[requestIndex] = request;
        return mapped;
    }

    private static Object copy(Parcelable source, Class<?> declaredType) {
        if (declaredType.getClassLoader() != Parcel.class.getClassLoader()
                || source.getClass() != declaredType) {
            throw new IllegalArgumentException("Geocoder request is not the declared framework class");
        }
        Parcel parcel = Parcel.obtain();
        try {
            // Let the framework resolve its CREATOR and wire format; do not hand-encode a ROM layout.
            parcel.writeParcelable(source, 0);
            parcel.setDataPosition(0);
            Object copy = ParcelCompat.readParcelable(parcel, declaredType.getClassLoader(), Parcelable.class);
            if (copy == null || copy.getClass() != declaredType || copy == source) {
                throw new IllegalStateException("Invalid geocoder request copy");
            }
            return copy;
        } finally {
            parcel.recycle();
        }
    }

    private static Object completeError(Method method, Object[] args, Throwable failure) throws Throwable {
        Class<?>[] parameters = method.getParameterTypes();
        if (args != null && args.length == parameters.length) {
            for (int i = 0; i < parameters.length; i++) {
                if (args[i] == null) continue;
                String name = parameters[i].getName();
                try {
                    Method callback;
                    Object[] errorArgs;
                    if ("android.location.IGeocodeListener".equals(name)) {
                        callback = errorCallback(parameters[i]);
                        errorArgs = new Object[]{ERROR, Collections.emptyList()};
                    } else if ("android.location.provider.IGeocodeCallback".equals(name)) {
                        callback = errorCallback(parameters[i]);
                        errorArgs = new Object[]{ERROR};
                    } else {
                        continue;
                    }
                    callback.invoke(args[i], errorArgs);
                    return null;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError callbackFailure) {
                    failure.addSuppressed(callbackFailure);
                    logFailure(method, "errorCallback", callbackFailure);
                    throw failure;
                }
            }
        }
        // Older synchronous/OEM signatures report an error string instead of waiting for a callback.
        if (method.getReturnType() == String.class) return ERROR;
        throw failure;
    }

    private static Method errorCallback(Class<?> owner) throws ReflectiveOperationException {
        boolean legacy = "android.location.IGeocodeListener".equals(owner.getName());
        if ((!legacy && !"android.location.provider.IGeocodeCallback".equals(owner.getName()))
                || owner.getClassLoader() != Parcel.class.getClassLoader()
                || !owner.isInterface() || !IInterface.class.isAssignableFrom(owner)) {
            throw new IllegalArgumentException("Unsupported geocoder callback interface");
        }
        Method cached = legacy ? legacyErrorCallback : modernErrorCallback;
        if (cached != null) return cached;
        synchronized (GeocoderIdentity.class) {
            cached = legacy ? legacyErrorCallback : modernErrorCallback;
            if (cached != null) return cached;
            String name = legacy ? "onResults" : "onError";
            Class<?>[] parameters = legacy ? new Class<?>[]{String.class, List.class}
                    : new Class<?>[]{String.class};
            Method callback;
            try {
                callback = checkedCallback(MemberCache.forType(owner).method(name, parameters), owner, name, parameters);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                try {
                    callback = checkedCallback(HiddenApiBypass.getDeclaredMethod(owner, name, parameters),
                            owner, name, parameters);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError restrictedFailure) {
                    ReflectiveOperationException failure = new ReflectiveOperationException(
                            "Geocoder error callback inaccessible: " + owner.getName() + "." + name,
                            ordinaryFailure);
                    failure.addSuppressed(restrictedFailure);
                    throw failure;
                }
            }
            if (legacy) legacyErrorCallback = callback;
            else modernErrorCallback = callback;
            return callback;
        }
    }

    private static Method checkedCallback(Method callback, Class<?> owner, String name, Class<?>[] parameters) {
        if (callback.getDeclaringClass() != owner || !name.equals(callback.getName())
                || !Arrays.equals(parameters, callback.getParameterTypes())
                || callback.getReturnType() != void.class || Modifier.isStatic(callback.getModifiers())) {
            throw new IllegalStateException("Geocoder error callback signature mismatch");
        }
        callback.setAccessible(true);
        return callback;
    }

    private static void logFailure(Method method, String stage, Throwable failure) {
        long now = SystemClock.elapsedRealtime();
        long next = NEXT_FAILURE_LOG.get();
        if (now < next || !NEXT_FAILURE_LOG.compareAndSet(next, now + 5000L)) return;
        // Queries, addresses, coordinates, locale and provider error text are deliberately omitted.
        Slog.w(TAG, "action=" + method.getName() + " stage=" + stage
                + " reason=" + failure.getClass().getSimpleName());
    }
}
