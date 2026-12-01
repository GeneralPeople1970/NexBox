package com.nexbox.core.fake.service;

import android.app.AppOpsManager;
import android.os.IBinder;
import android.os.SystemClock;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

import com.nexbox.core.utils.AttributionSourceUtils;
import com.nexbox.core.utils.Slog;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Permission checks, registration and finish use the same copied, deterministic transport head. */
final class PermissionAttributionTransport {
    private static final String STATE = "android.content.AttributionSourceState";
    private static final int HARD_DENIED = 2; // PermissionCheckerManager.PERMISSION_HARD_DENIED.
    private static long logWindow;
    private static int logged;

    private PermissionAttributionTransport() { }

    static boolean handlesChecker(String name) {
        return "checkPermission".equals(name) || "checkOp".equals(name) || "finishDataDelivery".equals(name);
    }

    static boolean handlesManager(String name) {
        return "registerAttributionSource".equals(name) || "isRegisteredAttributionSource".equals(name);
    }

    static Object checker(Object service, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if (args == null || args.length != method.getParameterTypes().length) throw unsupported(method);
        if ("checkPermission".equals(name)) {
            require(method, int.class, "java.lang.String", STATE, "java.lang.String", "boolean", "boolean", "boolean", "int");
        } else if ("checkOp".equals(name)) {
            require(method, int.class, "int", STATE, "java.lang.String", "boolean", "boolean");
        } else if ("finishDataDelivery".equals(name)) {
            require(method, void.class, "int", STATE, "boolean");
        } else throw unsupported(method);
        AttributionSourceUtils.PermissionTransportState source = AttributionSourceUtils.copyForPermissionTransport(args[1]);
        if (source.currentGuest && !"finishDataDelivery".equals(name)) VirtualUserQueries.current();
        // A datasource skips its head's permission; the untouched receiver chain is checked
        // by Android. Finish must still reach the system after grants have been revoked.
        boolean fromDatasource = "checkPermission".equals(name) && Boolean.TRUE.equals(args[6]);
        if (source.currentGuest && requiresGuestDeclaration(name, fromDatasource)) {
            String permission = "checkPermission".equals(name) ? (String) args[0] : permissionForOp((Integer) args[0]);
            if (permission != null && !GuestPermissionChecks.isDeclared(permission)) {
                ServiceContractDiagnostics.record("PermissionChecker", name, "denied", "guest_permission_not_declared");
                return HARD_DENIED;
            }
        }
        Object[] request = args.clone();
        request[1] = source.value;
        return call("checker", service, method, request, source.value != args[1]);
    }

    static boolean requiresGuestDeclaration(String method, boolean fromDatasource) {
        return !"finishDataDelivery".equals(method)
                && !("checkPermission".equals(method) && fromDatasource);
    }

    static Object manager(Object service, Method method, Object[] args) throws Throwable {
        if (args == null || args.length != 1 || !types(method, STATE)) throw unsupported(method);
        if ("registerAttributionSource".equals(method.getName())) {
            if (method.getReturnType() != void.class && method.getReturnType() != IBinder.class) throw unsupported(method);
        } else if ("isRegisteredAttributionSource".equals(method.getName())) {
            if (method.getReturnType() != boolean.class) throw unsupported(method);
        } else throw unsupported(method);
        AttributionSourceUtils.PermissionTransportState source = AttributionSourceUtils.copyForPermissionTransport(args[0]);
        if (source.currentGuest) VirtualUserQueries.current();
        return call("registration", service, method, new Object[]{source.value}, source.value != args[0]);
    }

    private static Object call(String boundary, Object service, Method method, Object[] args, boolean mapped) throws Throwable {
        try {
            Object result = invoke(service, method, args);
            trace(boundary, method.getName(), mapped, result instanceof Integer || result instanceof Boolean
                    ? String.valueOf(result) : method.getReturnType() == void.class ? "void" : "object");
            return result;
        } catch (Throwable failure) {
            ServiceContractDiagnostics.record("PermissionTransport", method.getName(), "threw", failure.getClass().getSimpleName());
            throw failure;
        }
    }

    private static void trace(String boundary, String operation, boolean mapped, String result) {
        try {
            if (!Slog.isLoggable("PermissionTransport", android.util.Log.DEBUG)) return;
            synchronized (PermissionAttributionTransport.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - logWindow >= 60_000) { logWindow = now; logged = 0; }
                if (logged++ >= 60) return;
            }
            Slog.d("PermissionTransport", "boundary=" + boundary + " action=" + operation
                    + " stage=returned identityMapped=" + mapped + " result=" + result);
        } catch (Throwable ignored) { /* Optional logs cannot replace the system verdict. */ }
    }

    static String permissionForOp(int op) throws Throwable {
        Method lookup;
        try { lookup = AppOpsManager.class.getDeclaredMethod("opToPermission", int.class); }
        catch (NoSuchMethodException | SecurityException ordinaryFailure) {
            lookup = HiddenApiBypass.getDeclaredMethod(AppOpsManager.class, "opToPermission", int.class);
        }
        lookup.setAccessible(true);
        return (String) invoke(null, lookup, new Object[]{op});
    }

    private static void require(Method method, Class<?> result, String... expected) {
        if (method.getReturnType() != result || !types(method, expected)) throw unsupported(method);
    }

    private static boolean types(Method method, String... expected) {
        return Arrays.equals(Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray(String[]::new), expected);
    }

    static Object invoke(Object service, Method method, Object[] args) throws Throwable {
        try { return method.invoke(service, args); }
        catch (InvocationTargetException failure) { throw failure.getCause() == null ? failure : failure.getCause(); }
    }

    private static UnsupportedOperationException unsupported(Method method) {
        ServiceContractDiagnostics.record("PermissionTransport", method.getName(), "unsupported", "unknown_signature");
        return new UnsupportedOperationException("Unsupported permission transport signature: " + method.getName());
    }
}
