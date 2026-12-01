package com.nexbox.core.core.system.pm;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Pure guards shared by the strict Binder boundary and its unit tests. */
final class InstallRequestPolicy {
    enum SharedCodeAction { INSTALL_NEW_CODE, REUSE_EXISTING_CODE, REJECT_REPLACEMENT }

    private InstallRequestPolicy() { }

    static boolean hasInstalledPackages(Iterable<BPackageSettings> packages, int userId) {
        for (BPackageSettings settings : packages) {
            if (settings.getInstalled(userId)) return true;
        }
        return false;
    }

    static String targetError(int userId, long expectedCreateTime, Long actualCreateTime) {
        if (userId < 0 || expectedCreateTime < 0) return "Invalid virtual user identity";
        if (expectedCreateTime == 0) {
            return actualCreateTime == null ? null : "The requested new virtual user already exists";
        }
        return actualCreateTime != null && actualCreateTime == expectedCreateTime
                ? null : "The target virtual user identity changed";
    }

    static String packageError(String expectedPackageName, String actualPackageName, boolean alreadyInstalled) {
        if (expectedPackageName == null || expectedPackageName.trim().isEmpty()) {
            return "An expected package name is required";
        }
        if (!expectedPackageName.equals(actualPackageName)) return "The installation package changed";
        return alreadyInstalled ? "This application is already installed in the target user" : null;
    }

    static SharedCodeAction sharedCodeAction(boolean installedInAnotherUser, boolean exactCodeMatch) {
        if (!installedInAnotherUser) return SharedCodeAction.INSTALL_NEW_CODE;
        return exactCodeMatch ? SharedCodeAction.REUSE_EXISTING_CODE : SharedCodeAction.REJECT_REPLACEMENT;
    }

    static boolean isTrustedStore(String packageName, String[] guestSigners, String[] hostSigners) {
        return com.nexbox.core.core.GmsCore.VENDING_PKG.equals(packageName)
                && sameSignerKeys(guestSigners, hostSigners);
    }

    static boolean sameSignerKeys(String[] leftSigners, String[] rightSigners) {
        if (leftSigners == null || rightSigners == null || leftSigners.length == 0
                || leftSigners.length != rightSigners.length) return false;
        Set<String> left = new HashSet<>(Arrays.asList(leftSigners));
        Set<String> right = new HashSet<>(Arrays.asList(rightSigners));
        return !left.contains(null) && !right.contains(null)
                && left.size() == leftSigners.length && right.size() == rightSigners.length
                && left.equals(right);
    }
}
