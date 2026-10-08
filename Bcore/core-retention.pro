# Keep all dynamic Android/JNI/Binder/Xposed boundaries. Only these directly referenced,
# non-Parcelable implementation helpers may be optimized, renamed or removed by R8.
# This one file is used by the library shrinker and exported to its consumers.
-keep class !com.nexbox.core.core.system.pm.InstallRequestPolicy,
            !com.nexbox.core.core.system.accounts.AccountWritePolicy,
            !com.nexbox.core.core.system.accounts.AccountWritePolicy$*,
            !com.nexbox.core.core.system.pm.CloneGroupSummary,
            !com.nexbox.core.core.system.pm.CloneGroupSummary$*,
            !com.nexbox.core.core.system.location.LocationBatch,
            !com.nexbox.core.core.system.location.LocationBatch$*,
            !com.nexbox.core.core.system.location.LocationTargetCache,
            !com.nexbox.core.core.system.location.LocationTargetCache$*,
            com.nexbox.core.** { *; }
