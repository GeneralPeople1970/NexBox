package com.nexbox.core.core.system.xposed

import android.content.pm.ApplicationInfo
import com.nexbox.core.xposed.ModuleMetadata

/** Unsupported/disabled module declarations must not become ordinary scope targets. */
class XposedModulePolicy private constructor() {
    companion object {
        @JvmStatic
        fun isCandidate(info: ApplicationInfo?): Boolean {
            if (info == null) return false
            val metadata = info.metaData
            return metadata != null && (metadata.containsKey("xposedmodule") || metadata.containsKey("xposedminversion"))
                || ModuleMetadata.hasModernEntry(info.sourceDir)
        }

        /** Only an explicit static declaration can make a module (including itself) a target. */
        @JvmStatic
        fun allowsTarget(modulePackage: String, targetPackage: String, targetIsModule: Boolean,
                         staticScope: Boolean, declaredScope: Collection<String>): Boolean =
            if (staticScope) targetPackage in declaredScope
            else targetPackage != modulePackage && !targetIsModule
    }
}
