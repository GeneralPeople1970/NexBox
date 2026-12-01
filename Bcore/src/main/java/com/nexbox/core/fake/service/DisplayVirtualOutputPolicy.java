package com.nexbox.core.fake.service;

final class DisplayVirtualOutputPolicy {
    private static final String DISPLAY_MANAGER = "android.hardware.display.IDisplayManager";
    private static final String VIRTUAL_DISPLAY_CONFIG =
            "android.hardware.display.VirtualDisplayConfig";
    private static final String VIRTUAL_DISPLAY_CALLBACK =
            "android.hardware.display.IVirtualDisplayCallback";
    private static final String MEDIA_PROJECTION =
            "android.media.projection.IMediaProjection";

    enum Decision {
        ALLOW,
        REJECT_VIRTUAL_DISPLAY_BACKEND_UNAVAILABLE,
        REJECT_UNSUPPORTED_SIGNATURE
    }

    private DisplayVirtualOutputPolicy() { }

    static Decision classify(String declaringClass, String methodName, String returnType,
            String... parameterTypes) {
        if (!"createVirtualDisplay".equals(methodName)) return Decision.ALLOW;
        if (!DISPLAY_MANAGER.equals(declaringClass)
                || !"int".equals(returnType)
                || !matches(parameterTypes, VIRTUAL_DISPLAY_CONFIG, VIRTUAL_DISPLAY_CALLBACK,
                MEDIA_PROJECTION, "java.lang.String")) {
            return Decision.REJECT_UNSUPPORTED_SIGNATURE;
        }
        return Decision.REJECT_VIRTUAL_DISPLAY_BACKEND_UNAVAILABLE;
    }

    static boolean hasGuestPackageArgument(Object[] args, String guestPackage) {
        return args != null && args.length == 4 && guestPackage != null
                && !guestPackage.isEmpty() && args[3] instanceof String
                && guestPackage.equals(args[3]);
    }

    private static boolean matches(String[] actual, String... expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int index = 0; index < actual.length; index++) {
            if (!expected[index].equals(actual[index])) return false;
        }
        return true;
    }
}
