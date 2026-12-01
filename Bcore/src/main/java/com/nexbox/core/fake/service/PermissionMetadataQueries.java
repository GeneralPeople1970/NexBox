package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.entity.AppConfig;

/** Read metadata for a declared guest permission using the real host permission backend. */
final class PermissionMetadataQueries {
    private static final String STRING = "java.lang.String";

    private PermissionMetadataQueries() { }

    static boolean handles(String name) {
        return "getPermissionInfo".equals(name) || "getPermissionFlags".equals(name)
                || "shouldShowRequestPermissionRationale".equals(name) || "isPermissionRevokedByPolicy".equals(name)
                || "getPermissionRequestState".equals(name) || "getAllPermissionStates".equals(name)
                || "getAllowlistedRestrictedPermissions".equals(name) || "isAutoRevokeExempted".equals(name);
    }

    static boolean isPolicyStateQuery(String name) {
        return "shouldShowRequestPermissionRationale".equals(name)
                || "isPermissionRevokedByPolicy".equals(name);
    }

    static boolean isApi37PolicyStateQuerySignature(Method method) {
        return method != null && method.getReturnType() == boolean.class
                && types(method, STRING, STRING, "int", "int");
    }

    static boolean isLegacyPolicyStateQuerySignature(Method method) {
        return method != null && method.getReturnType() == boolean.class
                && types(method, STRING, STRING, "int");
    }

    static Object[] mapApi37PolicyStateQueryArguments(Object[] args, String guestPackage,
            String hostPackage, int guestUserId, int hostUserId) {
        if (args == null || args.length != 4 || !(args[0] instanceof String)
                || !(args[1] instanceof String) || !(args[2] instanceof Integer)
                || !(args[3] instanceof Integer) || guestPackage == null || guestPackage.isEmpty()
                || hostPackage == null || hostPackage.isEmpty() || guestUserId < 0 || hostUserId < 0) {
            throw new IllegalArgumentException("Invalid permission policy query arguments");
        }
        if (!guestPackage.equals(args[0])) {
            throw new SecurityException("Permission policy query package does not match the guest");
        }
        int requestedUser = (Integer) args[3];
        if (requestedUser != guestUserId && requestedUser != hostUserId
                && requestedUser != BUserHandle.USER_CURRENT) {
            throw new SecurityException("Cross-user permission policy query denied");
        }
        Object[] mapped = args.clone();
        mapped[0] = hostPackage;
        mapped[3] = hostUserId;
        return mapped;
    }

    static Object query(Object service, Method method, Object[] args) throws Throwable {
        if (args == null || args.length != method.getParameterTypes().length) throw unsupported(method);
        String name = method.getName();
        boolean policyStateQuery = isPolicyStateQuery(name);
        boolean api37PolicyStateQuery = policyStateQuery && isApi37PolicyStateQuerySignature(method);
        int packageIndex = 0;
        int permissionIndex = -1;
        int userIndex = -1;
        switch (name) {
            case "getPermissionInfo":
                require(method, STRING, STRING, "int"); packageIndex = 1; break;
            case "getPermissionFlags":
                if (types(method, STRING, STRING, STRING, "int")) userIndex = 3;
                else { require(method, STRING, STRING, "int"); userIndex = 2; }
                permissionIndex = 1;
                if (method.getReturnType() != int.class) throw unsupported(method);
                break;
            case "shouldShowRequestPermissionRationale": case "isPermissionRevokedByPolicy":
                if (types(method, STRING, STRING, "int", "int")) userIndex = 3;
                else { require(method, STRING, STRING, "int"); userIndex = 2; }
                permissionIndex = 1;
                if (method.getReturnType() != boolean.class) throw unsupported(method);
                break;
            case "getPermissionRequestState":
                require(method, STRING, STRING, "int"); permissionIndex = 1;
                if (method.getReturnType() != int.class) throw unsupported(method);
                break;
            case "getAllPermissionStates":
                require(method, STRING, STRING, "int"); userIndex = 2;
                if (!Map.class.isAssignableFrom(method.getReturnType())) throw unsupported(method);
                break;
            case "getAllowlistedRestrictedPermissions":
                require(method, STRING, "int", "int"); userIndex = 2;
                if (!List.class.isAssignableFrom(method.getReturnType())) throw unsupported(method);
                break;
            case "isAutoRevokeExempted":
                require(method, STRING, "int"); userIndex = 1;
                if (method.getReturnType() != boolean.class) throw unsupported(method);
                break;
            default: throw unsupported(method);
        }
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null || config.packageName == null
                || !config.packageName.equals(args[packageIndex])) {
            if (policyStateQuery) {
                throw new SecurityException("Permission policy query is not bound to the guest package");
            }
            return PermissionAttributionTransport.invoke(service, method, args);
        }
        VirtualUserQueries.current();
        if (userIndex >= 0 && (!(args[userIndex] instanceof Integer)
                || ((Integer) args[userIndex] != config.userId
                && (Integer) args[userIndex] != NexBoxCore.getHostUserId()
                && (!policyStateQuery || (Integer) args[userIndex] != BUserHandle.USER_CURRENT)))) {
            throw new SecurityException("Cross-user permission metadata query denied");
        }
        if (permissionIndex >= 0 && !GuestPermissionChecks.isDeclared((String) args[permissionIndex])) {
            // These are each API's normal undeclared-permission states, not successful grants.
            if ("getPermissionFlags".equals(name)) return 0;
            if ("getPermissionRequestState".equals(name)) return 2; // UNREQUESTABLE, never GRANTED.
            return false;
        }
        Object[] request = args.clone();
        request[packageIndex] = NexBoxCore.getHostPkg();
        if (userIndex >= 0) request[userIndex] = NexBoxCore.getHostUserId();
        if (api37PolicyStateQuery) {
            String hostPackage = NexBoxCore.getHostPkg();
            int hostUserId = NexBoxCore.getHostUserId();
            if (config.packageName.isEmpty() || config.userId < 0 || config.userGeneration <= 0
                    || hostPackage == null || hostPackage.isEmpty()
                    || NexBoxCore.getHostUid() <= 0 || hostUserId < 0) {
                throw new SecurityException("Permission policy query identity is unavailable");
            }
            request = mapApi37PolicyStateQueryArguments(args, config.packageName,
                    hostPackage, config.userId, hostUserId);
        }
        Object result = PermissionAttributionTransport.invoke(service, method, request);
        if ("getAllPermissionStates".equals(name) && result != null) {
            if (!(result instanceof Map<?, ?>)) throw new IllegalStateException("Invalid permission-state map");
            Map<String, Object> filtered = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) result).entrySet()) {
                if (entry.getKey() instanceof String && GuestPermissionChecks.isDeclared((String) entry.getKey())) {
                    filtered.put((String) entry.getKey(), entry.getValue());
                }
            }
            return filtered;
        }
        if ("getAllowlistedRestrictedPermissions".equals(name) && result != null) {
            if (!(result instanceof List<?>)) throw new IllegalStateException("Invalid permission allowlist");
            List<String> filtered = new ArrayList<>();
            for (Object permission : (List<?>) result) {
                if (permission instanceof String && GuestPermissionChecks.isDeclared((String) permission)) filtered.add((String) permission);
            }
            return filtered;
        }
        return result;
    }

    private static void require(Method method, String... expected) {
        if (!types(method, expected)) throw unsupported(method);
    }

    private static boolean types(Method method, String... expected) {
        return Arrays.equals(Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray(String[]::new), expected);
    }

    private static UnsupportedOperationException unsupported(Method method) {
        ServiceContractDiagnostics.record("PermissionMetadata", method.getName(), "unsupported", "unknown_signature");
        return new UnsupportedOperationException("Unsupported permission metadata signature: " + method.getName());
    }
}
