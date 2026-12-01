package com.nexbox.core.fake.service;

final class WallpaperManagerCallPolicy {
    private static final String WALLPAPER_MANAGER = "android.app.IWallpaperManager";

    enum Decision {
        ALLOW,
        REJECT_MUTATION,
        REJECT_LISTENER_REGISTRATION,
        REJECT_UNOWNED_LISTENER_REMOVAL,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private WallpaperManagerCallPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!isGatedMethodName(methodName)) return Decision.ALLOW;
        if (!WALLPAPER_MANAGER.equals(declaringClass)) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        switch (methodName) {
            case "setWallpaper":
                return matches(returnType, parameterTypes, "android.os.ParcelFileDescriptor",
                        "java.lang.String", "java.lang.String",
                        "android.app.wallpaper.WallpaperDescription", "boolean", "android.os.Bundle",
                        "int", "android.app.IWallpaperManagerCallback", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setWallpaperComponentChecked":
                return matches(returnType, parameterTypes, "void",
                        "android.app.wallpaper.WallpaperDescription", "java.lang.String",
                        "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setWallpaperComponent":
                return matches(returnType, parameterTypes, "void",
                        "android.content.ComponentName")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setWallpaperDescriptionId":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "clearWallpaper":
                return matches(returnType, parameterTypes, "void", "java.lang.String",
                        "int", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setDimensionHints":
                return matches(returnType, parameterTypes, "void", "int", "int",
                        "java.lang.String", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setDisplayPadding":
                return matches(returnType, parameterTypes, "void", "android.graphics.Rect",
                        "java.lang.String", "int")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "setWallpaperDimAmount":
                return matches(returnType, parameterTypes, "void", "float", "int", "boolean")
                        ? Decision.REJECT_MUTATION : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "registerWallpaperColorsCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.app.IWallpaperManagerCallback", "int", "int")
                        ? Decision.REJECT_LISTENER_REGISTRATION
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "addOnLocalColorsChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.app.ILocalWallpaperColorConsumer", "java.util.List", "int",
                        "int", "int")
                        ? Decision.REJECT_LISTENER_REGISTRATION
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "unregisterWallpaperColorsCallback":
                return matches(returnType, parameterTypes, "void",
                        "android.app.IWallpaperManagerCallback", "int", "int")
                        ? Decision.REJECT_UNOWNED_LISTENER_REMOVAL
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            case "removeOnLocalColorsChangedListener":
                return matches(returnType, parameterTypes, "void",
                        "android.app.ILocalWallpaperColorConsumer", "java.util.List", "int",
                        "int", "int")
                        ? Decision.REJECT_UNOWNED_LISTENER_REMOVAL
                        : Decision.REJECT_UNSUPPORTED_SIGNATURE;
            default:
                return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
    }

    static boolean isGatedMethodName(String methodName) {
        switch (methodName) {
            case "setWallpaper":
            case "setWallpaperComponentChecked":
            case "setWallpaperComponent":
            case "setWallpaperDescriptionId":
            case "clearWallpaper":
            case "setDimensionHints":
            case "setDisplayPadding":
            case "setWallpaperDimAmount":
            case "registerWallpaperColorsCallback":
            case "unregisterWallpaperColorsCallback":
            case "addOnLocalColorsChangedListener":
            case "removeOnLocalColorsChangedListener":
                return true;
            default:
                return false;
        }
    }

    static boolean hasArguments(Class<?>[] parameterTypes, Object[] args) {
        if (parameterTypes == null || args == null || parameterTypes.length != args.length) {
            return false;
        }
        for (int index = 0; index < parameterTypes.length; index++) {
            Class<?> parameterType = parameterTypes[index];
            Object argument = args[index];
            if (parameterType.isPrimitive()) {
                if (argument == null) return false;
                if (parameterType == boolean.class && !(argument instanceof Boolean)
                        || parameterType == int.class && !(argument instanceof Integer)
                        || parameterType == float.class && !(argument instanceof Float)) {
                    return false;
                }
            } else if (argument != null && !parameterType.isInstance(argument)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(String returnType, String[] actual,
            String expectedReturnType, String... expectedParameterTypes) {
        if (!expectedReturnType.equals(returnType) || actual == null
                || actual.length != expectedParameterTypes.length) {
            return false;
        }
        for (int index = 0; index < expectedParameterTypes.length; index++) {
            if (!expectedParameterTypes[index].equals(actual[index])) return false;
        }
        return true;
    }
}
