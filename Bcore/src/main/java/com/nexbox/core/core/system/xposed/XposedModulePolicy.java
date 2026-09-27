package com.nexbox.core.core.system.xposed;

import android.content.pm.ApplicationInfo;
import android.os.Bundle;

import com.nexbox.core.xposed.ModuleMetadata;

/** Shared discovery boundary: unsupported module candidates are not ordinary scope targets. */
public final class XposedModulePolicy {
    private XposedModulePolicy() { }

    public static boolean isCandidate(ApplicationInfo info) {
        if (info == null) return false;
        Bundle metadata = info.metaData;
        // Keep invalid/disabled legacy declarations in the module list so inspection can report
        // their error. They must not reappear as hook, device, or location scope targets.
        return (metadata != null && (metadata.containsKey("xposedmodule")
                || metadata.containsKey("xposedminversion")))
                || ModuleMetadata.hasModernEntry(info.sourceDir);
    }
}
