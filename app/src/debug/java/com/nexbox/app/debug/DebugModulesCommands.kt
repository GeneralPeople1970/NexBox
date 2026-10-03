package com.nexbox.app.debug

import android.content.Context
import android.net.Uri
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.UserIdentityResolver
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.debug.DebugCommandJson.jsonArray
import com.nexbox.app.debug.DebugCommandJson.scopeAppJson
import com.nexbox.app.debug.DebugCommandJson.stringSet
import com.nexbox.app.debug.DebugCommandTargets.target
import com.nexbox.core.NexBoxCore
import com.nexbox.core.entity.pm.ModuleLoadState
import com.nexbox.core.entity.pm.XposedRuntimeStatus
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal class DebugModulesCommands(context: Context) {
    private val modules = XpModuleRepository(context)

    fun modulesList(payload: JSONObject): JSONObject {
        val snapshot = modules.load(target(payload, destructive = false).userId)
        return moduleSnapshotJson(snapshot)
    }

    fun modulesHostList(): JSONObject = JSONObject().put("modules", JSONArray().apply {
        modules.hostCandidates().forEach { put(moduleJson(it)) }
    })

    fun modulesSet(payload: JSONObject): JSONObject {
        val userId = target(payload, destructive = false).userId
        val module = payload.optString("modulePackage").trim()
        require(module.isNotEmpty()) { "modulePackage is required" }
        modules.save(userId, module, payload.optBoolean("enabled", false), stringSet(payload, "targets"))
        return moduleSnapshotJson(modules.load(userId))
    }

    fun modulesRestart(payload: JSONObject): JSONObject {
        val userId = target(payload, destructive = false).userId
        modules.restartTargets(userId, stringSet(payload, "targets"))
        return JSONObject().put("restarted", true).put("userId", userId)
    }

    fun modulesListAll(): JSONObject = JSONObject().put("host", modulesHostList().getJSONArray("modules"))
        .put("groups", JSONArray().apply {
            UsersRepository.cloneGroups().forEach { user ->
                put(JSONObject().put("userId", user.id).put("createTime", user.createTime)
                    .put("snapshot", moduleSnapshotJson(modules.load(user.id))))
            }
        })

    fun modulesOpenConfig(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        UserIdentityResolver.validateTarget(target)
        val intent = checkNotNull(modules.configurationIntent(packageName, target.userId)) {
            "The module has no management activity"
        }
        UserIdentityResolver.validateTarget(target)
        NexBoxCore.get().startActivity(intent, target.userId)
        return JSONObject().put("requestAccepted", true).put("userId", target.userId)
            .put("createTime", target.createTime).put("modulePackage", packageName)
    }

    fun modulesInstallExisting(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        modules.installExisting(packageName, target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", packageName)
    }

    fun modulesImportHost(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        val installed = modules.importHost(packageName, target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", installed)
    }

    fun modulesImportApk(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val path = payload.optString("path").trim()
        require(path.isNotEmpty()) { "path is required" }
        val installed = modules.importApk(Uri.fromFile(File(path)), target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", installed)
    }

    private fun moduleSnapshotJson(snapshot: XpModuleRepository.Snapshot): JSONObject = JSONObject()
        .put("modules", JSONArray().apply { snapshot.modules.forEach { put(moduleJson(it)) } })
        .put("targets", JSONArray().apply { snapshot.targets.forEach { put(scopeAppJson(it.packageName, it.label, it.versionName)) } })
        .put("reports", JSONArray().apply { snapshot.reports.forEach { put(reportJson(it)) } })
        .put("status", statusJson(snapshot.status))
        .put("legacySelections", jsonArray(snapshot.legacySelections))

    private fun moduleJson(module: XpModuleBean): JSONObject = JSONObject()
        .put("packageName", module.packageName).put("name", module.name).put("versionName", module.versionName ?: JSONObject.NULL)
        .put("description", module.description ?: JSONObject.NULL).put("minXposedVersion", module.minXposedVersion ?: JSONObject.NULL)
        .put("scopeCount", module.scopeCount).put("enabled", module.isEnabled).put("userId", module.userId)
        .put("installed", module.installed).put("targets", jsonArray(module.targets))
        .put("supported", module.supported).put("error", module.error ?: JSONObject.NULL)
        .put("pendingLegacySelection", module.pendingLegacySelection).put("modern", module.modern)
        .put("recommendedScope", jsonArray(module.recommendedScope)).put("staticScope", module.staticScope)

    private fun reportJson(report: ModuleLoadState): JSONObject = JSONObject()
        .put("userId", report.userId).put("pid", report.pid).put("targetPackage", report.targetPackage)
        .put("processName", report.processName).put("modulePackage", report.modulePackage)
        .put("loaded", report.loaded).put("detail", report.detail ?: JSONObject.NULL)
        .put("timestamp", report.timestamp).put("processAlive", report.processAlive).put("restartRequired", report.restartRequired)

    private fun statusJson(status: XposedRuntimeStatus): JSONObject = JSONObject()
        .put("available", status.available).put("state", status.state ?: JSONObject.NULL)
        .put("message", status.message ?: JSONObject.NULL).put("backend", status.backend ?: JSONObject.NULL)
        .put("apiVersion", status.apiVersion).put("configRevision", status.configRevision)
}
