package com.nexbox.app.debug

import android.content.Context
import com.nexbox.app.debug.DebugCommandJson.jsonArray
import com.nexbox.app.util.NexLog
import com.nexbox.core.NexBoxCore
import org.json.JSONObject

private val DEBUG_HOST_COMMANDS = setOf(
    "help", "logs.get", "logs.set", "logs.enable", "logs.disable", "logs.clear", "logs.list", "logs.history", "logs.export",
    "location.current", "location.favorites-list", "location.favorite-add", "location.favorite-rename", "location.favorite-delete",
    "location.map-source-get", "location.map-source-set"
)

internal class DebugCommandRouter(context: Context) {
    private val users = DebugUsersCommands()
    private val apps = DebugAppsCommands(context)
    private val gms = DebugGmsCommands()
    private val device = DebugDeviceCommands()
    private val location = DebugLocationCommands(context)
    private val modules = DebugModulesCommands(context)
    private val gallery = DebugGalleryCommands(context)
    private val runtime = DebugRuntimeCommands()
    private val logs = DebugLogsCommands(context)

    fun execute(command: String, payload: JSONObject): JSONObject {
        require(command.isNotBlank()) { "Command is required" }
        // Host settings and diagnostics remain usable while virtualization services are unavailable.
        if (command !in DEBUG_HOST_COMMANDS) {
            check(NexBoxCore.get().waitForServicesAvailable(10_000L)) { "NexBox services are unavailable" }
        }
        // Clearing the diagnostic recorder must be the final event in that session. If it were
        // wrapped in NexLog.trace, the trace completion record would immediately repopulate the
        // freshly cleared buffer and file queue.
        if (command == "logs.clear") return logs.logsClear()
        return NexLog.trace("DebugCLI", command, logFields(command, payload)) {
            when (command) {
                "help" -> help()
                "config.retry-stops" -> runtime.retryConfigurationStops(payload)
                "users.list" -> users.usersList()
                "users.clones" -> users.cloneGroups()
                "users.rename" -> users.renameUser(payload)
                "users.delete" -> users.deleteUser(payload)
                "users.prune-empty" -> users.pruneEmptyUser(payload)
                "users.prune-all-empty" -> users.pruneAllEmptyUsers(payload)
                "apps.host-list" -> apps.hostApps(payload)
                "apps.clone-list" -> apps.cloneApps(payload)
                "apps.clone-check" -> apps.cloneCheck(payload)
                "apps.options-get" -> apps.appsOptionsGet()
                "apps.options-set" -> apps.appsOptionsSet(payload)
                "apps.clone-host" -> apps.clone(payload, host = true)
                "apps.clone-apk" -> apps.clone(payload, host = false)
                "apps.start" -> apps.startApp(payload)
                "apps.stop" -> apps.stopApp(payload)
                "apps.clear-data" -> apps.clearApp(payload)
                "apps.uninstall" -> apps.uninstallApp(payload)
                "gms.list" -> gms.gmsList()
                "gms.install" -> gms.gmsInstall(payload)
                "gms.uninstall" -> gms.gmsUninstall(payload)
                "gms.reset" -> gms.gmsReset(payload)
                "device.get" -> device.deviceGet(payload)
                "device.save" -> device.deviceSave(payload)
                "device.randomize" -> device.deviceRandomize(payload)
                "device.reset" -> device.deviceReset(payload)
                "device.scope-get" -> device.deviceScopeGet(payload)
                "device.scope-set" -> device.deviceScopeSet(payload)
                "device.esim-get" -> device.deviceEsimGet()
                "device.esim-set" -> device.deviceEsimSet(payload)
                "sim.get" -> device.simGet(payload)
                "sim.set" -> device.simSet(payload)
                "sim.randomize" -> device.simRandomize(payload)
                "sim.reset" -> device.simReset(payload)
                "sim.enable" -> device.simToggle(payload, true)
                "sim.disable" -> device.simToggle(payload, false)
                "location.get" -> location.locationGet(payload)
                "location.get-app" -> location.locationGetApp(payload)
                "location.apply" -> location.locationApply(payload, saveOnly = false)
                "location.save-point" -> location.locationApply(payload, saveOnly = true)
                "location.disable" -> location.locationDisable(payload)
                "location.reset-app" -> location.locationResetApp(payload)
                "location.scope-get" -> location.locationScopeGet(payload)
                "location.scope-set" -> location.locationScopeSet(payload)
                "location.map-source-get" -> location.mapSourceGet()
                "location.map-source-set" -> location.mapSourceSet(payload)
                "location.current" -> location.currentLocation()
                "location.favorites-list" -> location.favoritesList()
                "location.favorite-add" -> location.favoriteAdd(payload)
                "location.favorite-rename" -> location.favoriteRename(payload)
                "location.favorite-delete" -> location.favoriteDelete(payload)
                "location.favorite-apply" -> location.favoriteApply(payload, saveOnly = false)
                "location.favorite-save-point" -> location.favoriteApply(payload, saveOnly = true)
                "modules.list" -> modules.modulesList(payload)
                "modules.host-list" -> modules.modulesHostList()
                "modules.set" -> modules.modulesSet(payload)
                "modules.restart" -> modules.modulesRestart(payload)
                "modules.list-all" -> modules.modulesListAll()
                "modules.open-config" -> modules.modulesOpenConfig(payload)
                "modules.install-existing" -> modules.modulesInstallExisting(payload)
                "modules.import-host" -> modules.modulesImportHost(payload)
                "modules.import-apk" -> modules.modulesImportApk(payload)
                "gallery.list" -> gallery.galleryList(payload)
                "gallery.rescan" -> gallery.galleryRescan()
                "gallery.get" -> gallery.galleryGet(payload)
                "gallery.preview" -> gallery.galleryPreview(payload)
                "gallery.import" -> gallery.galleryImport(payload)
                "gallery.delete" -> gallery.galleryDelete(payload)
                "gallery.export" -> gallery.galleryExport(payload)
                "runtime.get" -> runtime.runtimeGet(payload)
                "runtime.set" -> runtime.runtimeSet(payload)
                "logs.get" -> logs.logsGet()
                "logs.set" -> logs.logsSet(payload)
                "logs.enable" -> logs.logsSet(JSONObject().put("debugEnabled", true))
                "logs.disable" -> logs.logsSet(JSONObject().put("debugEnabled", false))
                "logs.list" -> logs.logsList(payload)
                "logs.history" -> logs.logsHistory(payload)
                "logs.export" -> logs.logsExport(payload)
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
        "location.scope-set", "location.map-source-get", "location.map-source-set", "location.current",
        "location.favorites-list", "location.favorite-add", "location.favorite-rename", "location.favorite-delete",
        "location.favorite-apply", "location.favorite-save-point", "modules.list",
        "modules.host-list", "modules.list-all", "modules.set", "modules.restart", "modules.open-config", "modules.install-existing", "modules.import-host",
        "modules.import-apk", "gallery.list", "gallery.rescan", "gallery.get", "gallery.preview", "gallery.import", "gallery.delete", "gallery.export",
        "runtime.get", "runtime.set", "logs.get", "logs.set", "logs.enable",
        "logs.disable", "logs.clear", "logs.list", "logs.history", "logs.export"
    ))).put("location", JSONObject()
        .put("current", "Refreshes the device fix; source=device, cache or default. available only confirms a fresh fix.")
        .put("disable", "With packageName: deselects the app from scope and preserves its saved point and override.")
        .put("reset-app", "Clears only the app override; restores group inheritance without changing scope.")
        .put("get-app", "enabled is the saved configuration; effectiveEnabled also accounts for scope."))
}
