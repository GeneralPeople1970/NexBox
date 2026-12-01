package com.nexbox.core.utils;

import android.content.AttributionSource;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.function.UnaryOperator;

import black.android.content.BRAttributionSource;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;


public class AttributionSourceUtils {
    private static final String TAG = "AttributionSourceUtils";

    public static final class PermissionTransportState {
        public final Object value;
        public final boolean currentGuest;

        private PermissionTransportState(Object value, boolean currentGuest) {
            this.value = value;
            this.currentGuest = currentGuest;
        }
    }

    /** Map only the authenticated sending head; the platform State codec retains every next node. */
    public static PermissionTransportState copyForPermissionTransport(Object state) {
        if (state == null || !"android.content.AttributionSourceState".equals(state.getClass().getName())
                || state.getClass().getClassLoader() != AttributionSource.class.getClassLoader()
                || !(state instanceof Parcelable)) {
            throw new IllegalArgumentException("Expected a platform attribution State");
        }
        com.nexbox.core.entity.AppConfig config = BActivityThread.getAppConfig();
        if (!NexBoxCore.get().isGuestProcess() || config == null) {
            return new PermissionTransportState(state, false);
        }
        try {
            Class<?> type = state.getClass();
            Field uid = platformField(type, "uid", false);
            Field packageName = platformField(type, "packageName", false);
            Field tag = platformField(type, "attributionTag", false);
            if (uid.getType() != int.class || packageName.getType() != String.class || tag.getType() != String.class) {
                throw new IllegalStateException("Unexpected permission attribution identity types");
            }
            int suppliedUid = uid.getInt(state);
            Object suppliedPackage = packageName.get(state);
            boolean guestPackage = config.packageName != null && config.packageName.equals(suppliedPackage);
            boolean hostPackage = NexBoxCore.getHostPkg().equals(suppliedPackage);
            int fullGuestUid = BUserHandle.getUid(config.userId, BUserHandle.getAppId(config.buid));
            boolean ownUid = suppliedUid == config.buid || suppliedUid == fullGuestUid
                    || suppliedUid == NexBoxCore.getHostUid();
            // AttributionSource.Builder permits a missing package. Android resolves such
            // a head from its UID, so it still needs this guest's declaration gate.
            boolean unlabelledOwnHead = suppliedPackage == null && ownUid;
            if ((!guestPackage && !hostPackage && !unlabelledOwnHead) || !ownUid) {
                return new PermissionTransportState(state, false);
            }
            try {
                Field pid = platformField(type, "pid", false);
                if (pid.getType() != int.class) throw new IllegalStateException("Unexpected permission attribution PID");
                int suppliedPid = pid.getInt(state);
                if (suppliedPid != -1 && suppliedPid != Process.myPid()) {
                    throw new SecurityException("Permission attribution belongs to another process");
                }
            } catch (NoSuchFieldException absentOnOlderPlatform) { }
            if (hostPackage && suppliedUid == NexBoxCore.getHostUid()) {
                return new PermissionTransportState(state, true);
            }
            Object copy = copyAttributionState(state);
            uid.setInt(copy, NexBoxCore.getHostUid());
            packageName.set(copy, NexBoxCore.getHostPkg());
            // Guest attribution tags are not declared by the host. Tokens, PID, device,
            // renounced permissions and the complete external next chain remain untouched.
            tag.set(copy, null);
            if (uid.getInt(copy) != NexBoxCore.getHostUid()
                    || !NexBoxCore.getHostPkg().equals(packageName.get(copy)) || tag.get(copy) != null) {
                throw new IllegalStateException("Permission attribution read-back mismatch");
            }
            return new PermissionTransportState(copy, true);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot map permission attribution transport", failure);
        }
    }

    private static Object copyAttributionState(Object state) throws ReflectiveOperationException {
        Class<?> type = state.getClass();
        Object codec = platformField(type, "CREATOR", true).get(null);
        if (!(codec instanceof Parcelable.Creator<?>)) throw new IllegalStateException("Attribution State codec unavailable");
        Parcel parcel = Parcel.obtain();
        try {
            ((Parcelable) state).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Object copied = ((Parcelable.Creator<?>) codec).createFromParcel(parcel);
            if (copied == null || copied == state || copied.getClass() != type || parcel.dataPosition() != parcel.dataSize()) {
                throw new IllegalStateException("Incomplete attribution State copy");
            }
            return copied;
        } finally { parcel.recycle(); }
    }

    /**
     * Copy a verified IContentProvider calling-identity slot to the real Binder caller.
     * Existing compatibility helpers below intentionally keep their separate call contracts.
     * Never use AttributionSource.CREATOR here: it verifies the Binder calling UID, and newer
     * versions additionally require an incoming Binder transaction. Its State codec has no such
     * boundary check and preserves this platform version's complete fields and next chain.
     */
    public static Object copyForProviderCaller(Object source, String callerPackage, int callerUid) {
        return copyProviderIdentity(source, callerPackage, callerUid, false, false, false);
    }

    /** Guest transports keep a declared tag but use the current sending guest, not its launcher. */
    public static Object copyForGuestProviderCaller(Object source, String callerPackage, int callerUid) {
        return copyProviderIdentity(source, callerPackage, callerUid, true, false, false);
    }

    public static Object copyForGuestOnewayProviderCaller(Object source, String callerPackage, int callerUid) {
        return copyProviderIdentity(source, callerPackage, callerUid, true, true, false);
    }

    public static Object copyForOnewayProviderCaller(Object source, String callerPackage, int callerUid) {
        return copyProviderIdentity(source, callerPackage, callerUid, false, true, false);
    }

    /** A native system-service request originates in this Linux process, not a forwarded caller. */
    public static AttributionSource copyForNativeTransport(AttributionSource source,
            String callerPackage, int callerUid) {
        return (AttributionSource) copyProviderIdentity(source, callerPackage, callerUid, false, false, true);
    }

    /** Decode the State codec at the JNI boundary without incoming-Binder validation. */
    public static Parcel copyNativeTransportParcel(Parcel original,
            UnaryOperator<AttributionSource> mapper) {
        int originalPosition = original.dataPosition();
        Parcel snapshot = Parcel.obtain();
        Parcel outgoing = null;
        try {
            snapshot.appendFrom(original, 0, original.dataSize());
            snapshot.setDataPosition(originalPosition);
            Class<?> stateType = Class.forName("android.content.AttributionSourceState", false,
                    AttributionSource.class.getClassLoader());
            Object codec = platformField(stateType, "CREATOR", true).get(null);
            if (!(codec instanceof Parcelable.Creator<?>)) {
                throw new IllegalStateException("Native attribution State codec unavailable");
            }
            Object state = ((Parcelable.Creator<?>) codec).createFromParcel(snapshot);
            if (state == null || state.getClass() != stateType
                    || snapshot.dataPosition() != snapshot.dataSize()) {
                throw new IllegalStateException("Unexpected native attribution Parcel layout");
            }
            Constructor<?> constructor;
            try {
                constructor = AttributionSource.class.getDeclaredConstructor(stateType);
                constructor.setAccessible(true);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                constructor = HiddenApiBypass.getDeclaredConstructor(AttributionSource.class, stateType);
                constructor.setAccessible(true);
            }
            AttributionSource source = (AttributionSource) constructor.newInstance(state);
            AttributionSource mapped = mapper.apply(source);
            if (mapped == source) return original;
            outgoing = Parcel.obtain();
            mapped.writeToParcel(outgoing, 0);
            outgoing.setDataPosition(0);
            Parcel result = outgoing;
            outgoing = null;
            return result;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not decode native attribution", failure);
        } finally {
            snapshot.recycle();
            if (outgoing != null) outgoing.recycle();
        }
    }

    private static Object copyProviderIdentity(Object source, String callerPackage, int callerUid,
            boolean guest, boolean unknownPid, boolean ownProcess) {
        if (!(source instanceof AttributionSource)
                || !"android.content.AttributionSource".equals(source.getClass().getName())) {
            throw new IllegalArgumentException("Expected a platform AttributionSource identity");
        }
        if (callerPackage == null || callerPackage.isEmpty() || callerUid < 0) {
            throw new IllegalArgumentException("A provider caller identity is required");
        }
        try {
            Field sourceState = platformField(source.getClass(), "mAttributionSourceState", false);
            Object state = sourceState.get(source);
            if (!"android.content.AttributionSourceState".equals(sourceState.getType().getName())
                    || !(state instanceof Parcelable)
                    || !"android.content.AttributionSourceState".equals(state.getClass().getName())) {
                throw new IllegalStateException("Unexpected AttributionSource state layout");
            }

            Class<?> stateType = state.getClass();
            Field creatorField = platformField(stateType, "CREATOR", true);
            Object codec = creatorField.get(null);
            if (!(codec instanceof Parcelable.Creator<?>)) {
                throw new IllegalStateException("AttributionSource state codec is unavailable");
            }
            Object copiedState;
            Parcel parcel = Parcel.obtain();
            try {
                ((Parcelable) state).writeToParcel(parcel, 0);
                parcel.setDataPosition(0);
                copiedState = ((Parcelable.Creator<?>) codec).createFromParcel(parcel);
                if (copiedState == null || copiedState == state || copiedState.getClass() != stateType
                        || parcel.dataPosition() != parcel.dataSize()) {
                    throw new IllegalStateException("Could not copy complete AttributionSource state");
                }
            } finally {
                parcel.recycle();
            }

            // These are the exact AIDL fields, not guessed fields on AttributionSource itself.
            Field uid = platformField(stateType, "uid", false);
            Field packageName = platformField(stateType, "packageName", false);
            Field attributionTag = platformField(stateType, "attributionTag", false);
            if (uid.getType() != int.class || packageName.getType() != String.class
                    || attributionTag.getType() != String.class) {
                throw new IllegalStateException("Unexpected AttributionSource identity field types");
            }
            uid.setAccessible(true);
            packageName.setAccessible(true);
            attributionTag.setAccessible(true);
            uid.setInt(copiedState, callerUid);
            packageName.set(copiedState, callerPackage);
            AttributionSource original = (AttributionSource) source;
            String tag = guest && callerPackage.equals(original.getPackageName())
                    ? original.getAttributionTag() : null;
            attributionTag.set(copiedState, tag);
            // A forwarded guest head may still carry the previous hop's PID. Never copy that
            // PID into a new outgoing hop. Preserve an unspecified PID (also needed by oneway
            // calls); older Android State layouts have no PID field.
            if (guest || unknownPid || ownProcess) {
                try {
                    Field pid = platformField(stateType, "pid", false);
                    if (pid.getType() != int.class) throw new IllegalStateException("Unexpected attribution PID type");
                    pid.setAccessible(true);
                    if (ownProcess && pid.getInt(state) > 0 && pid.getInt(state) != Process.myPid()) {
                        throw new SecurityException("Native attribution does not belong to this process");
                    }
                    if (ownProcess) pid.setInt(copiedState, Process.myPid());
                    else if (unknownPid) pid.setInt(copiedState, -1); // Platform INVALID_PID for oneway.
                    else if (pid.getInt(copiedState) > 0) pid.setInt(copiedState, Process.myPid());
                } catch (NoSuchFieldException ignored) { }
            }
            // Token, deviceId, renounced permissions and every next node remain unchanged.

            Constructor<?> constructor;
            try {
                constructor = source.getClass().getDeclaredConstructor(stateType);
                constructor.setAccessible(true);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                constructor = HiddenApiBypass.getDeclaredConstructor(source.getClass(), stateType);
                constructor.setAccessible(true);
            }
            AttributionSource copy = (AttributionSource) constructor.newInstance(copiedState);
            if (copy == source || copy.getUid() != callerUid
                    || !callerPackage.equals(copy.getPackageName())
                    || !java.util.Objects.equals(tag, copy.getAttributionTag())
                    || sourceState.get(copy) != copiedState) {
                throw new IllegalStateException("Mapped provider identity failed read-back verification");
            }
            return copy;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not copy provider AttributionSource identity", failure);
        }
    }

    private static Field platformField(Class<?> owner, String name, boolean isStatic)
            throws ReflectiveOperationException {
        String ownerName = owner.getName();
        boolean source = "android.content.AttributionSource".equals(ownerName);
        boolean state = "android.content.AttributionSourceState".equals(ownerName);
        if (owner.getClassLoader() != AttributionSource.class.getClassLoader()
                || !(source && !isStatic && "mAttributionSourceState".equals(name)
                || state && (isStatic && "CREATOR".equals(name)
                || !isStatic && ("uid".equals(name) || "packageName".equals(name)
                || "attributionTag".equals(name) || "pid".equals(name))))) {
            throw new IllegalArgumentException("Unsupported attribution framework member");
        }
        Field field;
        try {
            field = owner.getDeclaredField(name);
            field.setAccessible(true);
        } catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            field = null;
            for (Field candidate : isStatic ? HiddenApiBypass.getStaticFields(owner)
                    : HiddenApiBypass.getInstanceFields(owner)) {
                if (candidate.getName().equals(name)) { field = candidate; break; }
            }
            if (field == null) throw new NoSuchFieldException(ownerName + "." + name);
            field.setAccessible(true);
        }
        if (field.getDeclaringClass() != owner || Modifier.isStatic(field.getModifiers()) != isStatic) {
            throw new IllegalStateException("Unexpected attribution framework member owner");
        }
        return field;
    }

    private static String getAttributionPackageName() {
        try {
            String appPackageName = BActivityThread.getAppPackageName();
            if (appPackageName != null && !appPackageName.isEmpty()) {
                return appPackageName;
            }
        } catch (Throwable ignored) {
        }
        return NexBoxCore.getHostPkg();
    }

    
    public static void fixAttributionSourceInArgs(Object[] args) {
        if (args == null) return;
        
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && arg.getClass().getName().contains("AttributionSource")) {
                try {
                    fixAttributionSourceUid(arg);
                    Slog.d(TAG, "Fixed AttributionSource UID in method arguments");
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to fix AttributionSource in args: " + e.getMessage(), e);
                }
            }
        }
        
        
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && arg.getClass().getName().contains("Bundle")) {
                try {
                    fixAttributionSourceInBundle(arg);
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to fix AttributionSource in Bundle: " + e.getMessage(), e);
                }
            }
        }
    }

    
    public static void fixAttributionSourceUid(Object attributionSource) {
        try {
            if (attributionSource == null) return;
            
            Class<?> attributionSourceClass = attributionSource.getClass();
            
            
            String[] uidFieldNames = {"mUid", "uid", "mCallingUid", "callingUid", "mSourceUid", "sourceUid"};
            
            for (String fieldName : uidFieldNames) {
                try {
                    java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField(fieldName);
                    uidField.setAccessible(true);
                    uidField.set(attributionSource, NexBoxCore.getHostUid());
                    Slog.d(TAG, "Fixed AttributionSource UID via field: " + fieldName);
                    break;
                } catch (NoSuchFieldException e) {
                    
                }
            }
            
            
            try {
                java.lang.reflect.Method setUidMethod = attributionSourceClass.getDeclaredMethod("setUid", int.class);
                setUidMethod.setAccessible(true);
                setUidMethod.invoke(attributionSource, NexBoxCore.getHostUid());
                Slog.d(TAG, "Fixed AttributionSource UID via setter method");
            } catch (Exception e) {
                
            }
            
            
            String[] packageFieldNames = {"mPackageName", "packageName", "mSourcePackage", "sourcePackage"};
            
            for (String fieldName : packageFieldNames) {
                try {
                    java.lang.reflect.Field packageField = attributionSourceClass.getDeclaredField(fieldName);
                    packageField.setAccessible(true);
                    packageField.set(attributionSource, getAttributionPackageName());
                    Slog.d(TAG, "Fixed AttributionSource package name via field: " + fieldName);
                    break;
                } catch (NoSuchFieldException e) {
                    
                }
            }
            
        } catch (Exception e) {
            Slog.w(TAG, "Error fixing AttributionSource UID: " + e.getMessage(), e);
        }
    }

    
    public static void fixAttributionSourceInBundle(Object bundle) {
        try {
            if (bundle == null) return;
            
            
            java.lang.reflect.Method keySetMethod = bundle.getClass().getMethod("keySet");
            java.util.Set<?> keys = (java.util.Set<?>) keySetMethod.invoke(bundle);
            
            for (Object candidate : keys) {
                String key = String.class.cast(candidate);
                try {
                    java.lang.reflect.Method getMethod = bundle.getClass().getMethod("get", String.class);
                    Object value = getMethod.invoke(bundle, key);
                    
                    if (value != null && value.getClass().getName().contains("AttributionSource")) {
                        fixAttributionSourceUid(value);
                        Slog.d(TAG, "Fixed AttributionSource UID in Bundle key: " + key);
                    }
                } catch (Exception e) {
                    
                }
            }
        } catch (Exception e) {
            Slog.w(TAG, "Error fixing AttributionSource in Bundle: " + e.getMessage(), e);
        }
    }

    
    public static Object createSafeAttributionSource() {
        try {
            
            Class<?> attributionSourceClass = Class.forName("android.content.AttributionSource");
            
            
            Object attributionSource = null;
            
            try {
                
                java.lang.reflect.Constructor<?> constructor = attributionSourceClass.getDeclaredConstructor(int.class, String.class);
                constructor.setAccessible(true);
                attributionSource = constructor.newInstance(NexBoxCore.getHostUid(), getAttributionPackageName());
            } catch (Exception e) {
                try {
                    
                    java.lang.reflect.Constructor<?> constructor = attributionSourceClass.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    attributionSource = constructor.newInstance();
                    
                    
                    fixAttributionSourceUid(attributionSource);
                } catch (Exception e2) {
                    Slog.w(TAG, "Could not create safe AttributionSource: " + e2.getMessage(), e2);
                    return null;
                }
            }
            
            return attributionSource;
        } catch (Exception e) {
            Slog.w(TAG, "Error creating safe AttributionSource: " + e.getMessage(), e);
            return null;
        }
    }

    
    public static boolean validateAttributionSource(Object attributionSource) {
        try {
            if (attributionSource == null) return false;
            
            
            Class<?> attributionSourceClass = attributionSource.getClass();
            String[] uidFieldNames = {"mUid", "uid", "mCallingUid", "callingUid", "mSourceUid", "sourceUid"};
            
            for (String fieldName : uidFieldNames) {
                try {
                    java.lang.reflect.Field uidField = attributionSourceClass.getDeclaredField(fieldName);
                    uidField.setAccessible(true);
                    Object uidValue = uidField.get(attributionSource);
                    if (uidValue instanceof Integer) {
                        int uid = (Integer) uidValue;
                        if (uid > 0) {
                            Slog.d(TAG, "AttributionSource UID validation passed: " + uid);
                            return true;
                        }
                    }
                } catch (Exception e) {
                    
                }
            }
            
            
            Slog.w(TAG, "AttributionSource validation failed, attempting to fix");
            fixAttributionSourceUid(attributionSource);
            return true;
            
        } catch (Exception e) {
            Slog.w(TAG, "Error validating AttributionSource: " + e.getMessage(), e);
            return false;
        }
    }
}
