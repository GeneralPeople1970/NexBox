package com.nexbox.app.debug

import android.content.Context
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.AppPickerOptions
import com.nexbox.app.data.AppPickerPreferences
import com.nexbox.app.data.AppPickerSort
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.CloneAppActions
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.UserIdentityResolver
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.prepareCloneSource
import com.nexbox.app.debug.DebugCommandJson.jsonArray
import com.nexbox.app.debug.DebugCommandJson.requiredPackage
import com.nexbox.app.debug.DebugCommandTargets.guardedTarget
import com.nexbox.app.debug.DebugCommandTargets.target
import com.nexbox.app.util.AppListPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

internal class DebugAppsCommands(private val context: Context) {
    private val apps = AppsRepository()

    fun hostApps(payload: JSONObject): JSONObject {
        AppListPermission.requireHostAccess(context)
        check(runBlocking(Dispatchers.IO) { apps.previewInstallList() }) { "Host application scan failed" }
        val preview = sortHostApps(apps.hostPreviewSnapshot(), payload)
        val installedBy = linkedMapOf<String, MutableList<Int>>()
        UsersRepository.cloneGroups().forEach { user ->
            apps.getInstalledAppList(user.id).filter { it.isInstalled }.forEach {
                installedBy.getOrPut(it.packageName) { mutableListOf() }.add(user.id)
            }
        }
        return JSONObject().put("apps", JSONArray().apply {
            preview.forEach { put(hostAppJson(it).put("installedUserIds", jsonArray(installedBy[it.packageName].orEmpty()))) }
        }).put("count", preview.size)
    }

    fun cloneApps(payload: JSONObject): JSONObject {
        val groups = if (payload.has("userId")) listOf(target(payload, destructive = false))
        else UsersRepository.cloneGroups().map { CloneTarget(it.id, it.createTime) }
        return JSONObject().put("groups", JSONArray().apply {
            groups.forEach { owner ->
                val appsForUser = runBlocking(Dispatchers.IO) { apps.getVmInstallList(owner) }
                val selected = sortCloneApps(appsForUser, payload)
                put(JSONObject().put("userId", owner.userId).put("createTime", owner.createTime)
                    .put("apps", JSONArray().apply { selected.forEach { put(appJson(it)) } })
                    .put("count", selected.size))
            }
        })
    }

    fun cloneCheck(payload: JSONObject): JSONObject {
        val fromHost = payload.optBoolean("fromHost", !payload.has("path") && payload.has("packageName"))
        val sourceValue = payload.optString(if (fromHost) "packageName" else "path").trim()
        require(sourceValue.isNotEmpty()) { "path or packageName is required" }
        val source = prepareCloneSource(sourceValue)
        return source.use {
            val options = synchronized(UsersRepository.mutationLock) { CloneInstallCoordinator.availableGroups(it) }
            val rawTargetId = if (payload.has("userId")) payload.getInt("userId") else null
            val targetGeneration = rawTargetId?.let { userId ->
                payload.optLong("createTime", UserIdentityResolver.captureTarget(userId).createTime)
            }
            val result = JSONObject().put("packageName", it.packageName).put("fromHost", fromHost)
                .put("fromInstalledPackage", it.fromInstalledPackage)
                .put("groupCount", options.groupCount)
                .put("availableGroups", JSONArray().apply { options.available.forEach { group ->
                    put(JSONObject().put("userId", group.target.userId)
                        .put("createTime", group.target.createTime).put("name", group.name))
                } })
            if (rawTargetId != null) {
                val target = target(JSONObject().put("userId", rawTargetId)
                    .put("createTime", targetGeneration), destructive = false)
                result.put("userId", target.userId).put("createTime", target.createTime)
                    .put("alreadyInstalled", CloneInstallCoordinator.requiresNewUser(it, target))
            }
            result.put("newUserRecommended", options.available.isEmpty())
        }
    }

    fun appsOptionsGet(): JSONObject {
        val options = AppPickerPreferences.get(context).options.value
        return JSONObject().put("sort", options.sort.name).put("reverse", options.reverse)
            .put("showPackageName", options.showPackageName).put("showSystemApps", options.showSystemApps)
    }

    fun appsOptionsSet(payload: JSONObject): JSONObject {
        val preferences = AppPickerPreferences.get(context)
        val current = preferences.options.value
        val sort = payload.optString("sort").takeIf { it.isNotBlank() }?.let { value ->
            AppPickerSort.entries.firstOrNull { it.name.equals(value, true) }
                ?: error("Unknown app sort: $value")
        } ?: current.sort
        preferences.update {
            AppPickerOptions(
                sort = sort,
                reverse = if (payload.has("reverse")) payload.getBoolean("reverse") else it.reverse,
                showPackageName = if (payload.has("showPackageName")) payload.getBoolean("showPackageName") else it.showPackageName,
                showSystemApps = if (payload.has("showSystemApps")) payload.getBoolean("showSystemApps") else it.showSystemApps
            )
        }
        return appsOptionsGet()
    }

    private fun sortHostApps(apps: List<InstalledAppBean>, payload: JSONObject): List<InstalledAppBean> {
        val showSystem = payload.optBoolean("showSystem", false)
        val query = payload.optString("query").trim()
        val sort = payload.optString("sort", "name").lowercase()
        val reverse = payload.optBoolean("reverse", false)
        val filtered = apps.filter { (showSystem || !it.isSystemApp) &&
            (query.isEmpty() || it.name.contains(query, true) || it.packageName.contains(query, true)) }
        val comparator: Comparator<InstalledAppBean> = when (sort) {
            "package", "package_name" -> compareBy<InstalledAppBean> { it.packageName.lowercase() }
            "apk_size", "size" -> Comparator<InstalledAppBean> { left, right -> compareNullableLong(left.apkSizeBytes, right.apkSizeBytes) }
            "first_install", "first_install_time" -> Comparator<InstalledAppBean> { left, right -> compareNullableLong(left.firstInstallTime, right.firstInstallTime) }
            "last_update", "last_update_time" -> Comparator<InstalledAppBean> { left, right -> compareNullableLong(left.lastUpdateTime, right.lastUpdateTime) }
            else -> compareBy<InstalledAppBean> { it.name.lowercase() }
        }.thenBy { it.packageName.lowercase() }
        val ordered = filtered.sortedWith(if (reverse) comparator.reversed() else comparator)
        return payload.optInt("limit", 0).let { if (it > 0) ordered.take(it.coerceAtMost(5000)) else ordered }
    }

    private fun compareNullableLong(left: Long?, right: Long?): Int = when {
        left == null -> if (right == null) 0 else 1
        right == null -> -1
        else -> left.compareTo(right)
    }

    private fun sortCloneApps(apps: List<AppInfo>, payload: JSONObject): List<AppInfo> {
        val query = payload.optString("query").trim()
        val reverse = payload.optBoolean("reverse", false)
        val sort = payload.optString("sort", "name").lowercase()
        val filtered = apps.filter { query.isEmpty() || it.name.contains(query, true) || it.packageName.contains(query, true) }
        val comparator = if (sort == "package" || sort == "package_name")
            compareBy<AppInfo> { it.packageName.lowercase() }
        else compareBy<AppInfo> { it.name.lowercase() }
        val ordered = comparator.thenBy { it.packageName.lowercase() }
        val result = filtered.sortedWith(if (reverse) ordered.reversed() else ordered)
        return payload.optInt("limit", 0).let { if (it > 0) result.take(it.coerceAtMost(5000)) else result }
    }

    fun clone(payload: JSONObject, host: Boolean): JSONObject {
        val sourceValue = payload.optString(if (host) "packageName" else "path").trim()
        require(sourceValue.isNotEmpty()) { if (host) "packageName is required" else "path is required" }
        val source = prepareCloneSource(sourceValue)
        return source.use {
            val receipt = synchronized(UsersRepository.mutationLock) {
                if (payload.optBoolean("newUser", !payload.has("userId"))) {
                    CloneInstallCoordinator.installInNewUser(it)
                } else {
                    val owner = target(payload, destructive = false)
                    check(!CloneInstallCoordinator.requiresNewUser(it, owner)) {
                        "Package is already cloned in this group; use -NewUser to create another group"
                    }
                    CloneInstallCoordinator.install(it, owner)
                }
            }
            val launched = if (payload.optBoolean("launch", false)) {
                CloneAppActions.start(receipt.packageName, receipt.target())
            } else false
            JSONObject().put("userId", receipt.userId).put("createTime", receipt.createTime)
                .put("packageName", receipt.packageName).put("launchRequestAccepted", launched)
        }
    }

    fun startApp(payload: JSONObject): JSONObject {
        val (target, accepted) = synchronized(UsersRepository.mutationLock) {
            val owner = target(payload, destructive = false)
            val packageName = requiredPackage(payload)
            UserIdentityResolver.validateTarget(owner)
            owner to CloneAppActions.start(packageName, owner)
        }
        val packageName = requiredPackage(payload)
        return JSONObject().put("requestAccepted", accepted).put("packageName", packageName)
            .put("userId", target.userId).put("createTime", target.createTime)
    }

    fun stopApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = requiredPackage(payload)
        CloneAppActions.stop(packageName, target)
        return operationResult(packageName, target)
    }

    fun clearApp(payload: JSONObject): JSONObject {
        val target = guardedTarget(payload)
        val packageName = requiredPackage(payload)
        CloneAppActions.clearData(packageName, target)
        return operationResult(packageName, target)
    }

    fun uninstallApp(payload: JSONObject): JSONObject {
        val target = guardedTarget(payload)
        val packageName = requiredPackage(payload)
        CloneAppActions.uninstall(packageName, target)
        return operationResult(packageName, target)
    }

    private fun hostAppJson(app: InstalledAppBean): JSONObject = JSONObject()
        .put("packageName", app.packageName).put("name", app.name)
        .put("sourcePath", app.sourceDir ?: JSONObject.NULL).put("isSystemApp", app.isSystemApp)
        .put("apkSizeBytes", app.apkSizeBytes ?: JSONObject.NULL)
        .put("firstInstallTime", app.firstInstallTime ?: JSONObject.NULL)
        .put("lastUpdateTime", app.lastUpdateTime ?: JSONObject.NULL)

    private fun appJson(app: AppInfo): JSONObject = JSONObject()
        .put("packageName", app.packageName).put("name", app.name)
        .put("sourcePath", app.sourceDir ?: JSONObject.NULL).put("isXpModule", app.isXpModule)

    private fun operationResult(packageName: String, target: CloneTarget): JSONObject = JSONObject()
        .put("success", true).put("packageName", packageName)
        .put("userId", target.userId).put("createTime", target.createTime)
}
