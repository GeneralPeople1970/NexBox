package com.nexbox.app.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.AppManager
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.AppPickerOptions
import com.nexbox.app.data.AppPickerPreferences
import com.nexbox.app.data.AppPickerSort
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.FakeLocationAppSnapshot
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.FakeLocationScopeSnapshot
import com.nexbox.app.data.GmsRepository
import com.nexbox.app.data.MapTilePreferences
import com.nexbox.app.data.MapTileProvider
import com.nexbox.app.data.MapTileSettings
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.RuntimeSettingsSaveException
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.data.prepareCloneSource
import com.nexbox.app.util.AppListPermission
import com.nexbox.app.util.NexLog
import com.nexbox.app.view.gallery.NexBoxGalleryPreviewActivity
import com.nexbox.app.view.gallery.GalleryMediaExporter
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaEntry
import com.nexbox.core.media.NexBoxMediaStore
import com.nexbox.core.NexBoxCore
import com.nexbox.core.core.system.user.BUserInfo
import com.nexbox.core.entity.pm.ModuleLoadState
import com.nexbox.core.entity.pm.XposedRuntimeStatus
import com.nexbox.core.fake.device.DeviceSpoofManager
import com.nexbox.core.fake.device.DeviceSpoofProfile
import com.nexbox.core.fake.device.SimProfile
import com.nexbox.core.utils.ConfigurationStopException
import com.nexbox.app.data.RuntimeSettingsChanges
import com.nexbox.app.data.RuntimeSettingsRepository
import com.nexbox.core.utils.ConfigurationAppStopper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private val DEBUG_LOG_COMMANDS = setOf(
    "help", "logs.get", "logs.set", "logs.enable", "logs.disable", "logs.clear", "logs.list", "logs.history", "logs.export"
)

/** Debug-only adb control plane. Release builds do not merge this source set. */
class DebugCommandProvider : ContentProvider() {
    private lateinit var engine: DebugCommandEngine

    override fun onCreate(): Boolean {
        val appContext = requireNotNull(context)
        // ContentProviders are created before Application.onCreate on a cold start. Make the
        // diagnostic surface self-contained so `logs enable/clear` is usable during boot failures.
        NexLog.install(appContext)
        engine = DebugCommandEngine(appContext)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        var command = ""
        if (method != METHOD_EXECUTE) return response(command, false, null,
            IllegalArgumentException("Unsupported debug provider method"))
        if (!isAllowedCaller()) return response(command, false, null,
            SecurityException("Debug commands require adb shell, root, or the app UID"))
        val callingIdentity = Binder.clearCallingIdentity()
        return try {
            val wire = readPayload(arg, extras)
            command = wire.optString("command").trim()
            val payload = wire.optJSONObject("request") ?: JSONObject()
            val result = engine.execute(command, payload)
            val batchFailed = result.optInt("failureCount", 0) > 0
            response(command, !batchFailed, result,
                if (batchFailed) java.io.IOException("Some items failed; see data.failures") else null)
        } catch (failure: Throwable) {
            NexLog.e("DebugCLI", "command=$command stage=failed", failure)
            val saved = if (failure is ConfigurationStopException) {
                val targets = JSONArray().apply {
                    failure.failedTargets.forEach { target ->
                        put(JSONObject().put("packageName", target.packageName).put("userId", target.userId)
                            .put("createTime", target.generation))
                    }
                }
                JSONObject().put("configurationSaved", true).put("retryCommand", "config.retry-stops")
                    .put("failedTargets", targets).put("retryRequest", JSONObject().put("targets", targets))
            } else if (failure is RuntimeSettingsSaveException) {
                if (failure.unconfirmedKeys.isEmpty()) {
                    JSONObject().put("configurationSaved", false).put("previousConfigurationRestored", true)
                } else {
                    JSONObject().put("configurationSaved", JSONObject.NULL).put("partialSavePossible", true)
                        .put("unconfirmedKeys", JSONArray(failure.unconfirmedKeys.toList()))
                }
            } else null
            response(command, false, saved, failure)
        } finally {
            Binder.restoreCallingIdentity(callingIdentity)
        }
    }

    private fun isAllowedCaller(): Boolean {
        val uid = Binder.getCallingUid()
        return uid == Process.myUid() || uid == SHELL_UID || uid == ROOT_UID
    }

    private fun readPayload(arg: String?, extras: Bundle?): JSONObject {
        val encodedArg = arg?.trim().orEmpty()
        val path = if (encodedArg.startsWith("file:")) encodedArg.removePrefix("file:").trim()
            else extras?.getString(EXTRA_PAYLOAD_PATH)?.trim().orEmpty()
        if (path.isNotEmpty()) {
            val file = File(path).canonicalFile
            val root = requireNotNull(context).getExternalFilesDir(DEBUG_DIRECTORY)?.canonicalFile
                ?: File(requireNotNull(context).filesDir, DEBUG_DIRECTORY).canonicalFile
            require(file.path.startsWith(root.path + File.separator)) { "Payload path is outside the debug directory" }
            require(file.isFile && file.length() <= MAX_PAYLOAD_BYTES) { "Invalid or oversized payload file" }
            return try {
                JSONObject(file.readText(Charsets.UTF_8))
            } finally {
                file.delete()
            }
        }
        val encoded = if (encodedArg.startsWith("b64:")) encodedArg.removePrefix("b64:").trim()
            else extras?.getString(EXTRA_PAYLOAD_B64)?.trim().orEmpty()
        if (encoded.isEmpty()) return JSONObject().put("command", encodedArg)
        val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "Payload is too large" }
        return JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun response(command: String, ok: Boolean, data: JSONObject?, failure: Throwable?): Bundle {
        val envelope = JSONObject()
            .put("schema", 1)
            .put("ok", ok)
            .put("command", command)
            .put("requestId", UUID.randomUUID().toString())
        if (data != null || ok) envelope.put("data", data ?: JSONObject())
        if (!ok) envelope.put("error", JSONObject()
            .put("code", errorCode(failure))
            .put("message", failure?.message?.take(512) ?: "Debug command failed"))
        val json = envelope.toString()
        val bytes = json.toByteArray(Charsets.UTF_8)
        return Bundle().apply {
            putBoolean("ok", ok)
            if (bytes.size <= MAX_INLINE_RESPONSE_BYTES) {
                putString("json_b64", Base64.encodeToString(bytes,
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            } else {
                val directory = requireNotNull(context).getExternalFilesDir(DEBUG_DIRECTORY)
                    ?: error("External app storage is unavailable for a large response")
                check(directory.isDirectory || directory.mkdirs()) { "Could not create response directory" }
                directory.listFiles().orEmpty().filter {
                    it.isFile && it.name.startsWith("response-") &&
                        System.currentTimeMillis() - it.lastModified() > RESPONSE_RETENTION_MS
                }.forEach { it.delete() }
                val output = File.createTempFile("response-", ".json", directory)
                FileOutputStream(output).use { it.write(bytes) }
                putString("json_path", output.absolutePath)
            }
        }
    }

    private fun errorCode(failure: Throwable?): String = when (failure) {
        is ConfigurationStopException -> "config_saved_stop_failed"
        is RuntimeSettingsSaveException -> "runtime_settings_save_failed"
        is SecurityException -> "permission_denied"
        is IllegalArgumentException -> "invalid_request"
        is IllegalStateException -> "state_unavailable"
        else -> "command_failed"
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        const val METHOD_EXECUTE = "execute"
        const val EXTRA_PAYLOAD_B64 = "payload_b64"
        const val EXTRA_PAYLOAD_PATH = "payload_path"
        const val DEBUG_DIRECTORY = "debug-cli"
        private const val MAX_PAYLOAD_BYTES = 512 * 1024L
        private const val MAX_INLINE_RESPONSE_BYTES = 48 * 1024
        private const val RESPONSE_RETENTION_MS = 10 * 60 * 1000L
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
    }
}

private class DebugCommandEngine(private val context: Context) {
    private val apps = AppsRepository()
    private val locations = FakeLocationRepository()
    private val gms = GmsRepository()
    private val modules = XpModuleRepository(context)

    fun execute(command: String, payload: JSONObject): JSONObject {
        require(command.isNotBlank()) { "Command is required" }
        // Diagnostics remain usable while virtualization services are starting or unavailable.
        if (command !in DEBUG_LOG_COMMANDS) {
            check(NexBoxCore.get().waitForServicesAvailable(10_000L)) { "NexBox services are unavailable" }
        }
        // Clearing the diagnostic recorder must be the final event in that session. If it were
        // wrapped in NexLog.trace, the trace completion record would immediately repopulate the
        // freshly cleared buffer and file queue.
        if (command == "logs.clear") return logsClear()
        return NexLog.trace("DebugCLI", command, logFields(command, payload)) {
            when (command) {
                "help" -> help()
                "config.retry-stops" -> retryConfigurationStops(payload)
                "users.list" -> usersList()
                "users.clones" -> cloneGroups()
                "users.rename" -> renameUser(payload)
                "users.delete" -> deleteUser(payload)
                "users.prune-empty" -> pruneEmptyUser(payload)
                "users.prune-all-empty" -> pruneAllEmptyUsers(payload)
                "apps.host-list" -> hostApps(payload)
                "apps.clone-list" -> cloneApps(payload)
                "apps.clone-check" -> cloneCheck(payload)
                "apps.options-get" -> appsOptionsGet()
                "apps.options-set" -> appsOptionsSet(payload)
                "apps.clone-host" -> clone(payload, host = true)
                "apps.clone-apk" -> clone(payload, host = false)
                "apps.start" -> startApp(payload)
                "apps.stop" -> stopApp(payload)
                "apps.clear-data" -> clearApp(payload)
                "apps.uninstall" -> uninstallApp(payload)
                "gms.list" -> gmsList()
                "gms.install" -> gmsInstall(payload)
                "gms.uninstall" -> gmsUninstall(payload)
                "gms.reset" -> gmsReset(payload)
                "device.get" -> deviceGet(payload)
                "device.save" -> deviceSave(payload)
                "device.randomize" -> deviceRandomize(payload)
                "device.reset" -> deviceReset(payload)
                "device.scope-get" -> deviceScopeGet(payload)
                "device.scope-set" -> deviceScopeSet(payload)
                "device.esim-get" -> deviceEsimGet()
                "device.esim-set" -> deviceEsimSet(payload)
                "sim.get" -> simGet(payload)
                "sim.set" -> simSet(payload)
                "sim.randomize" -> simRandomize(payload)
                "sim.reset" -> simReset(payload)
                "sim.enable" -> simToggle(payload, true)
                "sim.disable" -> simToggle(payload, false)
                "location.get" -> locationGet(payload)
                "location.get-app" -> locationGetApp(payload)
                "location.apply" -> locationApply(payload, saveOnly = false)
                "location.save-point" -> locationApply(payload, saveOnly = true)
                "location.disable" -> locationDisable(payload)
                "location.reset-app" -> locationResetApp(payload)
                "location.scope-get" -> locationScopeGet(payload)
                "location.scope-set" -> locationScopeSet(payload)
                "location.map-source-get" -> mapSourceGet()
                "location.map-source-set" -> mapSourceSet(payload)
                "modules.list" -> modulesList(payload)
                "modules.host-list" -> modulesHostList()
                "modules.set" -> modulesSet(payload)
                "modules.restart" -> modulesRestart(payload)
                "modules.list-all" -> modulesListAll()
                "modules.open-config" -> modulesOpenConfig(payload)
                "modules.install-existing" -> modulesInstallExisting(payload)
                "modules.import-host" -> modulesImportHost(payload)
                "modules.import-apk" -> modulesImportApk(payload)
                "gallery.list" -> galleryList(payload)
                "gallery.rescan" -> galleryRescan()
                "gallery.get" -> galleryGet(payload)
                "gallery.preview" -> galleryPreview(payload)
                "gallery.import" -> galleryImport(payload)
                "gallery.delete" -> galleryDelete(payload)
                "gallery.export" -> galleryExport(payload)
                "runtime.get" -> runtimeGet(payload)
                "runtime.set" -> runtimeSet(payload)
                "logs.get" -> logsGet()
                "logs.set" -> logsSet(payload)
                "logs.enable" -> logsSet(JSONObject().put("debugEnabled", true))
                "logs.disable" -> logsSet(JSONObject().put("debugEnabled", false))
                "logs.list" -> logsList(payload)
                "logs.history" -> logsHistory(payload)
                "logs.export" -> logsExport(payload)
                else -> error("Unknown debug command: $command")
            }
        }
    }

    private fun logFields(command: String, payload: JSONObject): String {
        val fields = mutableListOf("command=$command")
        if (payload.has("userId")) fields += "userId=${payload.optInt("userId", -1)}"
        if (payload.has("packageName")) fields += "package=${payload.optString("packageName").take(120)}"
        if (payload.has("createTime")) fields += "generation=${payload.optLong("createTime", -1L)}"
        return fields.joinToString(" ")
    }

    private fun usersList(): JSONObject = JSONObject().put("users", JSONArray().apply {
        UsersRepository.users().forEach { put(userJson(it)) }
    })

    private fun cloneGroups(): JSONObject = JSONObject().put("groups", JSONArray().apply {
        UsersRepository.cloneGroups().forEach { put(userJson(it).put("cloneGroup", true)) }
    })

    private fun renameUser(payload: JSONObject): JSONObject {
        val user = guardedUser(payload)
        val name = payload.optString("name").trim()
        require(name.isNotEmpty() && name.length <= 32) { "name must contain 1..32 characters" }
        UsersRepository.rename(user, name)
        return JSONObject().put("user", userJson(currentUser(payload)))
    }

    private fun deleteUser(payload: JSONObject): JSONObject {
        val user = guardedUser(payload)
        UsersRepository.delete(user)
        return JSONObject().put("deleted", true).put("userId", user.id).put("createTime", user.createTime)
    }

    private fun pruneEmptyUser(payload: JSONObject): JSONObject {
        val target = guardedTarget(payload)
        val before = UsersRepository.users().any { it.id == target.userId && it.createTime == target.createTime }
        UsersRepository.pruneEmptyUser(target)
        val remains = UsersRepository.users().any { it.id == target.userId && it.createTime == target.createTime }
        return JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("removed", before && !remains).put("retained", remains)
    }

    private fun pruneAllEmptyUsers(payload: JSONObject): JSONObject {
        require(payload.optBoolean("confirm", false)) { "confirm=true is required" }
        return synchronized(UsersRepository.mutationLock) {
            val before = UsersRepository.users().associate { it.id to it.createTime }
            UsersRepository.pruneEmptyUsers()
            val after = UsersRepository.users().associate { it.id to it.createTime }
            val removed = before.filter { (userId, createTime) -> after[userId] != createTime }.map { (userId, createTime) ->
                JSONObject().put("userId", userId).put("createTime", createTime)
            }
            JSONObject().put("removed", JSONArray().apply { removed.forEach(::put) })
                .put("removedCount", removed.size)
                .put("remaining", JSONArray().apply { after.forEach { (userId, createTime) ->
                    put(JSONObject().put("userId", userId).put("createTime", createTime))
                } })
        }
    }

    private fun hostApps(payload: JSONObject): JSONObject {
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

    private fun cloneApps(payload: JSONObject): JSONObject {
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

    private fun cloneCheck(payload: JSONObject): JSONObject {
        val fromHost = payload.optBoolean("fromHost", !payload.has("path") && payload.has("packageName"))
        val sourceValue = payload.optString(if (fromHost) "packageName" else "path").trim()
        require(sourceValue.isNotEmpty()) { "path or packageName is required" }
        val source = prepareCloneSource(sourceValue)
        return source.use {
            val options = synchronized(UsersRepository.mutationLock) { CloneInstallCoordinator.availableGroups(it) }
            val rawTargetId = if (payload.has("userId")) payload.getInt("userId") else null
            val targetGeneration = rawTargetId?.let { userId ->
                payload.optLong("createTime", CloneInstallCoordinator.captureTarget(userId).createTime)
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

    private fun appsOptionsGet(): JSONObject {
        val options = AppPickerPreferences.get(context).options.value
        return JSONObject().put("sort", options.sort.name).put("reverse", options.reverse)
            .put("showPackageName", options.showPackageName).put("showSystemApps", options.showSystemApps)
    }

    private fun appsOptionsSet(payload: JSONObject): JSONObject {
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

    private fun clone(payload: JSONObject, host: Boolean): JSONObject {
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
                NexBoxCore.get().launchApk(receipt.packageName, receipt.userId)
            } else false
            JSONObject().put("userId", receipt.userId).put("createTime", receipt.createTime)
                .put("packageName", receipt.packageName).put("launchRequestAccepted", launched)
        }
    }

    private fun startApp(payload: JSONObject): JSONObject {
        val (target, accepted) = synchronized(UsersRepository.mutationLock) {
            val owner = target(payload, destructive = false)
            val packageName = requiredPackage(payload)
            CloneInstallCoordinator.validateTarget(owner)
            owner to NexBoxCore.get().launchApk(packageName, owner.userId)
        }
        val packageName = requiredPackage(payload)
        return JSONObject().put("requestAccepted", accepted).put("packageName", packageName)
            .put("userId", target.userId).put("createTime", target.createTime)
    }

    private fun stopApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = requiredPackage(payload)
        CloneInstallCoordinator.stop(packageName, target)
        return operationResult(packageName, target)
    }

    private fun clearApp(payload: JSONObject): JSONObject {
        val target = guardedTarget(payload)
        val packageName = requiredPackage(payload)
        CloneInstallCoordinator.clearData(packageName, target)
        return operationResult(packageName, target)
    }

    private fun uninstallApp(payload: JSONObject): JSONObject {
        val target = guardedTarget(payload)
        val packageName = requiredPackage(payload)
        CloneInstallCoordinator.uninstall(packageName, target)
        return operationResult(packageName, target)
    }

    private fun gmsList(): JSONObject = JSONObject().put("profiles", JSONArray().apply {
        gms.getGmsInstalledListSync().forEach { put(it.toJson()) }
    })

    private fun gmsInstall(payload: JSONObject): JSONObject {
        return synchronized(UsersRepository.mutationLock) {
            val owner = groupTarget(payload, destructive = false)
            val success = gms.installGms(owner.userId)
            gmsState(owner).put("success", success)
        }
    }

    private fun gmsUninstall(payload: JSONObject): JSONObject {
        return synchronized(UsersRepository.mutationLock) {
            val owner = groupTarget(payload, destructive = true)
            val success = gms.uninstallGms(owner.userId)
            gmsState(owner).put("success", success)
        }
    }

    private fun gmsReset(payload: JSONObject): JSONObject {
        return synchronized(UsersRepository.mutationLock) {
            val owner = groupTarget(payload, destructive = true)
            val success = gms.resetGmsEnvironment(owner)
            gmsState(owner).put("success", success)
        }
    }

    private fun deviceGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profile = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        return profileJson(profile).put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL)
            .put("scopePackages", stringSetJson(DeviceSpoofManager.getScopePackages(target.userId, target.createTime)))
    }

    private fun deviceSave(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profileObject = if (payload.has("profile")) payload.getJSONObject("profile") else payload
        val base = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        val profile = profileFromJson(base, profileObject, target.userId)
        if (packageName == null) DeviceSpoofManager.saveUserProfile(target.userId, target.createTime, profile)
        else DeviceSpoofManager.saveAppProfile(packageName, target.userId, target.createTime, profile)
        return deviceGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun deviceRandomize(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val part = payload.optString("part", "all")
        val profile = if (packageName != null && part == "all") {
            DeviceSpoofManager.randomizeAppProfile(packageName, target.userId, target.createTime)
        } else {
            val base = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
            else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
            val next = when (part) {
                "ids" -> DeviceSpoofManager.randomizeIdentifiers(base)
                "model" -> DeviceSpoofManager.randomizeModel(base)
                "sim" -> {
                    require(base.simProfile.enabled && base.simProfile.cards.isNotEmpty()) {
                        "Enable at least one virtual SIM before randomizing SIM fields"
                    }
                    base.withSimProfile(base.simProfile.randomizedCards())
                }
                "all" -> DeviceSpoofManager.randomizeAll(base)
                else -> error("part must be all, ids, model, or sim")
            }
            if (packageName == null) DeviceSpoofManager.saveUserProfile(target.userId, target.createTime, next)
            else DeviceSpoofManager.saveAppProfile(packageName, target.userId, target.createTime, next)
            next
        }
        return profileJson(profile).put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL).put("part", part)
    }

    private fun deviceReset(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        if (packageName == null) DeviceSpoofManager.resetToDefaults(target.userId, target.createTime)
        else DeviceSpoofManager.resetAppProfile(packageName, target.userId, target.createTime)
        return deviceGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun deviceScopeGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        return JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packages", stringSetJson(DeviceSpoofManager.getScopePackages(target.userId, target.createTime)))
    }

    private fun deviceScopeSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        DeviceSpoofManager.saveScopePackages(target.userId, target.createTime, stringSet(payload, "packages"))
        return deviceScopeGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime))
    }

    private fun deviceEsimGet(): JSONObject = JSONObject().put("enabled", DeviceSpoofManager.initializeGlobalEsimSpoofSetting())

    private fun deviceEsimSet(payload: JSONObject): JSONObject {
        require(payload.has("enabled")) { "enabled is required" }
        DeviceSpoofManager.setGlobalEsimSpoofEnabled(payload.getBoolean("enabled"))
        return deviceEsimGet()
    }

    private fun simGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profile = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        return JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL)
            .put("simProfile", JSONObject(profile.simProfile.toJson()))
    }

    private fun simSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val profileObject = when {
            payload.has("simProfile") -> payload.getJSONObject("simProfile")
            payload.has("profile") -> payload.getJSONObject("profile")
            else -> payload
        }
        val base = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(SimProfile.fromDraftJson(profileObject.toString()))
        if (packageName == null) DeviceSpoofManager.saveUserProfile(target.userId, target.createTime, next)
        else DeviceSpoofManager.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun simRandomize(payload: JSONObject): JSONObject =
        deviceRandomize(JSONObject(payload.toString()).put("part", "sim"))

    private fun simReset(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val base = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(SimProfile.disabled())
        if (packageName == null) DeviceSpoofManager.saveUserProfile(target.userId, target.createTime, next)
        else DeviceSpoofManager.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun simToggle(payload: JSONObject, enabled: Boolean): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val base = if (packageName == null) DeviceSpoofManager.getProfile(target.userId, target.createTime)
        else DeviceSpoofManager.getAppProfile(packageName, target.userId, target.createTime)
        val next = base.withSimProfile(base.simProfile.withEnabled(enabled))
        if (packageName == null) DeviceSpoofManager.saveUserProfile(target.userId, target.createTime, next)
        else DeviceSpoofManager.saveAppProfile(packageName, target.userId, target.createTime, next)
        return simGet(JSONObject().put("userId", target.userId).put("createTime", target.createTime)
            .put("packageName", packageName ?: JSONObject.NULL))
    }

    private fun locationGet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        return scopeJson(locations.loadScope(target.userId))
            .put("userId", target.userId).put("createTime", target.createTime)
    }

    private fun locationGetApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val snapshot = locations.loadAppLocation(target.userId, requiredPackage(payload), target.createTime)
        return appLocationJson(snapshot)
    }

    private fun locationApply(payload: JSONObject, saveOnly: Boolean): JSONObject {
        val target = target(payload, destructive = false)
        val latitude = payload.getDouble("latitude")
        val longitude = payload.getDouble("longitude")
        val packageName = optionalPackage(payload)
        val success = if (packageName == null) {
            if (saveOnly) locations.saveGlobalPoint(target.userId, target.createTime, latitude, longitude)
            else locations.applyGlobalLocation(target.userId, latitude, longitude, target.createTime) >= 0
        } else {
            if (saveOnly) locations.saveAppPoint(target.userId, packageName, target.createTime, latitude, longitude)
            else locations.applyAppLocation(target.userId, packageName, target.createTime, latitude, longitude)
        }
        check(success) { "Location operation was not confirmed" }
        return if (packageName == null) locationGet(payload) else locationGetApp(payload)
    }

    private fun locationDisable(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = optionalPackage(payload)
        val success = if (packageName == null) locations.clearGlobalLocation(target.userId, target.createTime)
        else locations.clearAppLocation(target.userId, packageName, target.createTime)
        check(success) { "Location disable was not confirmed" }
        return if (packageName == null) locationGet(payload) else locationGetApp(payload)
    }

    private fun locationResetApp(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = requiredPackage(payload)
        check(locations.resetAppLocation(target.userId, packageName, target.createTime)) { "Location inheritance was not confirmed" }
        return locationGetApp(payload)
    }

    private fun locationScopeGet(payload: JSONObject): JSONObject = locationGet(payload)

    private fun locationScopeSet(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        check(locations.saveScope(target.userId, target.createTime, stringSet(payload, "packages"))) {
            "Location scope was not confirmed"
        }
        return locationGet(payload)
    }

    private fun mapSourceGet(): JSONObject {
        val settings = MapTilePreferences(context).read()
        return mapSourceJson(settings)
    }

    private fun mapSourceSet(payload: JSONObject): JSONObject {
        val provider = MapTileProvider.fromPreference(payload.optString("provider", "carto"))
        val settings = MapTileSettings(provider, payload.optString("template"), payload.optString("attribution"))
        check(MapTilePreferences(context).save(settings)) { "Map source was not saved" }
        return mapSourceJson(settings)
    }

    private fun modulesList(payload: JSONObject): JSONObject {
        val snapshot = modules.load(target(payload, destructive = false).userId)
        return moduleSnapshotJson(snapshot)
    }

    private fun modulesHostList(): JSONObject = JSONObject().put("modules", JSONArray().apply {
        modules.hostCandidates().forEach { put(moduleJson(it)) }
    })

    private fun modulesSet(payload: JSONObject): JSONObject {
        val userId = target(payload, destructive = false).userId
        val module = payload.optString("modulePackage").trim()
        require(module.isNotEmpty()) { "modulePackage is required" }
        modules.save(userId, module, payload.optBoolean("enabled", false), stringSet(payload, "targets"))
        return moduleSnapshotJson(modules.load(userId))
    }

    private fun modulesRestart(payload: JSONObject): JSONObject {
        val userId = target(payload, destructive = false).userId
        modules.restartTargets(userId, stringSet(payload, "targets"))
        return JSONObject().put("restarted", true).put("userId", userId)
    }

    private fun modulesListAll(): JSONObject = JSONObject().put("host", modulesHostList().getJSONArray("modules"))
        .put("groups", JSONArray().apply {
            UsersRepository.cloneGroups().forEach { user ->
                put(JSONObject().put("userId", user.id).put("createTime", user.createTime)
                    .put("snapshot", moduleSnapshotJson(modules.load(user.id))))
            }
        })

    private fun modulesOpenConfig(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        CloneInstallCoordinator.validateTarget(target)
        val intent = checkNotNull(modules.configurationIntent(packageName, target.userId)) {
            "The module has no management activity"
        }
        CloneInstallCoordinator.validateTarget(target)
        NexBoxCore.get().startActivity(intent, target.userId)
        return JSONObject().put("requestAccepted", true).put("userId", target.userId)
            .put("createTime", target.createTime).put("modulePackage", packageName)
    }

    private fun modulesInstallExisting(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        modules.installExisting(packageName, target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", packageName)
    }

    private fun modulesImportHost(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val packageName = payload.optString("modulePackage").trim()
        require(packageName.isNotEmpty()) { "modulePackage is required" }
        val installed = modules.importHost(packageName, target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", installed)
    }

    private fun modulesImportApk(payload: JSONObject): JSONObject {
        val target = target(payload, destructive = false)
        val path = payload.optString("path").trim()
        require(path.isNotEmpty()) { "path is required" }
        val installed = modules.importApk(Uri.fromFile(File(path)), target.userId)
        return JSONObject().put("installed", true).put("userId", target.userId).put("packageName", installed)
    }

    private fun galleryList(payload: JSONObject): JSONObject {
        val query = payload.optString("query").trim()
        val mediaType = payload.optString("type", "all").lowercase()
        require(mediaType in setOf("all", "image", "video")) { "type must be all, image, or video" }
        val reverse = payload.optBoolean("reverse", false)
        val requestedLimit = payload.optInt("limit", 300)
        require(requestedLimit in 1..5000) { "limit must be between 1 and 5000" }
        val limit = requestedLimit
        val entries = NexBoxMediaStore.listMediaEntries(NexBoxMediaContract.SHARED_USER_ID)
            .filter { entry ->
                entry.isPending == 0 &&
                (mediaType == "all" || (mediaType == "image" && !entry.isVideo) ||
                    (mediaType == "video" && entry.isVideo)) &&
                    (query.isEmpty() || entry.displayName.orEmpty().contains(query, true) ||
                        entry.mimeType.orEmpty().contains(query, true))
            }.let { if (reverse) it.reversed() else it }.take(limit)
        return JSONObject().put("count", entries.size).put("entries", JSONArray().apply {
            entries.forEach { put(mediaEntryJson(it)) }
        })
    }

    private fun galleryRescan(): JSONObject {
        NexBoxMediaStore.rescanUser(NexBoxMediaContract.SHARED_USER_ID)
        return JSONObject().put("rescanned", true).put("count", NexBoxMediaStore
            .listMediaEntries(NexBoxMediaContract.SHARED_USER_ID).size)
    }

    private fun galleryGet(payload: JSONObject): JSONObject {
        val id = payload.optLong("mediaId", -1L)
        require(id > 0L) { "mediaId is required" }
        val entry = checkNotNull(NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, id)) {
            "Media entry does not exist"
        }
        return mediaEntryJson(entry)
    }

    private fun galleryPreview(payload: JSONObject): JSONObject {
        val id = payload.optLong("mediaId", -1L)
        require(id > 0L) { "mediaId is required" }
        checkNotNull(NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, id)) {
            "Media entry does not exist"
        }
        val intent = NexBoxGalleryPreviewActivity.intentFor(context, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return JSONObject().put("requestAccepted", true).put("mediaId", id)
    }

    private fun galleryImport(payload: JSONObject): JSONObject {
        val paths = mutableListOf<String>()
        payload.optString("path").takeIf { it.isNotBlank() }?.let(paths::add)
        payload.optJSONArray("paths")?.let { array -> for (index in 0 until array.length()) paths += array.getString(index) }
            ?: payload.optString("paths").takeIf { it.isNotBlank() }?.let { value -> paths += value.split(',').map(String::trim) }
        require(paths.isNotEmpty()) { "path or paths is required" }
        val imported = JSONArray()
        val failures = JSONArray()
        paths.forEach { raw ->
            try {
                val file = raw.takeIf { !it.startsWith("content://") }?.let { File(it).canonicalFile }
                if (file != null) require(file.isFile && file.canRead()) { "Media file is not readable" }
                val uri = file?.let { Uri.fromFile(it) } ?: Uri.parse(raw)
                val mime = context.contentResolver.getType(uri) ?: file?.let { NexBoxMediaContract.inferMimeType(it) }
                val entry = NexBoxMediaStore.importMedia(context, NexBoxMediaContract.SHARED_USER_ID, uri, mime)
                imported.put(mediaEntryJson(entry))
            } catch (failure: Exception) {
                failures.put(JSONObject().put("path", raw.take(512)).put("message", failure.message ?: failure.javaClass.simpleName))
            }
        }
        return JSONObject().put("imported", imported).put("importedCount", imported.length())
            .put("failures", failures).put("failureCount", failures.length())
    }

    private fun galleryDelete(payload: JSONObject): JSONObject {
        require(payload.optBoolean("confirm", false)) { "confirm=true is required" }
        val ids = mutableListOf<Long>()
        if (payload.has("mediaId")) ids += payload.getLong("mediaId")
        payload.optJSONArray("mediaIds")?.let { array -> for (index in 0 until array.length()) ids += array.getLong(index) }
        require(ids.isNotEmpty()) { "mediaId or mediaIds is required" }
        val deleted = JSONArray()
        val failures = JSONArray()
        ids.distinct().forEach { id ->
            try {
                val entry = checkNotNull(NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, id)) {
                    "Media entry does not exist"
                }
                check(NexBoxMediaStore.delete(NexBoxMediaContract.SHARED_USER_ID, entry.privateUri, null, null) > 0) {
                    "Media file could not be deleted"
                }
                deleted.put(id)
            } catch (failure: Exception) {
                failures.put(JSONObject().put("mediaId", id).put("message", failure.message ?: failure.javaClass.simpleName))
            }
        }
        return JSONObject().put("deleted", deleted).put("deletedCount", deleted.length())
            .put("failures", failures).put("failureCount", failures.length())
    }

    private fun galleryExport(payload: JSONObject): JSONObject {
        val ids = mutableListOf<Long>()
        if (payload.has("mediaId")) ids += payload.getLong("mediaId")
        payload.optJSONArray("mediaIds")?.let { array -> for (index in 0 until array.length()) ids += array.getLong(index) }
        require(ids.isNotEmpty()) { "mediaId or mediaIds is required" }
        val exported = JSONArray()
        val failures = JSONArray()
        ids.distinct().forEach { id ->
            try {
                val uri = runBlocking(Dispatchers.IO) { GalleryMediaExporter.export(context, id) }
                exported.put(JSONObject().put("mediaId", id).put("uri", uri.toString()))
            } catch (failure: Exception) {
                failures.put(JSONObject().put("mediaId", id).put("message", failure.message ?: failure.javaClass.simpleName))
            }
        }
        return JSONObject().put("exported", exported).put("exportedCount", exported.length())
            .put("failures", failures).put("failureCount", failures.length())
    }

    private fun mediaEntryJson(entry: NexBoxMediaEntry): JSONObject = JSONObject()
        .put("id", entry.id).put("displayName", entry.displayName ?: JSONObject.NULL)
        .put("title", entry.title ?: JSONObject.NULL).put("mimeType", entry.mimeType ?: JSONObject.NULL)
        .put("sizeBytes", entry.size).put("dateAdded", entry.dateAdded).put("dateModified", entry.dateModified)
        .put("dateTaken", entry.dateTaken).put("relativePath", entry.relativePath ?: JSONObject.NULL)
        .put("width", entry.width).put("height", entry.height).put("duration", entry.duration)
        .put("isVideo", entry.isVideo).put("isPending", entry.isPending)
        .put("publicUri", entry.publicUri.toString()).put("privateUri", entry.privateUri.toString())

    private fun runtimeGet(payload: JSONObject = JSONObject()): JSONObject {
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

    private fun logsGet(): JSONObject {
        val settings = NexLog.settings.value
        val entries = NexLog.snapshot()
        val levelCounts = JSONObject()
        NexLog.Level.entries.forEach { level ->
            levelCounts.put(level.name, entries.count { it.level == level })
        }
        val levels = JSONArray().apply {
            NexLog.Level.entries.forEach { level ->
                put(JSONObject().put("name", level.name).put("label", level.label).put("priority", level.priority))
            }
        }
        return JSONObject()
            .put("recordingEnabled", settings.recordingEnabled)
            .put("adbEnabled", settings.adbEnabled)
            .put("debugEnabled", settings.recordingEnabled && settings.adbEnabled)
            .put("cliEnabled", settings.recordingEnabled && settings.adbEnabled)
            .put("captureEnabled", settings.recordingEnabled || settings.adbEnabled)
            .put("entryCount", entries.size)
            .put("maxEntries", 3000)
            .put("levelCounts", levelCounts)
            .put("levels", levels)
            .put("storageError", NexLog.storageError.value ?: JSONObject.NULL)
            .put("oldestTimeMillis", entries.minOfOrNull { it.timeMillis } ?: JSONObject.NULL)
            .put("newestTimeMillis", entries.maxOfOrNull { it.timeMillis } ?: JSONObject.NULL)
    }

    private fun logsSet(payload: JSONObject): JSONObject {
        val combinedKey = when {
            payload.has("debugEnabled") -> "debugEnabled"
            payload.has("cliEnabled") -> "cliEnabled"
            else -> null
        }
        if (combinedKey != null) {
            val requested = payload.getBoolean(combinedKey)
            check(NexLog.setDebugEnabled(requested) &&
                NexLog.settings.value.recordingEnabled == requested &&
                NexLog.settings.value.adbEnabled == requested) { "Could not update debug logging setting" }
        }
        if (payload.has("recordingEnabled")) {
            val requested = payload.getBoolean("recordingEnabled")
            check(NexLog.setRecordingEnabled(requested) &&
                NexLog.settings.value.recordingEnabled == requested) { "Could not update recording setting" }
        }
        if (payload.has("adbEnabled")) {
            val requested = payload.getBoolean("adbEnabled")
            check(NexLog.setAdbEnabled(requested) &&
                NexLog.settings.value.adbEnabled == requested) { "Could not update adb logging setting" }
        }
        return logsGet()
    }

    private fun logsClear(): JSONObject {
        val before = NexLog.snapshot().size
        NexLog.i("DebugCLI", "action=clear-logs entries=$before")
        check(NexLog.clear()) { "Could not clear diagnostic logs" }
        return logsGet()
            .put("clearedEntries", before)
            .put("clearScheduled", true)
    }

    private fun logsList(payload: JSONObject): JSONObject {
        val all = NexLog.snapshot()
        val filtered = filterLogEntries(all, payload)
        val limit = logLimit(payload)
        val selected = if (payload.optBoolean("newestFirst", true)) {
            filtered.sortedWith(compareByDescending<NexLog.Entry> { it.timeMillis }.thenByDescending { it.id })
        } else {
            filtered.sortedWith(compareBy<NexLog.Entry> { it.timeMillis }.thenBy { it.id })
        }.take(limit)
        return JSONObject()
            .put("totalCount", all.size)
            .put("matchedCount", filtered.size)
            .put("returnedCount", selected.size)
            .put("minLevel", payload.optString("minLevel").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("level", payload.optString("level").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("query", payload.optString("query").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("tag", payload.optString("tag").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("userId", if (payload.has("userId")) payload.getInt("userId") else JSONObject.NULL)
            .put("createTime", if (payload.has("createTime")) payload.getLong("createTime") else JSONObject.NULL)
            .put("packageName", payload.optString("packageName").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("process", payload.optString("process").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("thread", payload.optString("thread").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("session", payload.optString("session").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("context", payload.optString("context").trim().takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("entries", JSONArray().apply { selected.forEach { put(logEntryJson(it)) } })
    }

    private fun logsHistory(payload: JSONObject): JSONObject {
        val minimum = payload.optString("minLevel").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val exact = payload.optString("level").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val queryTerms = payload.optString("query").trim().take(160).split(Regex("\\s+"))
            .filter { it.isNotEmpty() }.take(12)
        val tag = payload.optString("tag").trim().takeIf { it.isNotEmpty() }
        val requestedLimit = payload.optInt("limit", 1000)
        require(requestedLimit in 1..10000) { "limit must be between 1 and 10000" }
        val limit = requestedLimit
        val history = NexLog.historyForDebug()
        val lines = JSONArray()
        var matched = 0
        outer@ for (file in history) {
            val fileLines = file.text.lines()
            for (index in fileLines.indices) {
                val line = fileLines[index]
                if (line.isBlank()) continue
                val level = NexLog.Level.entries.firstOrNull { line.contains(" ${it.label}/") }
                if (minimum != null && (level == null || level.priority < minimum.priority)) continue
                if (exact != null && level != exact) continue
                if (tag != null && !line.contains("/$tag:", true) && !line.contains(" $tag/", true)) continue
                if (!queryTerms.all { term -> line.contains(term, true) }) continue
                matched++
                if (lines.length() < limit) {
                    lines.put(JSONObject().put("file", file.name).put("line", index + 1).put("text", line))
                }
                if (lines.length() >= limit && payload.optBoolean("stopAtLimit", false)) break@outer
            }
        }
        return JSONObject().put("matchedCount", matched).put("returnedCount", lines.length())
            .put("files", history.size).put("entries", lines)
    }

    private fun logsExport(payload: JSONObject): JSONObject {
        val diagnostics = payload.optBoolean("diagnostics", false)
        val snapshot = NexLog.snapshot()
        val filtered = if (diagnostics) emptyList() else filterLogEntries(snapshot, payload)
        val uri = if (diagnostics) NexLog.exportDiagnosticsForShare()
        else NexLog.exportForShare(filtered, "CLI filtered logs")
        check(uri != null) { "Log export is unavailable" }
        val directory = requireNotNull(context.getExternalFilesDir(DebugCommandProvider.DEBUG_DIRECTORY)) {
            "External app storage is unavailable for log export"
        }
        check(directory.isDirectory || directory.mkdirs()) { "Could not create debug export directory" }
        directory.listFiles().orEmpty().filter {
            it.isFile && it.name.startsWith("logs-export-") &&
                System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L
        }.forEach { it.delete() }
        val extension = if (diagnostics) ".zip" else ".txt"
        val output = File.createTempFile("logs-export-", extension, directory)
        try {
            val input = context.contentResolver.openInputStream(uri)
            checkNotNull(input) { "Could not read generated log export" }.use { stream ->
                output.outputStream().use { out -> stream.copyTo(out) }
            }
        } catch (failure: Throwable) {
            output.delete()
            throw failure
        }
        return JSONObject()
            .put("kind", if (diagnostics) "diagnostics" else "snapshot")
            .put("path", output.absolutePath)
            .put("fileName", output.name)
            .put("sizeBytes", output.length())
            .put("diagnostics", diagnostics)
            .put("matchedCount", if (diagnostics) JSONObject.NULL else filtered.size)
    }

    private fun filterLogEntries(entries: List<NexLog.Entry>, payload: JSONObject): List<NexLog.Entry> {
        val minimum = payload.optString("minLevel").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val exact = payload.optString("level").trim().takeIf { it.isNotEmpty() }?.let(::parseLogLevelFilter)
        val queryTerms = payload.optString("query").trim().take(160).split(Regex("\\s+"))
            .filter { it.isNotEmpty() }.take(12)
        val tag = payload.optString("tag").trim().takeIf { it.isNotEmpty() }
        val process = payload.optString("process").trim().takeIf { it.isNotEmpty() }
        val thread = payload.optString("thread").trim().takeIf { it.isNotEmpty() }
        val session = payload.optString("session").trim().takeIf { it.isNotEmpty() }
        val context = payload.optString("context").trim().takeIf { it.isNotEmpty() }
        val packageName = payload.optString("packageName").trim().takeIf { it.isNotEmpty() }
        val userId = if (payload.has("userId")) payload.getInt("userId") else null
        val userContext = userId?.let { Regex("(?:^|\\s)userId=${Regex.escape(it.toString())}(?:\\s|$)") }
        val createTime = if (payload.has("createTime")) payload.getLong("createTime") else null
        val generationContext = createTime?.let { Regex("(?:^|\\s)generation=${Regex.escape(it.toString())}(?:\\s|$)") }
        val since = if (payload.has("sinceMillis")) payload.getLong("sinceMillis") else null
        val until = if (payload.has("untilMillis")) payload.getLong("untilMillis") else null
        require(since == null || until == null || since <= until) { "sinceMillis must be <= untilMillis" }
        return entries.filter { entry ->
            (minimum == null || entry.level.priority >= minimum.priority) &&
                (exact == null || entry.level == exact) &&
                (tag == null || entry.tag.contains(tag, ignoreCase = true)) &&
                (process == null || entry.origin?.process?.contains(process, true) == true) &&
                (thread == null || entry.origin?.thread?.contains(thread, true) == true) &&
                (session == null || entry.origin?.session?.contains(session, true) == true) &&
                (context == null || entry.origin?.context?.contains(context, true) == true) &&
                (packageName == null || entry.message.contains(packageName, true) ||
                    entry.origin?.context?.contains(packageName, true) == true) &&
                matchesRegex(userContext, entry.origin?.context) &&
                matchesRegex(generationContext, entry.origin?.context) &&
                (since == null || entry.timeMillis >= since) &&
                (until == null || entry.timeMillis <= until) &&
                queryTerms.all { term ->
                    entry.tag.contains(term, true) || entry.message.contains(term, true) ||
                        entry.origin?.let { origin ->
                            origin.process.contains(term, true) || origin.thread.contains(term, true) ||
                                origin.session.contains(term, true) || origin.context.contains(term, true)
                        } == true
                }
        }
    }

    private fun logLimit(payload: JSONObject): Int {
        val limit = payload.optInt("limit", 300)
        require(limit in 1..3000) { "limit must be between 1 and 3000" }
        return limit
    }

    private fun matchesRegex(regex: Regex?, value: String?): Boolean =
        regex == null || (value != null && regex.containsMatchIn(value))

    private fun parseLogLevel(value: String): NexLog.Level = NexLog.Level.entries.firstOrNull {
        it.name.equals(value, ignoreCase = true) || it.label.equals(value, ignoreCase = true)
    } ?: error("Unknown log level: $value")

    private fun parseLogLevelFilter(value: String): NexLog.Level? = when {
        value.equals("all", ignoreCase = true) || value.equals("none", ignoreCase = true) -> null
        else -> parseLogLevel(value)
    }

    private fun logEntryJson(entry: NexLog.Entry): JSONObject = JSONObject()
        .put("id", entry.id)
        .put("timeMillis", entry.timeMillis)
        .put("level", entry.level.name)
        .put("priority", entry.level.priority)
        .put("tag", entry.tag)
        .put("message", entry.message)
        .put("origin", entry.origin?.let {
            JSONObject().put("timeMillis", it.timeMillis).put("process", it.process).put("pid", it.pid)
                .put("thread", it.thread).put("session", it.session).put("context", it.context)
        } ?: JSONObject.NULL)

    private fun runtimeSet(payload: JSONObject): JSONObject {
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

    private fun retryConfigurationStops(payload: JSONObject): JSONObject {
        val requested = payload.getJSONArray("targets")
        require(requested.length() > 0) { "Captured targets are required" }
        val targets = (0 until requested.length()).map { index ->
            val target = requested.getJSONObject(index)
            ConfigurationAppStopper.Target(target.getString("packageName"), target.getInt("userId"), target.getLong("createTime"))
        }
        ConfigurationAppStopper.stop(targets)
        return JSONObject().put("stopped", true).put("targetCount", targets.size)
    }

    private fun help(): JSONObject = JSONObject().put("commands", jsonArray(listOf(
        "help",
        "config.retry-stops",
        "users.list", "users.clones", "users.rename", "users.delete", "users.prune-empty", "users.prune-all-empty",
        "apps.host-list", "apps.clone-list", "apps.clone-check", "apps.options-get", "apps.options-set", "apps.clone-host", "apps.clone-apk", "apps.start",
        "apps.stop", "apps.clear-data", "apps.uninstall", "gms.list", "gms.install", "gms.uninstall",
        "gms.reset", "device.get", "device.save", "device.randomize", "device.reset", "device.scope-get",
        "device.scope-set", "device.esim-get", "device.esim-set", "sim.get", "sim.set", "sim.enable", "sim.disable", "sim.randomize", "sim.reset",
        "location.get", "location.get-app",
        "location.apply", "location.save-point", "location.disable", "location.reset-app", "location.scope-get",
        "location.scope-set", "location.map-source-get", "location.map-source-set", "modules.list",
        "modules.host-list", "modules.list-all", "modules.set", "modules.restart", "modules.open-config", "modules.install-existing", "modules.import-host",
        "modules.import-apk", "gallery.list", "gallery.rescan", "gallery.get", "gallery.preview", "gallery.import", "gallery.delete", "gallery.export",
        "runtime.get", "runtime.set", "logs.get", "logs.set", "logs.enable",
        "logs.disable", "logs.clear", "logs.list", "logs.history", "logs.export"
    )))

    private fun currentUser(payload: JSONObject): BUserInfo {
        val id = payload.optInt("userId", -1)
        require(id >= 0) { "userId is required" }
        return UsersRepository.users().firstOrNull { it.id == id }
            ?: error("Virtual user $id does not exist")
    }

    private fun guardedUser(payload: JSONObject): BUserInfo {
        require(payload.has("createTime")) { "createTime is required for this operation" }
        val user = currentUser(payload)
        check(payload.getLong("createTime") == user.createTime) { "User generation changed" }
        return user
    }

    private fun target(payload: JSONObject, destructive: Boolean): CloneTarget {
        val user = if (destructive) guardedUser(payload) else currentUser(payload)
        if (payload.has("createTime")) check(payload.getLong("createTime") == user.createTime) { "User generation changed" }
        return CloneTarget(user.id, user.createTime)
    }

    private fun guardedTarget(payload: JSONObject): CloneTarget = target(payload, destructive = true)

    private fun groupTarget(payload: JSONObject, destructive: Boolean): CloneTarget {
        val owner = target(payload, destructive)
        check(UsersRepository.cloneGroups().any { it.id == owner.userId && it.createTime == owner.createTime }) {
            "A populated clone group is required"
        }
        return owner
    }

    private fun optionalPackage(payload: JSONObject): String? =
        if (payload.isNull("packageName")) null else payload.optString("packageName").trim().takeIf { it.isNotEmpty() }

    private fun requiredPackage(payload: JSONObject): String = payload.optString("packageName").trim().also {
        require(it.isNotEmpty()) { "packageName is required" }
    }

    private fun userJson(user: BUserInfo): JSONObject = JSONObject()
        .put("userId", user.id).put("createTime", user.createTime)
        .put("name", user.name ?: "").put("status", user.status?.name ?: JSONObject.NULL)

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

    private fun gmsState(target: CloneTarget): JSONObject = JSONObject()
        .put("userId", target.userId).put("createTime", target.createTime)
        .put("installed", NexBoxCore.get().isInstallGms(target.userId))
        .put("hasTraces", NexBoxCore.get().hasGmsTraces(target.userId))

    private fun profileJson(profile: DeviceSpoofProfile): JSONObject = JSONObject()
        .put("manufacturer", profile.manufacturer).put("brand", profile.brand).put("model", profile.model)
        .put("device", profile.device).put("product", profile.product).put("fingerprint", profile.fingerprint)
        .put("serial", profile.serial).put("androidId", profile.androidId).put("imei", profile.imei)
        .put("macAddress", profile.macAddress).put("oaid", profile.oaid).put("catalogId", profile.catalogId)
        .put("buildMode", profile.buildMode).put("simProfile", JSONObject(profile.simProfile.toJson()))

    private fun profileFromJson(base: DeviceSpoofProfile, json: JSONObject, userId: Int): DeviceSpoofProfile {
        val manufacturer = json.optStringOrDefault("manufacturer", base.manufacturer)
        val brand = json.optStringOrDefault("brand", base.brand)
        val model = json.optStringOrDefault("model", base.model)
        val device = json.optStringOrDefault("device", base.device)
        val product = json.optStringOrDefault("product", base.product)
        val fingerprint = json.optStringOrDefault("fingerprint", base.fingerprint)
        val androidId = json.optStringOrDefault("androidId", base.androidId)
        val build = if (json.has("brand") || json.has("device") || json.has("product") || json.has("fingerprint")) {
            DeviceSpoofProfile(manufacturer, brand, model, device, product, fingerprint,
                base.serial, androidId, base.imei, base.macAddress, base.oaid,
                json.optStringOrDefault("catalogId", base.catalogId),
                json.optStringOrDefault("buildMode", base.buildMode), base.simProfile)
        } else DeviceSpoofManager.editProfile(userId, base, manufacturer, model, androidId)
        val sim = if (json.has("simProfile") && !json.isNull("simProfile"))
            SimProfile.fromDraftJson(json.getJSONObject("simProfile").toString()) else base.simProfile
        return DeviceSpoofProfile(
            build.manufacturer, build.brand, build.model, build.device, build.product, build.fingerprint,
            json.optStringOrDefault("serial", base.serial), androidId,
            json.optStringOrDefault("imei", base.imei), json.optStringOrDefault("macAddress", base.macAddress),
            json.optStringOrDefault("oaid", base.oaid), build.catalogId, build.buildMode, sim
        )
    }

    private fun scopeJson(snapshot: FakeLocationScopeSnapshot): JSONObject = JSONObject()
        .put("createTime", snapshot.createTime).put("enabled", snapshot.enabled)
        .put("point", pointJson(snapshot.point)).put("selectedPackages", jsonArray(snapshot.selectedPackages))
        .put("independentPackages", jsonArray(snapshot.independentPackages))
        .put("apps", JSONArray().apply { snapshot.apps.forEach { put(scopeAppJson(it.packageName, it.label, it.versionName)) } })

    private fun appLocationJson(snapshot: FakeLocationAppSnapshot): JSONObject = JSONObject()
        .put("createTime", snapshot.createTime).put("packageName", snapshot.app.packageName)
        .put("name", snapshot.app.label).put("versionName", snapshot.app.versionName ?: JSONObject.NULL)
        .put("selected", snapshot.selected).put("independent", snapshot.independent)
        .put("enabled", snapshot.enabled).put("point", pointJson(snapshot.point))

    private fun scopeAppJson(packageName: String, label: String, versionName: String?): JSONObject = JSONObject()
        .put("packageName", packageName).put("name", label).put("versionName", versionName ?: JSONObject.NULL)

    private fun pointJson(point: Pair<Double, Double>?): Any = point?.let {
        JSONObject().put("latitude", it.first).put("longitude", it.second)
    } ?: JSONObject.NULL

    private fun mapSourceJson(settings: MapTileSettings): JSONObject = JSONObject()
        .put("provider", settings.provider.preferenceValue).put("template", settings.customTemplate)
        .put("attribution", settings.customAttribution)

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

    private fun stringSet(payload: JSONObject, key: String): Set<String> {
        val array = payload.optJSONArray(key)
        if (array != null) return buildSet {
            for (index in 0 until array.length()) add(array.getString(index).trim())
        }.filterTo(linkedSetOf()) { it.isNotEmpty() }
        return payload.optString(key).split(',').map(String::trim).filter { it.isNotEmpty() }.toSet()
    }

    private fun stringSetJson(values: Set<String>?): Any = values?.let(::jsonArray) ?: JSONObject.NULL

    private fun jsonArray(values: Iterable<*>): JSONArray = JSONArray().apply { values.forEach { put(it) } }

    private fun GmsBean.toJson(): JSONObject = JSONObject()
        .put("userId", userId).put("name", userName).put("installed", isInstalled).put("hasTraces", hasTraces)

    private fun BUserInfo.toJson(): JSONObject = userJson(this)

}

private fun JSONObject.optStringOrDefault(key: String, fallback: String): String =
    if (has(key) && !isNull(key)) optString(key) else fallback
