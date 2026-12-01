package com.nexbox.core.fake.service.context.providers;

import android.os.Bundle;

import java.lang.reflect.Method;

import com.nexbox.core.CoreServiceRequestPermit;
import com.nexbox.core.core.system.ServiceManager;
import com.nexbox.core.utils.NexBoxIpcKeys;

public final class SystemProviderCallPolicy {
    private static final String CORE_CALL_METHOD = "VM";

    enum Decision {
        ALLOW,
        DENY,
        LOCAL_CLEANUP
    }

    private SystemProviderCallPolicy() { }

    public static boolean permitsCoreServiceRequest(String authority, Method method, Object[] args) {
        if (method == null) return false;
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return permitsCoreServiceRequest(authority, method.getDeclaringClass().getName(),
                method.getName(), method.getReturnType().getName(), names, args);
    }

    static boolean permitsCoreServiceRequest(String authority, String declaringClass,
            String methodName, String returnType, String[] parameterTypes, Object[] args) {
        if (!supportsCoreServiceCallSignature(declaringClass, methodName, returnType,
                        parameterTypes, args == null ? -1 : args.length)
                || args == null) {
            return false;
        }
        try {
            ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout(methodName, parameterTypes);
            int methodIndex = layout.callMethod;
            int argIndex = methodIndex + 1;
            int extrasIndex = args.length - 1;
            if (methodIndex < 0 || argIndex >= extrasIndex
                    || !(args[methodIndex] instanceof String)
                    || !(args[extrasIndex] instanceof Bundle)) {
                return false;
            }
            Bundle extras = (Bundle) args[extrasIndex];
            String serviceName = coreServiceName(authority, authority,
                    (String) args[methodIndex], (String) args[argIndex], extras.size(),
                    extras.containsKey(NexBoxIpcKeys.SYSTEM_SERVICE_NAME),
                    extras.getString(NexBoxIpcKeys.SYSTEM_SERVICE_NAME));
            return CoreServiceRequestPermit.matches(authority, serviceName);
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    static boolean supportsCoreServiceCallSignature(String declaringClass, String methodName,
            String returnType, String[] parameterTypes, int argumentCount) {
        return "android.content.IContentProvider".equals(declaringClass)
                && "call".equals(methodName)
                && GuestProviderCallPolicy.isCallSignature(returnType, parameterTypes)
                && argumentCount == parameterTypes.length;
    }

    public static boolean matchesCoreServiceRequest(String authority,
            String method, String arg, int extrasSize, boolean containsServiceName, Object value) {
        String serviceName = coreServiceName(authority, authority, method, arg,
                extrasSize, containsServiceName, value);
        return CoreServiceRequestPermit.matches(authority, serviceName);
    }

    static String coreServiceName(String expectedAuthority, String authority, String method, String arg,
            int extrasSize, boolean containsServiceName, Object value) {
        if (expectedAuthority == null || !expectedAuthority.equals(authority)
                || !CORE_CALL_METHOD.equals(method) || arg != null || extrasSize != 1
                || !containsServiceName) return null;
        if (!(value instanceof String)) return null;
        String serviceName = (String) value;
        return ServiceManager.isSupportedServiceName(serviceName) ? serviceName : null;
    }

    static Decision decision(boolean guest, String authority, String method, String hostPackage) {
        if (!guest) return Decision.ALLOW;
        if (authority == null || method == null) return Decision.DENY;
        if (isPrivateDocumentsPickerCall(authority, method, hostPackage)) return Decision.ALLOW;
        if ("cn.nubia.identity".equals(authority) && "getOAID".equals(method)) {
            return Decision.ALLOW;
        }
        if ("settings".equals(authority)) {
            switch (method) {
            case "GET_system":
            case "GET_secure":
            case "GET_global":
            case "GET_config":
            case "LIST_system":
            case "LIST_secure":
            case "LIST_global":
            case "LIST_config":
            case "LIST_namespaces_config":
            case "GET_SYNC_DISABLED_MODE_config":
            case "PUT_system":
            case "PUT_secure":
            case "PUT_global":
            case "PUT_config":
            case "DELETE_system":
            case "DELETE_secure":
            case "DELETE_global":
            case "DELETE_config":
            case "RESET_system":
            case "RESET_secure":
            case "RESET_global":
            case "RESET_config":
            case "SET_ALL_config":
            case "SET_SYNC_DISABLED_MODE_config":
            case "REGISTER_MONITOR_CALLBACK_config":
                return Decision.DENY;
            case "UNREGISTER_MONITOR_CALLBACK_config":
                return Decision.LOCAL_CLEANUP;
            default:
                return Decision.DENY;
            }
        }
        return Decision.DENY;
    }

    private static boolean isPrivateDocumentsPickerCall(String authority, String method,
            String hostPackage) {
        return hostPackage != null && !hostPackage.isEmpty()
                && (hostPackage + ".nexbox.Documents").equals(authority)
                && method.startsWith("picker.");
    }
}
