package com.nexbox.core.fake.service;

import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.SystemClock;
import android.app.ActivityManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Metadata queries preserve external OS capabilities without granting guest token ownership. */
public final class GuestPendingIntentInfo {
    private static long logWindow;
    private static int logged;

    private GuestPendingIntentInfo() { }

    public static int queryIntentSenderType(IInterface sender) throws Throwable {
        if (sender == null || sender.asBinder() == null) {
            throw new IllegalArgumentException("PendingIntent sender Binder is required");
        }
        Object service = activityManagerService();
        ClassLoader loader = IBinder.class.getClassLoader();
        Class<?> activityManagerInterface = Class.forName(
                "android.app.IActivityManager", false, loader);
        Class<?> intentSenderInterface = Class.forName(
                "android.content.IIntentSender", false, loader);
        if (!activityManagerInterface.isInstance(service)
                || !intentSenderInterface.isInstance(sender)
                || !Proxy.isProxyClass(service.getClass())
                || !(Proxy.getInvocationHandler(service) instanceof IActivityManagerProxy)) {
            throw new IllegalStateException("Guest ActivityManager information proxy is unavailable");
        }
        Method infoMethod;
        try {
            infoMethod = activityManagerInterface.getMethod("getInfoForIntentSender", intentSenderInterface);
            infoMethod.setAccessible(true);
        } catch (NoSuchMethodException | RuntimeException hidden) {
            infoMethod = HiddenApiBypass.getDeclaredMethod(activityManagerInterface,
                    "getInfoForIntentSender", intentSenderInterface);
        }
        infoMethod.setAccessible(true);
        if (!"android.app.ActivityManager$PendingIntentInfo".equals(
                infoMethod.getReturnType().getName())) {
            throw new IllegalStateException("Unexpected PendingIntent information result type");
        }
        Object info;
        try {
            info = infoMethod.invoke(service, sender);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
        if (info == null || !infoMethod.getReturnType().isInstance(info)) {
            throw new IllegalStateException("PendingIntent type metadata is unavailable");
        }
        Object creator = accessor(info.getClass(), "getCreatorPackage").invoke(info);
        Object creatorUid = accessor(info.getClass(), "getCreatorUid").invoke(info);
        if (!(creator instanceof String) || !(creatorUid instanceof Integer)
                || !PendingIntentCancellationPolicy.isClearlyExternalCreator(NexBoxCore.getHostPkg(),
                        NexBoxCore.getHostUid(), (String) creator, (Integer) creatorUid)) {
            throw new SecurityException("Unregistered host PendingIntent cannot be sent by a guest");
        }
        Object type = accessor(info.getClass(), "getIntentSenderType").invoke(info);
        if (!(type instanceof Integer)) {
            throw new IllegalStateException("PendingIntent type metadata is malformed");
        }
        return (Integer) type;
    }

    private static Object activityManagerService() throws Throwable {
        Method getService;
        try {
            getService = ActivityManager.class.getDeclaredMethod("getService");
            try {
                getService.setAccessible(true);
            } catch (RuntimeException ordinaryFailure) {
                getService = HiddenApiBypass.getDeclaredMethod(ActivityManager.class, "getService");
            }
        } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            getService = HiddenApiBypass.getDeclaredMethod(ActivityManager.class, "getService");
        }
        if (!Modifier.isStatic(getService.getModifiers())
                || getService.getParameterTypes().length != 0
                || !"android.app.IActivityManager".equals(getService.getReturnType().getName())) {
            throw new IllegalStateException("Unexpected ActivityManager service accessor");
        }
        try {
            return getService.invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    public static Object query(Object who, Method method, Object[] args) throws Throwable {
        Class<?>[] parameters = method.getParameterTypes();
        Class<?> resultType = method.getReturnType();
        if (!"getInfoForIntentSender".equals(method.getName()) || parameters.length != 1
                || !"android.content.IIntentSender".equals(parameters[0].getName())
                || !"android.app.ActivityManager$PendingIntentInfo".equals(resultType.getName())
                || resultType.getClassLoader() != IBinder.class.getClassLoader()
                || args == null || args.length != 1) {
            ServiceContractDiagnostics.record("PendingIntent", method.getName(), "unsupported", "information_signature");
            throw new UnsupportedOperationException("Unsupported PendingIntent information signature");
        }
        // The framework owns the invalid/null sender result; do not invent nullable metadata.
        if (args[0] == null) return original(who, method, args);
        if (!(args[0] instanceof IInterface) || !parameters[0].isInstance(args[0])) {
            throw new IllegalArgumentException("Expected a platform IIntentSender");
        }
        IBinder target = ((IInterface) args[0]).asBinder();
        IBActivityManagerService service = NexBoxCore.getBActivityManager().getService();
        if (service == null) throw new IllegalStateException("Virtual activity service unavailable");
        Object platformResult = original(who, method, args);
        if (platformResult != null && !resultType.isInstance(platformResult)) throw new IllegalStateException("Unexpected OS PendingIntent information type");
        // Every virtual sender is minted by the host package and UID. A positively identified
        // foreign OS sender needs no registry-wide token search, but the guest lifetime must
        // still be current before exposing its metadata. Ambiguous/filtered results stay below.
        if (clearlyExternal(resultType, platformResult)) {
            Bundle verified = service.pendingIntentOperation("infoCaller", new Bundle());
            if (verified == null || !verified.getBoolean("callerValidated")) throw new IllegalStateException("PendingIntent caller verification unavailable");
            observed("external_system");
            return platformResult;
        }
        Bundle request = new Bundle();
        request.putBinder("target", target);
        Bundle info = service.pendingIntentOperation("info", request);
        if (info == null) throw new IllegalStateException("Missing PendingIntent information classification");
        String classification = info.getString("classification");
        if ("virtual".equals(classification) || "cancelled_virtual".equals(classification)) {
            if (info.getString("package") == null || !info.containsKey("uid")
                    || !info.containsKey("type") || !info.containsKey("immutable")) {
                throw new IllegalStateException("Incomplete virtual PendingIntent metadata");
            }
            Constructor<?> constructor;
            Class<?>[] fields = {String.class, int.class, boolean.class, int.class};
            try {
                constructor = resultType.getDeclaredConstructor(fields);
                constructor.setAccessible(true);
            } catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                constructor = HiddenApiBypass.getDeclaredConstructor(resultType, fields);
                constructor.setAccessible(true);
            }
            Object result = constructor.newInstance(info.getString("package"), info.getInt("uid"),
                    info.getBoolean("immutable"), info.getInt("type"));
            observed(classification);
            return result;
        }
        if ("cross_user_virtual".equals(classification) || "stale_virtual".equals(classification)) {
            ServiceContractDiagnostics.record("PendingIntent", method.getName(), "rejected", classification);
            throw new SecurityException("PendingIntent does not belong to the active virtual user lifetime");
        }
        if (!"unregistered".equals(classification)) {
            throw new IllegalStateException("Unsupported PendingIntent information classification");
        }
        // Only the original OS metadata call is delegated. This does not validate ownership for
        // virtual alarms, sending, cancellation or mutation, and it never maps the result to a guest.
        Object result = platformResult;
        if (result == null) {
            observed("null_os_result");
            return null;
        }
        if (!resultType.isInstance(result)) throw new IllegalStateException("Unexpected OS PendingIntent information type");
        try {
            String creator = (String) accessor(resultType, "getCreatorPackage").invoke(result);
            int type = (Integer) accessor(resultType, "getIntentSenderType").invoke(result);
            observed(NexBoxCore.getHostPkg().equals(creator) ? "unknown_host"
                    : creator != null ? "external_system" : type == 0 ? "invalid_os_sender" : "filtered_system");
        } catch (ReflectiveOperationException | RuntimeException classificationFailure) {
            ServiceContractDiagnostics.record("PendingIntent", method.getName(), "classificationUnavailable",
                    classificationFailure.getClass().getSimpleName());
        }
        return result;
    }

    private static boolean clearlyExternal(Class<?> resultType, Object result) {
        if (result == null) return false;
        try {
            Object creator = accessor(resultType, "getCreatorPackage").invoke(result);
            Object uid = accessor(resultType, "getCreatorUid").invoke(result);
            return creator instanceof String && !((String) creator).isEmpty()
                    && !NexBoxCore.getHostPkg().equals(creator) && uid instanceof Integer
                    && (Integer) uid >= 0 && (Integer) uid != NexBoxCore.getHostUid();
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            ServiceContractDiagnostics.record("PendingIntent", "getInfoForIntentSender", "classificationUnavailable",
                    unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private static Method accessor(Class<?> owner, String name) throws ReflectiveOperationException {
        Method method;
        try {
            method = owner.getDeclaredMethod(name);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException | RuntimeException ordinaryFailure) {
            method = HiddenApiBypass.getDeclaredMethod(owner, name);
        }
        method.setAccessible(true);
        return method;
    }

    private static Object original(Object who, Method method, Object[] args) throws Throwable {
        try { return method.invoke(who, args); }
        catch (InvocationTargetException failure) { throw failure.getCause() == null ? failure : failure.getCause(); }
    }

    private static void observed(String classification) {
        try {
            if (!Slog.isLoggable("PendingIntent", android.util.Log.DEBUG)) return;
            synchronized (GuestPendingIntentInfo.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - logWindow >= 60_000) { logWindow = now; logged = 0; }
                if (logged++ >= 60) return;
            }
            Slog.d("PendingIntent", "action=info stage=classified classification=" + classification
                    + " authority=metadata_only");
        } catch (Throwable ignored) { /* Observation must not replace the actual metadata result. */ }
    }
}
