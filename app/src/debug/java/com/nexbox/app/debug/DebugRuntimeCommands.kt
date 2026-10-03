package com.nexbox.app.debug

import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.AppManager
import com.nexbox.app.data.RuntimeSettingsChanges
import com.nexbox.app.data.RuntimeSettingsRepository
import com.nexbox.app.debug.DebugCommandJson.optionalPackage
import com.nexbox.app.debug.DebugCommandTargets.target
import com.nexbox.core.utils.ConfigurationAppStopper
import org.json.JSONObject

internal class DebugRuntimeCommands {
    fun runtimeGet(payload: JSONObject = JSONObject()): JSONObject {
        val result = JSONObject()
            .put("hideRoot", AppManager.mNexBoxLoader.hideRoot())
            .put("autoFreeze", AppFreezeManager.isGlobalAutoFreezeEnabled())
            .put("instantFreezeButton", AppFreezeManager.isInstantFreezeButtonEnabled())
        val packageName = optionalPackage(payload)
        if (packageName != null) {
            val owner = target(payload, destructive = false)
            result.put("freezeExcluded", AppFreezeManager.isExcludedFromAutoFreeze(packageName, owner.userId))
        }
        return result
    }

    fun runtimeSet(payload: JSONObject): JSONObject {
        val owner = if (payload.has("userId")) target(payload, destructive = false) else null
        val packageName = optionalPackage(payload)
        if (packageName != null) requireNotNull(owner) { "userId is required for app runtime settings" }
        RuntimeSettingsRepository.apply(RuntimeSettingsChanges(
            hideRoot = if (payload.has("hideRoot")) payload.getBoolean("hideRoot") else null,
            autoFreeze = if (payload.has("autoFreeze")) payload.getBoolean("autoFreeze") else null,
            instantFreezeButton = if (payload.has("instantFreezeButton")) payload.getBoolean("instantFreezeButton") else null,
            freezeExcluded = if (payload.has("freezeExcluded")) payload.getBoolean("freezeExcluded") else null,
            excludeUser = owner,
            excludePackage = packageName
        ))
        return runtimeGet(payload)
    }

    fun retryConfigurationStops(payload: JSONObject): JSONObject {
        val requested = payload.getJSONArray("targets")
        require(requested.length() > 0) { "Captured targets are required" }
        val targets = (0 until requested.length()).map { index ->
            val target = requested.getJSONObject(index)
            ConfigurationAppStopper.Target(target.getString("packageName"), target.getInt("userId"), target.getLong("createTime"))
        }
        ConfigurationAppStopper.stop(targets)
        return JSONObject().put("stopped", true).put("targetCount", targets.size)
    }
}
