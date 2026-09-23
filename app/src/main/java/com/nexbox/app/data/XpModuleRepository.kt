package com.nexbox.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import com.nexbox.app.app.App
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.util.NexLog
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.pm.ModuleLoadState
import top.niunaijun.blackbox.entity.pm.XposedRuntimeStatus
import top.niunaijun.blackbox.xposed.ModuleMetadata
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** The screen's blocking data boundary; UI tests can drive real navigation without touching profiles. */
interface XpModuleDataSource {
    fun users(): List<Int>
    fun load(userId: Int): XpModuleRepository.Snapshot
    fun hostCandidates(): List<XpModuleBean>
    fun save(userId: Int, modulePackage: String, enabled: Boolean, targets: Set<String>)
    fun importHost(packageName: String, userId: Int): String
    fun importApk(uri: Uri, userId: Int): String
    fun installExisting(packageName: String, userId: Int)
    fun configurationIntent(packageName: String, userId: Int): Intent?
    fun restartTargets(userId: Int, targets: Set<String>)
}

/** Activation is owned by Bcore. Call blocking methods on Dispatchers.IO. */
class XpModuleRepository(private val context: Context = App.getContext()) : XpModuleDataSource {
    data class TargetApp(val packageName: String, val label: String)
    data class Snapshot(
        val modules: List<XpModuleBean>,
        val targets: List<TargetApp>,
        val reports: List<ModuleLoadState>,
        val status: XposedRuntimeStatus,
        val legacySelections: Set<String>
    )

    private val manager get() = BlackBoxCore.getBXposedManager()
    private val pm get() = context.packageManager

    override fun users(): List<Int> = BlackBoxCore.get().users.map { it.id }

    override fun load(userId: Int): Snapshot {
        return NexLog.trace(TAG, "loadModules", "userId=$userId") { operation ->
            require(userId >= 0)
            val modules = manager.getInstalledModules(userId).map { module ->
                val info = module.applicationInfo
                XpModuleBean(
                    packageName = module.packageName,
                    name = label(info, module.packageName),
                    icon = runCatching { info?.loadIcon(pm) }.getOrNull(),
                    versionName = module.versionName,
                    description = module.description,
                    minXposedVersion = module.minXposedVersion,
                    scopeCount = module.scope.size,
                    isEnabled = module.enabled,
                    userId = userId,
                    installed = true,
                    targets = module.scope.toSet(),
                    supported = module.supported,
                    error = module.error,
                    pendingLegacySelection = module.pendingLegacySelection,
                    modern = module.modern,
                    recommendedScope = module.recommendedScope.toSet(),
                    staticScope = module.staticScope
                )
            }.sortedBy { it.name.lowercase() }
            val targets = BlackBoxCore.getBPackageManager()
                .getInstalledApplications(PackageManager.GET_META_DATA, userId).orEmpty()
                .filter { it.packageName != context.packageName }
                .map { TargetApp(it.packageName, label(it, it.packageName)) }
                .sortedBy { it.label.lowercase() }
            return@trace Snapshot(modules, targets, manager.getModuleStates(userId),
                manager.runtimeStatus, manager.pendingLegacySelections.toSet())
        }
    }

    @Suppress("DEPRECATION")
    override fun hostCandidates(): List<XpModuleBean> {
        return NexLog.trace(TAG, "scanHostModules", "") { operation ->
            com.nexbox.app.util.AppListPermission.requireHostAccess(context)
            return@trace pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != context.packageName && declaresModule(it) }
            .map { info ->
                val parsed = runCatching { ModuleMetadata.read(info.sourceDir) }
                val metadata = parsed.getOrNull()
                val minimum = runCatching { if (metadata?.modern == true) metadata.minApi
                    else ModuleMetadata.legacyMinimum(info.metaData?.get("xposedminversion")) }
                val minVersion = minimum.getOrNull()
                val failure = parsed.exceptionOrNull()?.message ?: minimum.exceptionOrNull()?.message
                (parsed.exceptionOrNull() ?: minimum.exceptionOrNull())?.let {
                    NexLog.w(TAG, "action=inspectHostModule package=${info.packageName} supported=false", it)
                }
                XpModuleBean(
                    packageName = info.packageName,
                    name = label(info, info.packageName),
                    icon = runCatching { info.loadIcon(pm) }.getOrNull(),
                    versionName = runCatching { pm.getPackageInfo(info.packageName, 0).versionName }.getOrNull(),
                    description = null,
                    minXposedVersion = minVersion,
                    scopeCount = 0,
                    isEnabled = false,
                    supported = failure == null,
                    error = failure,
                    modern = metadata?.modern ?: ModuleMetadata.hasModernEntry(info.sourceDir),
                    recommendedScope = metadata?.scope.orEmpty().toSet(),
                    staticScope = metadata?.staticScope ?: false
                )
            }.sortedBy { it.name.lowercase() }.also {
                com.nexbox.app.util.AppListPermission.requireHostAccess(context)
            }
        }
    }

    override fun save(userId: Int, modulePackage: String, enabled: Boolean, targets: Set<String>) {
        NexLog.trace(TAG, "saveModuleScope", "userId=$userId module=$modulePackage enabled=$enabled targetCount=${targets.size}") { operation ->
            require(!enabled || targets.isNotEmpty()) { "Choose at least one target application." }
            NexLog.i(TAG, "setModuleConfig u$userId $modulePackage enabled=$enabled scope=${targets.sorted()}")
            check(manager.setModuleConfig(userId, modulePackage, enabled, targets.sorted())) {
                "The module configuration could not be saved. Refresh and try again."
            }
        }
    }

    /** Copy all APKs, rather than retaining references to host installation paths. */
    override fun importHost(packageName: String, userId: Int): String {
        return NexLog.trace(TAG, "importHostModule", "userId=$userId package=$packageName") { operation ->
            val info = pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            require(declaresModule(info)) { "Not an Xposed module." }
            val base = File(info.sourceDir)
            validateApk(base)
            val splits = info.splitSourceDirs.orEmpty().map(::File)
            require(splits.all { it.isFile }) { "The module has missing split APKs." }
            val snapshot = File.createTempFile("xp-host-", if (splits.isEmpty()) ".apk" else ".apks", context.cacheDir)
            try {
                if (splits.isEmpty()) {
                    base.inputStream().use { input -> snapshot.outputStream().use { input.copyTo(it) } }
                } else {
                    ZipOutputStream(snapshot.outputStream().buffered()).use { zip ->
                        (listOf(base) + splits).forEachIndexed { index, source ->
                            zip.putNextEntry(ZipEntry(if (index == 0) "base.apk" else source.name))
                            source.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
                return@trace install(snapshot, userId)
            } finally {
                snapshot.delete()
            }
        }
    }

    override fun importApk(uri: Uri, userId: Int): String {
        return NexLog.trace(TAG, "importModuleDocument", "userId=$userId source=content-provider") { operation ->
            val staged = File.createTempFile("xp-import-", ".apk", context.cacheDir)
            var bundle: File? = null
            try {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot open this document.")
                stream.use { input -> staged.outputStream().use { input.copyTo(it) } }
                val isApk = ZipFile(staged).use { it.getEntry("AndroidManifest.xml") != null }
                val source = if (isApk) {
                    validateApk(staged)
                    staged
                } else {
                    // Extract only to an application-created temporary filename, never an archive path.
                    val base = File.createTempFile("xp-validate-", ".apk", context.cacheDir)
                    try {
                        ZipFile(staged).use { zip ->
                            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                            val entry = entries.firstOrNull { it.name.substringAfterLast('/') == "base.apk" }
                                ?: entries.firstOrNull { it.name.substringAfterLast('/') == "base-master.apk" }
                                ?: throw IOException("The APKS archive does not contain a base APK.")
                            require(entry.size in 1..MAX_BASE_APK_BYTES) { "Invalid base APK size." }
                            zip.getInputStream(entry).use { input ->
                                base.outputStream().use { output ->
                                    val buffer = ByteArray(32 * 1024)
                                    var count = 0L
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        count += read
                                        require(count <= MAX_BASE_APK_BYTES) { "Base APK is too large." }
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                        validateApk(base)
                    } finally {
                        base.delete()
                    }
                    File.createTempFile("xp-import-", ".apks", context.cacheDir).also {
                        bundle = it
                        staged.inputStream().use { input -> it.outputStream().use { output -> input.copyTo(output) } }
                    }
                }
                return@trace install(source, userId)
            } finally {
                staged.delete()
                bundle?.delete()
            }
        }
    }

    override fun installExisting(packageName: String, userId: Int) {
        NexLog.trace(TAG, "installExistingModule", "userId=$userId package=$packageName") { operation ->
            val result = BlackBoxCore.get().installExistingPackageAsUser(packageName, userId)
            check(result.success) { result.msg ?: "Could not install this module in the profile." }
        }
    }

    private fun install(file: File, userId: Int): String {
        return NexLog.trace(TAG, "installModule", "userId=$userId") { operation ->
            val result = BlackBoxCore.get().installPackageAsUser(file, userId)
            NexLog.i(TAG, "install u$userId ${result.packageName} success=${result.success} msg=${result.msg}")
            check(result.success) { result.msg ?: "Module installation failed." }
            val installed = manager.getInstalledModules(userId).firstOrNull { it.packageName == result.packageName }
                ?: throw IOException("The installed APK is not an Xposed module.")
            NexLog.i(TAG, "inspected ${installed.packageName} minApi=${installed.minXposedVersion} " +
                    "supported=${installed.supported} error=${installed.error}")
            check(installed.supported) { installed.error ?: "This module is unsupported." }
            return@trace installed.packageName
        }
    }

    /**
     * A cheap pre-flight so the user gets an immediate message instead of a silent no-op.
     * It is deliberately looser than the server-side inspector and the guest loader, which both
     * parse the same file through `ModuleEntries`; only their verdict is authoritative. Do not
     * "fix" a rejection here by relaxing the other two.
     */
    @Suppress("DEPRECATION")
    private fun validateApk(file: File) {
        val packageInfo = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA)
            ?: throw IOException("The APK cannot be parsed.")
        require(packageInfo.packageName != context.packageName) { "NexBox cannot import itself." }
        val info = packageInfo.applicationInfo ?: throw IOException("The APK has no application.")
        val metadata = ModuleMetadata.read(file.absolutePath)
        require(metadata.modern || ModuleMetadata.declaresLegacy(info.metaData?.get("xposedmodule"))) {
            "The APK does not declare an Xposed module."
        }
        if (!metadata.modern) ModuleMetadata.legacyMinimum(info.metaData?.get("xposedminversion"))
    }

    /**
     * Resolve the module's configuration screen via the virtual package manager (no host launcher
     * fallback).
     *
     * Many modules offer a "hide launcher icon" switch. Once hidden, the launcher entry is gone and
     * the traditional [Intent.CATEGORY_LAUNCHER] lookup finds nothing. The long-standing Xposed
     * convention for exactly this case is a dedicated settings activity that declares
     * `de.robv.android.xposed.category.MODULE_SETTINGS`; that entry stays resolvable regardless of
     * the launcher icon, so try it first, then fall back to the normal info/launcher categories.
     */
    override fun configurationIntent(packageName: String, userId: Int): Intent? {
        return NexLog.trace(TAG, "resolveModuleSettings", "userId=$userId package=$packageName") { operation ->
            val categories = listOf(XPOSED_MODULE_SETTINGS_CATEGORY, Intent.CATEGORY_INFO, Intent.CATEGORY_LAUNCHER)
            for (category in categories) {
                val query = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(packageName)
                val resolved = BlackBoxCore.getBPackageManager()
                    .queryIntentActivities(query, 0, null, userId).orEmpty().firstOrNull()?.activityInfo
                    ?: continue
                NexLog.i(TAG, "configurationIntent $packageName resolved via '$category' -> ${resolved.name}")
                return@trace Intent(query).setClassName(resolved.packageName, resolved.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            NexLog.w(TAG, "configurationIntent $packageName: no config activity found (module hidden and no MODULE_SETTINGS entry?)")
            operation.finish(false, "reason=no_configuration_activity")
            return@trace null
        }
    }

    override fun restartTargets(userId: Int, targets: Set<String>) {
        NexLog.trace(TAG, "stopModuleTargets", "userId=$userId targetCount=${targets.size}") { operation ->
            targets.forEach {
                BlackBoxCore.get().stopPackage(it, userId)
                operation.step("stopped", "package=$it")
            }
        }
    }

    private fun label(info: ApplicationInfo?, fallback: String): String =
        runCatching { info?.loadLabel(pm)?.toString() ?: fallback }.getOrDefault(fallback)

    @Suppress("DEPRECATION")
    private fun declaresModule(info: ApplicationInfo): Boolean =
        ModuleMetadata.hasModernEntry(info.sourceDir) || ModuleMetadata.declaresLegacy(info.metaData?.get("xposedmodule"))

    private companion object {
        const val TAG = "XpModule"
        // Traditional Xposed settings entry point; a module keeps this activity reachable even when
        // its launcher shortcut is hidden. Recognised by Xposed Installer / LSPosed as well.
        const val XPOSED_MODULE_SETTINGS_CATEGORY = "de.robv.android.xposed.category.MODULE_SETTINGS"
        const val MAX_BASE_APK_BYTES = 512L * 1024 * 1024
    }
}
