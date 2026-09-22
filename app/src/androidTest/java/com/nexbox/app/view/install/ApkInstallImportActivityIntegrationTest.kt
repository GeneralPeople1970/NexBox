package com.nexbox.app.view.install

import android.content.ClipData
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.CurrentUserSelection
import com.nexbox.app.data.LifecycleFixtures
import com.nexbox.app.data.UsersRepository
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment

/** Real content-URI imports, restricted to a resource-only APK and owned fixture generations. */
@RunWith(AndroidJUnit4::class)
class ApkInstallImportActivityIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun cancellingKeepsTheExistingCopyAndConfirmingCreatesAnIndependentClone() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousSelection = CurrentUserSelection.target.value ?: CloneInstallCoordinator.captureTarget(0)
        LifecycleFixtures().use { fixture ->
            try {
                val original = fixture.create(fixture.ids[0])
                val originalTarget = CloneTarget(original.id, original.createTime)
                val originalData = BEnvironment.getDataDir(fixture.packageName, original.id)
                assertTrue("The fixture must have real installed app data", originalData.isDirectory)
                val marker = File.createTempFile("external-apk-original-", ".marker", originalData)
                    .apply { writeText("original copy") }
                val usersBefore = userGenerations()
                val packagesBefore = installedCopies(original.id)
                assertEquals(setOf(fixture.packageName), packagesBefore.map { it.packageName }.toSet())

                // Reuse the provider's existing narrow whitelist, never expose the whole cache.
                val sharedDirectory = File(context.cacheDir, "shared_logs")
                check(sharedDirectory.isDirectory || sharedDirectory.mkdirs())
                val sharedApk = File.createTempFile("external-clone-fixture-", ".apk", sharedDirectory)
                try {
                    fixture.apk.inputStream().use { input ->
                        sharedApk.outputStream().use { input.copyTo(it) }
                    }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sharedApk)
                    assertEquals("content", uri.scheme)
                    val intent = Intent(context, ApkInstallImportActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        clipData = ClipData.newRawUri("Lifecycle fixture APK", uri)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    CurrentUserSelection.select(originalTarget)

                    ActivityScenario.launch<ApkInstallImportActivity>(Intent(intent)).use { scenario ->
                        val model = importModel(scenario)
                        awaitDuplicate(model, fixture.packageName, originalTarget)
                        assertEquals(usersBefore, userGenerations())
                        assertEquals(packagesBefore, installedCopies(original.id))
                        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
                        compose.waitUntil(30_000) { model.state.value.completed }
                        assertEquals(ApkCloneImportState(total = 1, processed = 1, skipped = 1,
                            target = originalTarget, completed = true), model.state.value)
                        assertEquals(originalTarget, CurrentUserSelection.target.value)
                        assertEquals(usersBefore, userGenerations())
                        assertEquals(packagesBefore, installedCopies(original.id))
                        assertEquals("original copy", marker.readText())
                    }

                    // Reopen through the exported Activity, not through a fake ViewModel callback.
                    ActivityScenario.launch<ApkInstallImportActivity>(Intent(intent)).use { scenario ->
                        val model = importModel(scenario)
                        try {
                            awaitDuplicate(model, fixture.packageName, originalTarget)
                            val expectedNewId = UsersRepository.nextId()
                            compose.onNodeWithText(context.getString(R.string.clone_create)).performClick()
                            compose.waitUntil(30_000) { model.state.value.completed }
                            val completed = model.state.value
                            assertEquals("The real import must succeed: $completed", 1, completed.successful)
                            val createdTarget = requireNotNull(completed.target)
                            // Register the successful generation before any further assertion can fail.
                            val created = fixture.adoptCreated(createdTarget)
                            assertEquals(createdTarget, CurrentUserSelection.target.value)
                            assertEquals(expectedNewId, created.id)
                            assertFalse("Never claim a pre-existing user", created.id in usersBefore)
                            assertEquals(ApkCloneImportState(total = 1, processed = 1, successful = 1,
                                target = createdTarget, completed = true), completed)
                            assertEquals(usersBefore + (created.id to created.createTime), userGenerations())
                            assertEquals(setOf(fixture.packageName), installedCopies(original.id).map { it.packageName }.toSet())
                            assertEquals(setOf(fixture.packageName), installedCopies(created.id).map { it.packageName }.toSet())
                            assertEquals("original copy", marker.readText())
                            val createdData = BEnvironment.getDataDir(fixture.packageName, created.id)
                            assertTrue(createdData.isDirectory)
                            assertNotEquals(originalData.canonicalPath, createdData.canonicalPath)
                            assertFalse("A new clone must not inherit existing app data", File(createdData, marker.name).exists())
                            compose.onNodeWithText(context.getString(R.string.apk_clone_import_complete)).assertIsDisplayed()
                        } finally {
                            // Also capture a receipt if a later UI assertion failed; never infer ownership
                            // just from the numeric difference between global user lists.
                            val state = model.state.value
                            if (state.successful > 0) {
                                state.target?.takeIf { it != originalTarget }?.let { fixture.adoptCreated(it) }
                            }
                        }
                    }
                } finally {
                    // Other shared logs/APKs may belong to the user; delete only our exact file.
                    sharedApk.delete()
                }
            } finally {
                CurrentUserSelection.select(previousSelection)
            }
        }
    }

    private fun importModel(scenario: ActivityScenario<ApkInstallImportActivity>): ApkCloneImportViewModel {
        lateinit var model: ApkCloneImportViewModel
        scenario.onActivity { model = ViewModelProvider(it)[ApkCloneImportViewModel::class.java] }
        return model
    }

    private fun awaitDuplicate(model: ApkCloneImportViewModel, packageName: String, target: CloneTarget) {
        compose.waitUntil(30_000) {
            model.state.value.let { it.pendingPackageName != null || it.completed }
        }
        assertEquals(ApkCloneImportState(total = 1, target = target, pendingPackageName = packageName), model.state.value)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.onNodeWithText(context.getString(R.string.apk_clone_import_duplicate_message, packageName,
            context.getString(R.string.user_prefix, target.userId))).assertIsDisplayed()
    }

    private fun userGenerations(): Map<Int, Long> = UsersRepository.users().associate { it.id to it.createTime }

    private fun installedCopies(userId: Int): List<InstalledCopy> = checkNotNull(
        checkNotNull(BlackBoxCore.getBPackageManager().service).getInstalledPackages(0, userId)
    ).map { InstalledCopy(it.packageName, it.firstInstallTime, it.lastUpdateTime,
        it.applicationInfo?.dataDir, it.applicationInfo?.sourceDir) }.sortedBy { it.packageName }

    private data class InstalledCopy(
        val packageName: String,
        val firstInstallTime: Long,
        val lastUpdateTime: Long,
        val dataDirectory: String?,
        val sourcePath: String?
    )
}
