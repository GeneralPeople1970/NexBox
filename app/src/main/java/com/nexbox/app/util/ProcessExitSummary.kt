package com.nexbox.app.util

import android.app.ApplicationExitInfo
import org.json.JSONObject

/** OS metadata only; never includes descriptions, traces or process state payloads. */
internal object ProcessExitSummary {
    fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "unknown"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
        ApplicationExitInfo.REASON_SIGNALED -> "signaled"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
        ApplicationExitInfo.REASON_CRASH -> "java_crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
        ApplicationExitInfo.REASON_ANR -> "anr"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization_failure"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
        ApplicationExitInfo.REASON_OTHER -> "other"
        ApplicationExitInfo.REASON_FREEZER -> "freezer"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "package_state_change"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "package_updated"
        else -> "unrecognized"
    }

    fun text(exit: ApplicationExitInfo): String =
        "exit timestamp=${exit.timestamp} process=${LogPrivacy.tag(exit.processName)} pid=${exit.pid}" +
            " reason=${exit.reason} reasonName=${reasonName(exit.reason)} status=${exit.status}" +
            " importance=${exit.importance} pssKb=${exit.pss} rssKb=${exit.rss}"

    fun json(exit: ApplicationExitInfo): JSONObject = JSONObject()
        .put("timeMillis", exit.timestamp).put("process", LogPrivacy.tag(exit.processName)).put("pid", exit.pid)
        .put("reason", exit.reason).put("reasonName", reasonName(exit.reason))
        .put("status", exit.status).put("importance", exit.importance)
        .put("pssKb", exit.pss).put("rssKb", exit.rss)
}
