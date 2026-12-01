package com.nexbox.core.core.system.am;

import android.content.pm.ProviderInfo;
import java.util.Arrays;
import java.util.Objects;

final class ProviderProcessLaunchPolicy {
    private ProviderProcessLaunchPolicy() { }

    static boolean isValidRequest(String authority, int requestedUserId, int callerUserId,
            long callerGeneration, long currentGeneration) {
        return authority != null && !authority.isEmpty() && authority.length() <= 255
                && authority.indexOf(';') < 0 && authority.indexOf('@') < 0
                && requestedUserId >= 0 && requestedUserId == callerUserId
                && callerGeneration > 0L && callerGeneration == currentGeneration;
    }

    static boolean matchesResolvedProvider(ProviderInfo expected, ProviderInfo current, String authority) {
        return expected != null && current != null && expected.applicationInfo != null
                && current.applicationInfo != null && hasAuthority(expected.authority, authority)
                && hasAuthority(current.authority, authority)
                && Objects.equals(expected.packageName, current.packageName)
                && Objects.equals(expected.name, current.name)
                && Objects.equals(expected.processName, current.processName)
                && expected.applicationInfo.uid == current.applicationInfo.uid
                && Objects.equals(expected.applicationInfo.packageName, current.applicationInfo.packageName)
                && Objects.equals(expected.applicationInfo.sourceDir, current.applicationInfo.sourceDir)
                && Arrays.equals(expected.applicationInfo.splitSourceDirs,
                        current.applicationInfo.splitSourceDirs)
                && expected.enabled == current.enabled
                && expected.exported == current.exported
                && Objects.equals(expected.readPermission, current.readPermission)
                && Objects.equals(expected.writePermission, current.writePermission);
    }

    private static boolean hasAuthority(String authorities, String expected) {
        if (authorities == null || expected == null) return false;
        for (String authority : authorities.split(";")) {
            if (expected.equals(authority)) return true;
        }
        return false;
    }
}
