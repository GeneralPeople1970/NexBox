package com.nexbox.core.fake.service.context.providers;

import android.content.pm.ProviderInfo;
import java.util.Arrays;

public final class GuestProviderCallPolicy {
    enum Decision {
        DENY,
        ALLOW,
        REQUIRE_PROVIDER_PERMISSIONS
    }

    private GuestProviderCallPolicy() { }

    static Decision decision(boolean providerInfoAvailable, boolean userMatches, boolean sameVirtualApp,
            boolean enabled, boolean exported, boolean readPermissionRequired,
            boolean writePermissionRequired) {
        if (!providerInfoAvailable || !userMatches) return Decision.DENY;
        if (!enabled) return Decision.DENY;
        if (sameVirtualApp) return Decision.ALLOW;
        if (!exported) return Decision.DENY;
        return readPermissionRequired || writePermissionRequired
                ? Decision.REQUIRE_PROVIDER_PERMISSIONS : Decision.ALLOW;
    }

    static String effectivePermission(String specificPermission, String defaultPermission) {
        return specificPermission == null || specificPermission.isEmpty()
                ? defaultPermission : specificPermission;
    }

    static boolean isCallSignature(String returnType, String[] parameterTypes) {
        if (!"android.os.Bundle".equals(returnType) || parameterTypes == null) return false;
        return Arrays.equals(parameterTypes, new String[]{
                "java.lang.String", "java.lang.String", "java.lang.String", "android.os.Bundle"
        }) || Arrays.equals(parameterTypes, new String[]{
                "java.lang.String", "java.lang.String", "java.lang.String", "java.lang.String",
                "android.os.Bundle"
        }) || Arrays.equals(parameterTypes, new String[]{
                "android.content.AttributionSource", "java.lang.String", "java.lang.String",
                "java.lang.String", "android.os.Bundle"
        });
    }

    static boolean isCallSignature(Class<?> returnType, Class<?>[] parameterTypes) {
        if (returnType == null || parameterTypes == null) return false;
        String[] names = new String[parameterTypes.length];
        for (int i = 0; i < parameterTypes.length; i++) names[i] = parameterTypes[i].getName();
        return isCallSignature(returnType.getName(), names);
    }

    static boolean matchesCaller(String callerPackage, int callerAppId, int callerUserId,
            long callerGeneration, String livePackage, int liveAppId, int liveUserId,
            long liveGeneration) {
        return callerPackage != null && callerPackage.equals(livePackage)
                && callerAppId >= 0 && callerAppId == liveAppId
                && callerUserId >= 0 && callerUserId == liveUserId
                && callerGeneration > 0L && callerGeneration == liveGeneration;
    }

    static boolean sameProviderCallMetadata(ProviderInfo current, ProviderInfo candidate) {
        if (current == null || candidate == null || current.applicationInfo == null
                || candidate.applicationInfo == null) return false;
        return java.util.Objects.equals(current.packageName, candidate.packageName)
                && java.util.Objects.equals(current.name, candidate.name)
                && java.util.Objects.equals(current.authority, candidate.authority)
                && current.applicationInfo.uid == candidate.applicationInfo.uid
                && java.util.Objects.equals(current.applicationInfo.sourceDir, candidate.applicationInfo.sourceDir)
                && Arrays.equals(current.applicationInfo.splitSourceDirs,
                        candidate.applicationInfo.splitSourceDirs)
                && current.enabled == candidate.enabled
                && current.applicationInfo.enabled == candidate.applicationInfo.enabled
                && current.exported == candidate.exported
                && java.util.Objects.equals(current.readPermission, candidate.readPermission)
                && java.util.Objects.equals(current.writePermission, candidate.writePermission);
    }
}
