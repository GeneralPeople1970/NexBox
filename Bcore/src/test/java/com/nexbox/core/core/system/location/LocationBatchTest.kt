package com.nexbox.core.core.system.location

import com.nexbox.core.entity.location.BLocation
import com.nexbox.core.entity.location.BLocationConfig
import com.nexbox.core.entity.location.BLocationState
import com.nexbox.core.fake.frameworks.BLocationManager
import org.junit.Assert.*
import org.junit.Test

class LocationBatchTest {
    @Test fun multiplePackagesAreConfirmedAfterOnePersistence() {
        val configs = linkedMapOf<String, BLocationConfig>()
        val targets = linkedMapOf("first" to true, "second" to true)
        var saves = 0
        val result = LocationBatch.apply(configs, targets,
            listOf(own("first", 10.0), own("second", 20.0))) { saves++; true }

        assertEquals(1, saves)
        assertEquals(listOf("first", "second"), result.map { it.packageName })
        assertEquals(10.0, configs.getValue("first").location.latitude, 0.0)
        assertEquals(20.0, configs.getValue("second").location.latitude, 0.0)
    }

    @Test fun equalStatesDoNotRewriteTheFileOrReplaceLocations() {
        val original = BLocation(10.0, 11.0)
        val config = BLocationConfig().apply { pattern = BLocationManager.OWN_MODE; location = original }
        val configs = linkedMapOf("first" to config)
        val result = LocationBatch.apply(configs, mapOf("first" to true), listOf(own("first", 10.0))) {
            fail("A no-op batch must not persist")
            false
        }
        assertSame(original, result.single().location)
        assertSame(config, configs["first"])
    }

    @Test fun failedPersistenceRestoresExistingFieldsAndRemovesNewEntries() {
        val original = BLocation(1.0, 2.0)
        val config = BLocationConfig().apply { pattern = BLocationManager.OWN_MODE; location = original }
        val configs = linkedMapOf("first" to config)
        val failure = runCatching {
            LocationBatch.apply(configs, mapOf("first" to true, "second" to true),
                listOf(own("first", 10.0), own("second", 20.0))) { false }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(setOf("first"), configs.keys)
        assertSame(original, config.location)
        assertEquals(BLocationManager.OWN_MODE, config.pattern)
    }

    @Test fun invalidLaterTargetCannotPartiallyApplyEarlierTargets() {
        val configs = linkedMapOf<String, BLocationConfig>()
        var saves = 0
        val failure = runCatching {
            LocationBatch.apply(configs, mapOf("first" to true, "module" to false),
                listOf(own("first", 10.0), own("module", 20.0))) { saves++; true }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(configs.isEmpty())
        assertEquals(0, saves)
    }

    @Test fun snapshotIncludesEligibilityWithoutCreatingSavedRecords() {
        val configs = linkedMapOf<String, BLocationConfig>()
        val states = LocationBatch.snapshot(configs, linkedMapOf("app" to true, "module" to false), null)
        assertTrue(configs.isEmpty())
        assertTrue(states[0].eligible)
        assertFalse(states[1].eligible)
        assertTrue(states.all { it.pattern == BLocationManager.CLOSE_MODE && it.location == null })
    }

    @Test fun anUnconfirmedLegacySaveCannotTurnANoOpIntoAFakePersistenceReceipt() {
        val configs = linkedMapOf("first" to BLocationConfig().apply {
            pattern = BLocationManager.OWN_MODE
            location = BLocation(10.0, 11.0)
        })
        var saves = 0
        LocationBatch.apply(configs, mapOf("first" to true), listOf(own("first", 10.0)), true) { saves++; true }
        assertEquals(1, saves)
    }

    @Test fun nonCoordinateLocationFieldsStillParticipateInANoOpComparison() {
        val pointWithSpeed = BLocation(10.0, 11.0)
        BLocation::class.java.getDeclaredField("mSpeed").apply { isAccessible = true }.setFloat(pointWithSpeed, 3.0f)
        val configs = linkedMapOf("first" to BLocationConfig().apply {
            pattern = BLocationManager.OWN_MODE
            location = pointWithSpeed
        })
        var saves = 0
        LocationBatch.apply(configs, mapOf("first" to true), listOf(own("first", 10.0))) { saves++; true }
        assertEquals(1, saves)
    }

    private fun own(name: String, latitude: Double) =
        BLocationState(name, BLocationManager.OWN_MODE, BLocation(latitude, latitude + 1.0), true)
}
