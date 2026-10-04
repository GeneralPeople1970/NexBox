package com.nexbox.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.core.fake.frameworks.BLocationManager
import com.nexbox.core.entity.location.BLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** No Binder/guest mutations: the runtime boundary is represented by a checked in-memory backend. */
@RunWith(AndroidJUnit4::class)
class FakeLocationAppRepositoryTest {
    @Test fun appSaveWritesOnlyItsPackageAndKeepsTheGroupPoint() {
        val fixture = Fixture()
        fixture.enableGroup()
        fixture.backend.writes.clear()

        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertEquals(listOf(FIRST), fixture.backend.writes)
        assertEquals(GROUP_POINT, fixture.store.read(USER, GENERATION).point)
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, SECOND))
        assertEquals(setOf(FIRST), fixture.repository.loadScope(USER).independentPackages)
        val restored = FakeLocationRepository(fixture.backend, fixture.store)
            .loadAppLocation(USER, FIRST, GENERATION)
        assertTrue(restored.independent)
        assertEquals(22.3 to 114.2, restored.point)
    }

    @Test fun changingOrDisablingTheGroupPreservesIndependentApps() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertEquals(2, fixture.repository.applyGlobalLocation(USER, 31.2, 121.5, GENERATION))
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(own(FakeLocationPoint(31.2, 121.5)), fixture.backend.read(USER, SECOND))
        assertTrue(fixture.repository.clearGlobalLocation(USER, GENERATION))
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, SECOND).pattern)
    }

    @Test fun disablingAnIndependentAppClosesItsScopeAndPreservesItsPoint() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        assertTrue(fixture.repository.clearAppLocation(USER, FIRST, GENERATION))

        assertEquals(1, fixture.repository.applyGlobalLocation(USER, 31.2, 121.5, GENERATION))

        val app = fixture.repository.loadAppLocation(USER, FIRST, GENERATION)
        assertTrue(app.independent)
        assertTrue(app.enabled)
        assertFalse(app.selected)
        assertEquals(22.3 to 114.2, app.point)
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, FIRST).pattern)
        assertEquals(BLocationManager.OWN_MODE, fixture.backend.read(USER, SECOND).pattern)
        assertTrue(fixture.repository.saveScope(USER, GENERATION, setOf(FIRST, SECOND)))
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
    }

    @Test fun scopeSelectionGatesApplicationWithoutDiscardingTheAppOverride() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.saveScope(USER, GENERATION, setOf(SECOND)))

        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        val excluded = fixture.repository.loadAppLocation(USER, FIRST, GENERATION)
        assertFalse(excluded.selected)
        assertTrue(excluded.enabled)
        assertTrue(excluded.independent)
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, FIRST).pattern)
        assertEquals(setOf(SECOND), fixture.store.read(USER, GENERATION).scopePackages)

        assertTrue(fixture.repository.saveScope(USER, GENERATION, setOf(FIRST, SECOND)))
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, SECOND))
    }

    @Test fun reselectingALegacyDisabledOverrideReusesItsSavedPoint() {
        val fixture = Fixture()
        fixture.enableGroup()
        val saved = fixture.store.read(USER, GENERATION)
        assertTrue(fixture.store.save(USER, GENERATION, saved.copy(
            appLocations = mapOf(FIRST to SavedAppFakeLocation(false, APP_POINT)))))
        assertTrue(fixture.repository.clearAppLocation(USER, FIRST, GENERATION))

        assertTrue(fixture.repository.saveScope(USER, GENERATION, setOf(FIRST, SECOND)))

        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, SECOND))
        assertTrue(fixture.repository.loadAppLocation(USER, FIRST, GENERATION).enabled)
    }

    @Test fun restoringGroupInheritanceRemovesOnlyTheRequestedOverride() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        assertTrue(fixture.repository.clearAppLocation(USER, SECOND, GENERATION))
        fixture.backend.writes.clear()

        assertTrue(fixture.repository.resetAppLocation(USER, FIRST, GENERATION))

        assertEquals(listOf(FIRST), fixture.backend.writes)
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, SECOND).pattern)
        assertTrue(fixture.store.read(USER, GENERATION).appLocations.isEmpty())
        assertEquals(setOf(FIRST), fixture.store.read(USER, GENERATION).scopePackages)
        assertFalse(fixture.repository.loadAppLocation(USER, FIRST, GENERATION).independent)
    }

    @Test fun aRecycledUserIdRejectsTheOldEditorWithoutWritingEitherGeneration() {
        val fixture = Fixture()
        fixture.enableGroup()
        val original = fixture.store.read(USER, GENERATION)
        fixture.backend.generation++
        fixture.backend.writes.clear()

        assertFalse(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertTrue(fixture.backend.writes.isEmpty())
        assertEquals(original, fixture.store.read(USER, GENERATION))
        assertEquals(SavedFakeLocation(), fixture.store.read(USER, GENERATION + 1))
    }

    @Test fun anAppRemovedWhileItsEditorIsOpenCannotSaveAnOverride() {
        val fixture = Fixture()
        fixture.enableGroup()
        val original = fixture.store.read(USER, GENERATION)
        fixture.backend.packages.remove(FIRST)
        fixture.backend.writes.clear()

        assertFalse(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertTrue(fixture.backend.writes.isEmpty())
        assertEquals(original, fixture.store.read(USER, GENERATION))
    }

    @Test fun aFailureAfterTheRuntimeWriteRestoresThePreviousPackageAndPreferences() {
        val fixture = Fixture()
        fixture.enableGroup()
        val original = fixture.store.read(USER, GENERATION)
        fixture.backend.failNextWriteAfterMutation = true

        assertFalse(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, SECOND))
        assertEquals(original, fixture.store.read(USER, GENERATION))
    }

    @Test fun aFailedPreferenceCommitRollsBackTheAppliedRuntimeLocation() {
        val fixture = Fixture()
        fixture.enableGroup()
        val original = fixture.store.read(USER, GENERATION)
        fixture.store.failNextSaveAfterMutation = true

        assertFalse(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))

        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(original, fixture.store.read(USER, GENERATION))
    }

    @Test fun preferencesPersistOverridesByPackageAndUserGeneration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "location-app-test-${UUID.randomUUID()}"
        val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val saved = SavedFakeLocation(enabled = true, point = GROUP_POINT,
                scopePackages = setOf(FIRST, SECOND), appLocations = mapOf(
                    FIRST to SavedAppFakeLocation(true, APP_POINT),
                    SECOND to SavedAppFakeLocation(false, GROUP_POINT)))
            assertTrue(FakeLocationPreferenceStore(preferences).save(USER, GENERATION, saved))

            val restored = FakeLocationPreferenceStore(preferences)
            assertEquals(saved, restored.read(USER, GENERATION))
            assertEquals(SavedFakeLocation(), restored.read(USER, GENERATION + 1))
            assertEquals(SavedFakeLocation(), restored.read(USER + 1, GENERATION))
            assertTrue(restored.save(USER, GENERATION + 1, saved.copy(appLocations = emptyMap())))
            assertTrue(restored.clearUser(USER, GENERATION))
            assertEquals(SavedFakeLocation(), restored.read(USER, GENERATION))
            assertEquals(saved.copy(appLocations = emptyMap()), restored.read(USER, GENERATION + 1))
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun savingAGroupDraftKeepsTheGroupDisabledAndRetainsIndependentLocations() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        assertTrue(fixture.repository.clearGlobalLocation(USER, GENERATION))

        assertTrue(fixture.repository.saveGlobalPoint(USER, GENERATION, 31.2, 121.5))

        val saved = fixture.store.read(USER, GENERATION)
        assertFalse(saved.enabled)
        assertEquals(FakeLocationPoint(31.2, 121.5), saved.point)
        assertEquals(own(APP_POINT), fixture.backend.read(USER, FIRST))
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, SECOND).pattern)
    }

    @Test fun savingAnAppDraftKeepsDisabledAndExcludedAppStates() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.clearGlobalLocation(USER, GENERATION))
        assertTrue(fixture.repository.applyAppLocation(USER, SECOND, GENERATION, 39.9, 116.4))
        assertTrue(fixture.repository.saveScope(USER, GENERATION, setOf(FIRST)))

        assertTrue(fixture.repository.saveAppPoint(USER, FIRST, GENERATION, 22.3, 114.2))
        assertTrue(fixture.repository.saveAppPoint(USER, SECOND, GENERATION, 31.2, 121.5))

        val disabled = fixture.repository.loadAppLocation(USER, FIRST, GENERATION)
        val excluded = fixture.repository.loadAppLocation(USER, SECOND, GENERATION)
        assertFalse(disabled.enabled)
        assertTrue(disabled.selected)
        assertEquals(22.3 to 114.2, disabled.point)
        assertTrue(excluded.enabled)
        assertFalse(excluded.selected)
        assertEquals(31.2 to 121.5, excluded.point)
        assertEquals(GROUP_POINT, fixture.store.read(USER, GENERATION).point)
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, FIRST).pattern)
        assertEquals(BLocationManager.CLOSE_MODE, fixture.backend.read(USER, SECOND).pattern)
    }

    @Test fun rockerUsesOneMetadataFreeSnapshotAndOneBatchWithoutStoppingTargets() {
        val fixture = Fixture()
        fixture.enableGroup()
        fixture.backend.snapshotReads = 0
        fixture.backend.batchWrites = 0
        fixture.backend.stopped.clear()

        assertTrue(fixture.repository.moveRocker(USER, GENERATION, FIRST, 90f, 2f))

        assertEquals(1, fixture.backend.snapshotReads)
        assertEquals(1, fixture.backend.batchWrites)
        assertEquals(0, fixture.backend.scopeLoads)
        assertTrue(fixture.backend.stopped.isEmpty())
        assertEquals(fixture.backend.read(USER, FIRST), fixture.backend.read(USER, SECOND))
        assertFalse(fixture.store.read(USER, GENERATION).point == GROUP_POINT)
    }

    @Test fun independentRockerMotionPreservesGroupAndOtherApplications() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        fixture.backend.writes.clear()
        fixture.backend.stopped.clear()

        assertTrue(fixture.repository.moveRocker(USER, GENERATION, FIRST, 180f, 2f))

        assertEquals(listOf(FIRST), fixture.backend.writes)
        assertEquals(GROUP_POINT, fixture.store.read(USER, GENERATION).point)
        assertEquals(own(GROUP_POINT), fixture.backend.read(USER, SECOND))
        assertTrue(fixture.backend.stopped.isEmpty())
    }

    @Test fun changingGroupPositionStopsOnlyTheInheritedTarget() {
        val fixture = Fixture()
        fixture.enableGroup()
        assertTrue(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, 22.3, 114.2))
        fixture.backend.stopped.clear()

        assertEquals(2, fixture.repository.applyGlobalLocation(USER, 31.2, 121.5, GENERATION))

        assertEquals(listOf(SECOND), fixture.backend.stopped)
    }

    @Test fun aSameCoordinateEditDoesNotResetRawFieldsEvenWhenPreferencesFail() {
        val fixture = Fixture()
        fixture.enableGroup()
        val original = BLocation.createValue(GROUP_POINT.latitude, GROUP_POINT.longitude, 321.6, 4.5f, 123.4f, 8.9f)
        fixture.backend.rawLocations[FIRST] = original
        fixture.backend.writes.clear()
        fixture.store.failNextSaveAfterMutation = true

        assertFalse(fixture.repository.applyAppLocation(USER, FIRST, GENERATION, GROUP_POINT.latitude, GROUP_POINT.longitude))

        assertTrue(fixture.backend.writes.isEmpty())
        assertTrue(original.sameValueAs(fixture.backend.rawLocations[FIRST]))
        assertTrue(fixture.store.read(USER, GENERATION).appLocations.isEmpty())
    }

    private class Fixture {
        val backend = MemoryBackend()
        val store = MemoryStore()
        val repository = FakeLocationRepository(backend, store)
        fun enableGroup() {
            assertEquals(2, repository.applyGlobalLocation(USER, 39.9, 116.4, GENERATION))
        }
    }

    private class MemoryStore : FakeLocationStateStore {
        private val states = mutableMapOf<Pair<Int, Long>, SavedFakeLocation>()
        var failNextSaveAfterMutation = false
        override fun read(userId: Int, createTime: Long) = states[userId to createTime] ?: SavedFakeLocation()
        override fun save(userId: Int, createTime: Long, state: SavedFakeLocation): Boolean {
            states[userId to createTime] = state
            if (failNextSaveAfterMutation) {
                failNextSaveAfterMutation = false
                return false
            }
            return true
        }
    }

    private class MemoryBackend : FakeLocationBackend {
        var generation = GENERATION
        val packages = linkedSetOf(FIRST, SECOND)
        val writes = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        var snapshotReads = 0
        var batchWrites = 0
        var scopeLoads = 0
        private val states = mutableMapOf<String, PackageFakeLocation>()
        val rawLocations = mutableMapOf<String, BLocation?>()
        var failNextWriteAfterMutation = false
        override fun userIdentity(userId: Int): Long = generation
        override fun checkAvailable() = Unit
        override fun installedPackages(userId: Int): List<String> = packages.toList()
        override fun scopeApps(userId: Int): List<ScopeApp> {
            scopeLoads++
            return super.scopeApps(userId)
        }
        override fun snapshot(userId: Int, createTime: Long): FakeLocationRuntimeSnapshot {
            snapshotReads++
            check(createTime == generation)
            return FakeLocationRuntimeSnapshot(packages.associateWith { read(userId, it) }, packages.toSet())
        }
        override fun writeBatch(userId: Int, createTime: Long, states: Map<String, PackageFakeLocation>): Map<String, PackageFakeLocation> {
            batchWrites++
            check(createTime == generation)
            for ((pkg, state) in states) {
                val requested = state.point?.let { BLocation(it.latitude, it.longitude) }
                val raw = rawLocations[pkg]
                if (read(userId, pkg) != state || !(raw === requested || raw?.sameValueAs(requested) == true)) {
                    write(userId, createTime, pkg, state)
                }
            }
            return states.keys.associateWith { read(userId, it) }
        }
        override fun stopPackages(userId: Int, createTime: Long, packages: Set<String>) {
            check(createTime == generation)
            stopped += packages.intersect(this.packages)
        }
        override fun read(userId: Int, packageName: String): PackageFakeLocation =
            states[packageName] ?: PackageFakeLocation(BLocationManager.CLOSE_MODE, null)
        override fun write(userId: Int, createTime: Long, packageName: String, state: PackageFakeLocation) {
            check(createTime == generation)
            writes += packageName
            states[packageName] = state
            rawLocations[packageName] = state.point?.let { BLocation(it.latitude, it.longitude) }
            if (failNextWriteAfterMutation) {
                failNextWriteAfterMutation = false
                error("Simulated disconnect after applying the location")
            }
        }
    }

    companion object {
        private const val USER = 7
        private const val GENERATION = 123L
        private const val FIRST = "fixture.first"
        private const val SECOND = "fixture.second"
        private val GROUP_POINT = FakeLocationPoint(39.9, 116.4)
        private val APP_POINT = FakeLocationPoint(22.3, 114.2)
        private fun own(point: FakeLocationPoint) = PackageFakeLocation(BLocationManager.OWN_MODE, point)
    }
}
