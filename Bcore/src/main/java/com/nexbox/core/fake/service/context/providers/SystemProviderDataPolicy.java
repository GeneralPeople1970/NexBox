package com.nexbox.core.fake.service.context.providers;

import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import java.lang.reflect.Method;

public final class SystemProviderDataPolicy {
    private static final String STRING = "java.lang.String";
    private static final String STRING_ARRAY = "[Ljava.lang.String;";
    private static final String CONTENT_VALUES = "android.content.ContentValues";
    private static final String CONTENT_VALUES_ARRAY = "[Landroid.content.ContentValues;";
    private static final String CANCELLATION = "android.os.ICancellationSignal";

    private SystemProviderDataPolicy() { }

    public static boolean isMetadataMethod(Method method) {
        if (method == null) return false;
        return isMetadataSignature(method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()));
    }

    public static boolean isMetadataSignature(String name, String returnType, String[] parameters) {
        if (parameters == null) return false;
        if ("getInterfaceVersion".equals(name)) {
            return "int".equals(returnType) && parameters.length == 0;
        }
        if ("getInterfaceHash".equals(name)) {
            return STRING.equals(returnType) && parameters.length == 0;
        }
        if ("getType".equals(name) && STRING.equals(returnType)) {
            return hasExpectedTail(name, parameters, Uri.class.getName());
        }
        if ("getStreamTypes".equals(name) && "[Ljava.lang.String;".equals(returnType)) {
            return hasExpectedTail(name, parameters, Uri.class.getName(), STRING);
        }
        return false;
    }

    public static boolean isSupportedMediaOperation(Method method) {
        if (method == null) return false;
        return isSupportedMediaSignature(method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()));
    }

    public static boolean isSupportedMediaSignature(String name, String returnType,
            String[] parameters) {
        if (parameters == null || ProviderCallPolicy.isOneway(name, parameters)
                || ProviderCallPolicy.layout(name, parameters).kind == ProviderCallPolicy.Kind.NONE) {
            return false;
        }
        switch (name) {
            case "query":
                return Cursor.class.getName().equals(returnType)
                        && (hasExpectedTail(name, parameters, Uri.class.getName(), STRING_ARRAY,
                                Bundle.class.getName(), CANCELLATION)
                        || hasExpectedTail(name, parameters, Uri.class.getName(), STRING_ARRAY, STRING,
                                STRING_ARRAY, STRING, CANCELLATION));
            case "insert":
                return Uri.class.getName().equals(returnType)
                        && hasExpectedTail(name, parameters, Uri.class.getName(), CONTENT_VALUES,
                                Bundle.class.getName());
            case "bulkInsert":
                return "int".equals(returnType)
                        && hasExpectedTail(name, parameters, Uri.class.getName(), CONTENT_VALUES_ARRAY);
            case "delete":
                return "int".equals(returnType)
                        && (hasExpectedTail(name, parameters, Uri.class.getName(), Bundle.class.getName())
                        || hasExpectedTail(name, parameters, Uri.class.getName(), STRING, STRING_ARRAY));
            case "update":
                return "int".equals(returnType)
                        && (hasExpectedTail(name, parameters, Uri.class.getName(), CONTENT_VALUES,
                                Bundle.class.getName())
                        || hasExpectedTail(name, parameters, Uri.class.getName(), CONTENT_VALUES, STRING,
                                STRING_ARRAY));
            case "openFile":
                return ParcelFileDescriptor.class.getName().equals(returnType)
                        && (hasExpectedTail(name, parameters, Uri.class.getName(), STRING, CANCELLATION)
                        || hasExpectedTail(name, parameters, Uri.class.getName(), STRING, CANCELLATION,
                                "android.os.IBinder"));
            case "openAssetFile":
                return AssetFileDescriptor.class.getName().equals(returnType)
                        && hasExpectedTail(name, parameters, Uri.class.getName(), STRING, CANCELLATION);
            case "openTypedAssetFile":
                return AssetFileDescriptor.class.getName().equals(returnType)
                        && hasExpectedTail(name, parameters, Uri.class.getName(), STRING, Bundle.class.getName(),
                                CANCELLATION);
            default:
                return false;
        }
    }

    public static boolean isVirtualAndroidIdQuery(Method method, boolean secureAndroidIdUri,
            boolean targetsAndroidId) {
        if (method == null) return false;
        return isVirtualAndroidIdQuerySignature(method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()), secureAndroidIdUri, targetsAndroidId);
    }

    public static boolean isVirtualAndroidIdQuerySignature(String name, String returnType,
            String[] parameters, boolean secureAndroidIdUri, boolean targetsAndroidId) {
        return parameters != null && "query".equals(name) && Cursor.class.getName().equals(returnType)
                && secureAndroidIdUri && targetsAndroidId
                && isSupportedQuerySignature(name, returnType, parameters);
    }

    public static boolean isVirtualOaidQuery(Method method, boolean targetsOaid) {
        if (method == null) return false;
        return isVirtualOaidQuerySignature(method.getName(), method.getReturnType().getName(),
                parameterNames(method.getParameterTypes()), targetsOaid);
    }

    public static boolean isVirtualOaidQuerySignature(String name, String returnType,
            String[] parameters, boolean targetsOaid) {
        return parameters != null && "query".equals(name)
                && Cursor.class.getName().equals(returnType) && targetsOaid
                && isSupportedQuerySignature(name, returnType, parameters);
    }

    private static boolean isSupportedQuerySignature(String name, String returnType, String[] parameters) {
        return isSupportedMediaSignature(name, returnType, parameters);
    }

    private static boolean hasExpectedTail(String name, String[] parameters, String... tail) {
        ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout(name, parameters);
        int prefixLength = layout.kind == ProviderCallPolicy.Kind.ATTRIBUTION_SOURCE ? 1
                : layout.kind == ProviderCallPolicy.Kind.CALLING_PACKAGE
                        ? layout.attributionTag >= 0 ? 2 : 1 : 0;
        if (parameters.length - prefixLength != tail.length) return false;
        for (int index = 0; index < tail.length; index++) {
            if (!tail[index].equals(parameters[prefixLength + index])) return false;
        }
        return true;
    }

    private static String[] parameterNames(Class<?>[] parameters) {
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) names[index] = parameters[index].getName();
        return names;
    }
}
