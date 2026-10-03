package com.nexbox.app.view.install

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.CloneInstallReceipt
import com.nexbox.app.data.CloneInstallSource
import com.nexbox.app.data.CloneTarget
import java.io.File
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Fake packages and user identities only: never calls Bcore or creates/deletes a sandbox user. */
@RunWith(AndroidJUnit4::class)
class ApkCloneImportViewModelTest {
    private val original = CloneTarget(7, 107L)

    @Test fun noSelectionUsesTheStorageAwareDefaultWithoutChangingAnExplicitTarget() {
        val operations = FakeOperations().apply { defaultTargetId = 1 }
        withModel(operations) { model, _ ->
            assertTrue(model.start(listOf("fixture.first", "fixture.next"), null))
            assertEquals(listOf(1), operations.capturedIds)
            assertEquals(listOf("fixture.first" to CloneTarget(1, 0L),
                "fixture.next" to CloneTarget(1, 1000L)), operations.installs)
            assertTrue(model.state.value.completed)
        }
        val selected = FakeOperations().apply { defaultTargetId = 1 }
        withModel(selected) { model, _ ->
            model.start(listOf("fixture.explicit"), original)
            assertTrue(selected.capturedIds.isEmpty())
            assertEquals(listOf("fixture.explicit" to original), selected.installs)
        }
    }

    @Test fun cancellingDuplicateClosesDocumentAndLeavesTheUserUnchanged() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
            stageDocuments = true
        }
        withModel(operations) { model, _ ->
            assertTrue(model.start(listOf("fixture.duplicate"), original))
            assertEquals("fixture.duplicate", model.state.value.pendingPackageName)
            assertTrue(operations.stagedFiles.single().exists())
            assertTrue(operations.installs.isEmpty())

            model.skipDuplicate()

            assertEquals(0, operations.newUserInstallCalls)
            assertTrue(operations.selectedTargets.isEmpty())
            assertFalse(operations.stagedFiles.single().exists())
            assertEquals(setOf("fixture.duplicate"), operations.installed[original])
            assertEquals(1, model.state.value.skipped)
            assertEquals(0, model.state.value.successful)
            assertTrue(model.state.value.completed)
        }
    }

    @Test fun confirmingDuplicateMovesOnlyFollowingItemsToTheNewGeneration() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
        }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.first", "fixture.duplicate", "fixture.last"), original)
            assertEquals(listOf("fixture.first" to original), operations.installs)
            assertEquals(1, model.state.value.processed)

            model.confirmNewUser()

            assertEquals(1, operations.newUserInstallCalls)
            assertEquals(listOf("fixture.first" to original, "fixture.last" to operations.newTarget),
                operations.installs)
            assertEquals(operations.newTarget, model.state.value.target)
            assertEquals(operations.newTarget, operations.selectedTargets.last())
            assertEquals(3, model.state.value.successful)
            assertTrue(model.state.value.completed)
            assertFalse(operations.installed[original].orEmpty().contains("fixture.last"))
        }
    }

    @Test fun skippingDuplicateContinuesTheBatchInItsOriginalUser() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
        }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.duplicate", "fixture.next"), original)
            model.skipDuplicate()
            assertEquals(listOf("fixture.next" to original), operations.installs)
            assertEquals(0, operations.newUserInstallCalls)
            assertEquals(1, model.state.value.skipped)
            assertEquals(1, model.state.value.successful)
            assertEquals(original, model.state.value.target)
        }
    }

    @Test fun pendingBatchSurvivesRecreationAndRejectsReplacementIntents() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
        }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.duplicate"), original)
            val otherTarget = CloneTarget(8, 208L)
            assertTrue(model.start(listOf("fixture.unrelated"), otherTarget))
            assertFalse(model.start(listOf("fixture.unrelated"), otherTarget, replace = true))
            assertEquals(listOf("fixture.duplicate"), operations.prepared)
            assertEquals(original, model.state.value.target)
            assertEquals("fixture.duplicate", model.state.value.pendingPackageName)
        }
    }

    @Test fun runningBatchRejectsReplacementBeforeAnyIoCompletes() {
        val operations = FakeOperations()
        val dispatcher = QueuedDispatcher()
        withModel(operations, dispatcher) { model, _ ->
            model.start(listOf("fixture.first"), original)
            assertTrue(model.state.value.importing)
            assertFalse(model.start(listOf("fixture.unrelated"), CloneTarget(9, 209L), replace = true))
            dispatcher.drain()
            assertEquals(listOf("fixture.first" to original), operations.installs)
            assertTrue(model.state.value.completed)
        }
    }

    @Test fun staleIdentityFailsVisiblyWithoutCapturingTheReusedUserId() {
        val operations = FakeOperations().apply { currentGeneration = CloneTarget(original.userId, 999L) }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.first", "fixture.second"), original)
            assertEquals(0, operations.captureCalls)
            assertTrue(operations.installs.isEmpty())
            assertEquals(0, operations.newUserInstallCalls)
            assertTrue(operations.selectedTargets.isEmpty())
            assertEquals(original, model.state.value.target)
            assertEquals(2, model.state.value.failures.size)
            assertTrue(model.state.value.failures.all { it.message == "Target user changed" })
            assertTrue(model.state.value.completed)
        }
    }

    @Test fun failedNewUserInstallIsReportedAndDoesNotRetargetLaterItems() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
            failNewUser = true
            stageDocuments = true
        }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.duplicate", "fixture.next"), original)
            model.confirmNewUser()
            assertEquals(listOf("fixture.next" to original), operations.installs)
            assertEquals(1, model.state.value.successful)
            assertEquals(listOf(ApkCloneImportFailure(1, R.string.install_fail)),
                model.state.value.failures)
            assertEquals(original, model.state.value.target)
            assertTrue(model.state.value.completed)
            assertTrue(operations.stagedFiles.none { it.exists() })
        }
    }

    @Test fun staleDuplicateConfirmationFailsWithoutCreatingANewUser() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
            currentGeneration = original
            stageDocuments = true
        }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.duplicate"), original)
            assertEquals("fixture.duplicate", model.state.value.pendingPackageName)
            operations.currentGeneration = CloneTarget(original.userId, original.createTime + 1)
            model.confirmNewUser()
            assertEquals(0, operations.newUserInstallCalls)
            assertTrue(operations.installs.isEmpty())
            assertTrue(operations.selectedTargets.isEmpty())
            assertEquals(listOf(ApkCloneImportFailure(1, R.string.install_fail)), model.state.value.failures)
            assertEquals(original, model.state.value.target)
            assertTrue(model.state.value.completed)
            assertTrue(operations.stagedFiles.none { it.exists() })
        }
    }

    @Test fun missingSelectionCapturesOnlyUserZeroAndExposesCaptureFailure() {
        val operations = FakeOperations().apply { failCapture = true }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.first", "fixture.second"), selectedTarget = null)
            assertEquals(listOf(0), operations.capturedIds)
            assertTrue(operations.prepared.isEmpty())
            assertTrue(operations.installs.isEmpty())
            assertEquals(2, model.state.value.failures.size)
            assertEquals(2, model.state.value.processed)
            assertTrue(model.state.value.completed)
            assertFalse(model.state.value.busy)
        }
    }

    @Test fun firstInstallIntoAnAbsentUserPinsTheReceiptGenerationForFollowingItems() {
        val operations = FakeOperations()
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.first", "fixture.second"), selectedTarget = null)
            assertEquals(listOf(0), operations.capturedIds)
            val createdTarget = CloneTarget(0, 1000L)
            assertEquals(listOf("fixture.first" to CloneTarget(0, 0L), "fixture.second" to createdTarget),
                operations.installs)
            assertEquals(createdTarget, model.state.value.target)
            assertEquals(2, model.state.value.successful)
            assertTrue(model.state.value.completed)
        }
    }

    @Test fun anUnreadableDocumentDoesNotDiscardTheOtherBatchResults() {
        val operations = FakeOperations().apply { failPreparing = "fixture.bad" }
        withModel(operations) { model, _ ->
            model.start(listOf("fixture.first", "fixture.bad", "fixture.last"), original)
            assertEquals(listOf("fixture.first" to original, "fixture.last" to original), operations.installs)
            assertEquals(listOf(ApkCloneImportFailure(2, R.string.apk_clone_source_failed)), model.state.value.failures)
            assertEquals(2, model.state.value.successful)
            assertEquals(3, model.state.value.processed)
            assertTrue(model.state.value.completed)
        }
    }

    @Test fun cancellationDuringPreparationClosesTheUnpublishedDocument() {
        val operations = FakeOperations().apply { stageDocuments = true }
        withModel(operations) { model, store ->
            operations.onPrepared = { store.clear() }
            model.start(listOf("fixture.first"), original)
            assertEquals(1, operations.stagedFiles.size)
            assertTrue(operations.stagedFiles.none { it.exists() })
            assertTrue(operations.installs.isEmpty())
            assertTrue(operations.selectedTargets.isEmpty())
        }
    }

    @Test fun destroyingAPendingBatchReleasesItsStagedDocument() {
        val operations = FakeOperations().apply {
            installed[original] = mutableSetOf("fixture.duplicate")
            stageDocuments = true
        }
        withModel(operations) { model, store ->
            model.start(listOf("fixture.duplicate"), original)
            assertTrue(operations.stagedFiles.single().exists())
            store.clear()
            assertTrue(operations.stagedFiles.none { it.exists() })
            assertTrue(operations.installs.isEmpty())
            assertEquals(0, operations.newUserInstallCalls)
        }
    }

    private fun withModel(
        operations: FakeOperations,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        block: (ApkCloneImportViewModel, ViewModelStore) -> Unit
    ) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val model = ApkCloneImportViewModel(operations, dispatcher)
            val store = ViewModelStore().apply { put("apk-import-fixture", model) }
            try { block(model, store) }
            finally {
                store.clear()
                operations.stagedFiles.forEach { it.delete() }
            }
        }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }

    private class FakeOperations : ApkCloneImportOperations {
        val newTarget = CloneTarget(12, 212L)
        val installed = mutableMapOf<CloneTarget, MutableSet<String>>()
        val prepared = mutableListOf<String>()
        val installs = mutableListOf<Pair<String, CloneTarget>>()
        val selectedTargets = mutableListOf<CloneTarget>()
        val capturedIds = mutableListOf<Int>()
        val stagedFiles = mutableListOf<File>()
        val captureCalls get() = capturedIds.size
        var newUserInstallCalls = 0
        var defaultTargetId = 0
        var currentGeneration: CloneTarget? = null
        var stageDocuments = false
        var failNewUser = false
        var failCapture = false
        var failPreparing: String? = null
        var onPrepared: (() -> Unit)? = null

        override fun captureTarget(userId: Int): CloneTarget {
            capturedIds += userId
            check(!failCapture) { "User service unavailable" }
            return CloneTarget(userId, 0L)
        }

        override fun captureDefaultTarget(): CloneTarget = captureTarget(defaultTargetId)

        override fun validateTarget(target: CloneTarget) {
            currentGeneration?.let { check(it == target) { "Target user changed" } }
        }

        override fun prepare(source: String): CloneInstallSource {
            prepared += source
            check(source != failPreparing) { "Cannot read fixture APK" }
            val staged = if (stageDocuments) File.createTempFile("apk-import-fixture-", ".apk",
                InstrumentationRegistry.getInstrumentation().targetContext.cacheDir).also(stagedFiles::add)
                else null
            return CloneInstallSource(source, source, staged).also { onPrepared?.invoke() }
        }

        override fun requiresNewUser(source: CloneInstallSource, target: CloneTarget): Boolean {
            validateTarget(target)
            return source.packageName in installed[target].orEmpty()
        }

        override fun install(source: CloneInstallSource, target: CloneTarget): CloneInstallReceipt {
            val effectiveTarget = if (target.createTime == 0L) CloneTarget(target.userId, 1000L) else target
            check(installed.getOrPut(effectiveTarget) { mutableSetOf() }.add(source.packageName)) { "Overwrite refused" }
            installs += source.packageName to target
            return CloneInstallReceipt(effectiveTarget.userId, effectiveTarget.createTime, source.packageName)
        }

        override fun installInNewUser(source: CloneInstallSource): CloneInstallReceipt {
            newUserInstallCalls++
            check(!failNewUser) { "User service unavailable" }
            installed[newTarget] = mutableSetOf(source.packageName)
            return CloneInstallReceipt(newTarget.userId, newTarget.createTime, source.packageName)
        }

        override fun selectTarget(target: CloneTarget) { selectedTargets += target }
    }
}
