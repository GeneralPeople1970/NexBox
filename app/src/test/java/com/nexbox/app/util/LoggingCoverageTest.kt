package com.nexbox.app.util

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Source contracts complement runtime tests: new features must not silently bypass diagnostics. */
class LoggingCoverageTest {
    private val root = listOf(File("."), File("..")).first { File(it, "Bcore/src/main").isDirectory }.canonicalFile
    private fun source(path: String) = File(root, path).readText()
    private fun withoutComments(text: String) = text.replace(Regex("/\\*[\\s\\S]*?\\*/|(?m)^\\s*//.*$"), "")

    @Test fun javaAndKotlinContainerLogsUseTheSharedDestinations() {
        val roots = listOf("app/src/main/java", "Bcore/src/main/java", "xposed-runtime/src/main/java")
        val direct = Regex("(?<![A-Za-z0-9_])(?:android\\.util\\.)?Log\\.(?:v|d|i|w|e|wtf|println)\\s*\\(")
        val stderr = Regex("\\.printStackTrace\\(\\s*\\)|System\\.(?:out|err)\\.(?:print|println|printf)\\s*\\(")
        val violations = roots.flatMap { relative -> File(root, relative).walkTopDown().onEnter { it.name != "external" }.filter {
            it.isFile && it.extension in setOf("kt", "java")
        }.mapNotNull { file ->
            val code = withoutComments(file.readText())
            if ((file.name != "NexLog.kt" && direct.containsMatchIn(code)) || stderr.containsMatchIn(code)) file.relativeTo(root).path else null
        }.toList() }
        assertTrue("Bypassed log controls: $violations", violations.isEmpty())
    }

    @Test fun ownedNativeCodeAndLegacyCrashPathsCannotBypassOptIn() {
        val nativeFiles = listOf("Bcore/src/main/cpp", "xposed-runtime/src/main/cpp").flatMap { relative ->
            File(root, relative).walkTopDown().onEnter { it.name !in setOf("third_party", "xdl", "Dobby") }
                .filter { it.isFile && it.extension in setOf("cpp", "h", "hpp") }.toList()
        }
        val rawNative = Regex("__android_log_(?:print|write|vprint)\\s*\\(|ExceptionDescribe\\s*\\(")
        assertTrue(nativeFiles.filter { rawNative.containsMatchIn(withoutComments(it.readText())) }.map { it.path }.toString(),
            nativeFiles.none { rawNative.containsMatchIn(withoutComments(it.readText())) })
        val core = source("Bcore/src/main/java/com/nexbox/core/NexBoxCore.java")
        assertFalse(core.contains("logcat -c")); assertFalse(core.contains("logcat -d"))
        assertFalse(core.contains("LogSender.send")); assertFalse(core.contains("StackTraceFilter.install()"))
        assertTrue(source("Bcore/src/main/java/com/nexbox/core/utils/CrashMonitor.java").contains("RuntimeLog.crash(thread, throwable)"))
    }

    @Test fun everyHostFeatureFamilyHasItsOperationAndFailureEvents() {
        val requirements = mapOf(
            "app/App.kt" to listOf("NexLog.install(base)", "stage=applicationReady", "stage=memoryPressure"),
            "data/CloneInstallSource.kt" to listOf("prepareSource", "documentStaged", "apkValidated", "bundleValidated"),
            "data/CloneInstallCoordinator.kt" to listOf("checkDuplicate", "readBackConfirmed", "generation"),
            "data/CloneAppActions.kt" to listOf("uninstall", "stopApp", "clearAppData", "generation"),
            "data/AppsRepository.kt" to listOf("legacyInstall", "legacyUninstall", "legacyClearAppData", "launchApp", "reorderApps", "operation.fail"),
            "data/UsersRepository.kt" to listOf("binderReconnect", "rename", "delete", "pruneEmptyUsers", "clearHostState", "generation"),
            "data/FakeLocationRepository.kt" to listOf("applyProfile", "packageConfirmed", "rollbackFailures", "operation.fail"),
            "data/FakeLocationPrefs.kt" to listOf("action=commit", "action=rollback"),
            "data/GmsRepository.kt" to listOf("NexLog.trace", "\"install\"", "\"uninstall\"", "\"resetEnvironment\"", "operation.finish"),
            "data/XpModuleRepository.kt" to listOf("loadModules", "scanHostModules", "saveModuleScope", "importHostModule", "importModuleDocument", "stopModuleTargets", "resolveModuleSettings"),
            "data/MapTileSources.kt" to listOf("action=saveTileSettings", "action=loadTileSettings"),
            "data/AppPickerOptions.kt" to listOf("action=saveOptions", "action=loadOptions"),
            "data/AppearanceRepository.kt" to listOf("NexLog.i", "NexLog.e", "action=save"),
            "view/install/ApkCloneImportViewModel.kt" to listOf("action=confirmNewUser", "action=skipDuplicate", "action=finishApkBatch", "action=itemFailed"),
            "view/base/NexBoxImportScreen.kt" to listOf("importBatch", "operation.finish", "operation.fail"),
            "view/gallery/NexBoxGalleryPreviewActivity.kt" to listOf("action=previewImage", "action=playVideo", "setOnErrorListener"),
            "view/gallery/GalleryPreviewViewModel.kt" to listOf("loadEntry", "deleteEntry", "action=export", "operation.fail"),
            "data/SharedMediaRepository.kt" to listOf("importBatch", "operation.step(\"item\"", "exportMedia", "\"published\"", "\"rollback\"", "operation.fail"),
            "view/gallery/GalleryScreen.kt" to listOf("\"openSystemPicker\"", "action=systemPickerResult", "\"openPreview\"", "action=thumbnail", "operation.fail"),
            "view/gallery/NexBoxGalleryImportActivity.kt" to listOf("receiveSharedMedia", "action=openGalleryFromImport", "operation.fail"),
            "view/gallery/GalleryViewModel.kt" to listOf("\"load\"", "deleteBatch", "importBatch", "operation.fail"),
            "view/main/NexBoxLoader.kt" to listOf("GuestLifecycle", "stage=beforeOnCreate", "stage=afterOnCreate", "action=requestStorage"),
            "view/spoof/DeviceSpoofingScreen.kt" to listOf("rejected=invalid_profile", "rejected=stale_generation", "action=randomizeAll", "action=saveEditor", "action=resetEditor"),
            "app/AppFreezeManager.kt" to listOf("action=saveRule", "stage=scheduled", "action=clearFreezeRules"),
            "util/ShortcutUtil.kt" to listOf("requestPin", "launcherRequestAccepted", "unsupported=true", "NexLog.w"),
            "util/AppListPermission.kt" to listOf("action=enumerateApps", "action=requestHostAppList", "action=openSettings"),
            "ui/NexBoxApp.kt" to listOf("NexLog.i(\"Navigation\""),
            "util/HostLifecycleLogging.kt" to listOf("created", "resumed", "destroyed")
        )
        val missing = requirements.flatMap { (file, events) ->
            val code = source("app/src/main/java/com/nexbox/app/$file")
            events.filterNot(code::contains).map { "$file: $it" }
        }
        assertTrue("Feature diagnostic events removed: $missing", missing.isEmpty())
    }

    @Test fun loggerProviderAndBackupRulesKeepDiagnosticsPrivate() {
        val manifest = source("app/src/main/AndroidManifest.xml")
        val provider = Regex("<provider[\\s\\S]*?DiagnosticLogProvider[\\s\\S]*?/>").find(manifest)?.value
        assertNotNull(provider); assertTrue(provider!!.contains("android:exported=\"false\""))
        for (file in listOf("log_backup_rules.xml", "log_data_extraction_rules.xml")) {
            val rules = source("app/src/main/res/xml/$file")
            assertTrue(rules.contains("path=\"diagnostics/\""))
            assertTrue(rules.contains("path=\"crash_logs/\""))
        }
    }

    @Test fun configurationDetailsAreLoggedWithoutExtraGmsCalls() {
        val gms = source("app/src/main/java/com/nexbox/app/data/GmsRepository.kt")
        assertFalse(Regex("operation\\.finish\\([^\\n]*(?:isInstallGms|hasGmsTraces)").containsMatchIn(gms))
        assertTrue(gms.contains("action=readState"))
        val profile = source("Bcore/src/main/java/com/nexbox/core/fake/device/DeviceSpoofManager.java")
        listOf("action=writeProfile", "generation=", "action=saveGlobalEsim", "simEnabled=", "simCards=").forEach { assertTrue(it, profile.contains(it)) }
        val modules = source("Bcore/src/main/java/com/nexbox/core/core/system/xposed/BXposedManagerService.java")
        assertTrue(modules.contains("action=moduleLoad"))
        assertTrue(modules.contains("else Slog.e(TAG, diagnostic)"))
    }
}
