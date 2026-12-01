package com.nexbox.core.fake.service;

import java.util.Arrays;

final class DevicePolicyQueryPolicy {
    private static final String COMPONENT = "android.content.ComponentName";
    private static final String INT = "int";

    private DevicePolicyQueryPolicy() { }

    static boolean isSupported(String method, String returnType, Class<?>[] parameterTypes) {
        if (parameterTypes == null) return false;
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        switch (method) {
            case "getActiveAdmins":
                return "java.util.List".equals(returnType)
                        && Arrays.equals(names, new String[]{INT});
            case "isAdminActive":
                return "boolean".equals(returnType)
                        && Arrays.equals(names, new String[]{COMPONENT, INT});
            case "isUsbDataSignalingEnabled":
                return "boolean".equals(returnType)
                        && Arrays.equals(names, new String[]{"java.lang.String"});
            default:
                return false;
        }
    }
}
