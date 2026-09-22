package com.nexbox.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryManagerTest {
    private fun pressure(
        low: Boolean = false,
        availableMb: Long = 512,
        thresholdMb: Long = 128,
        heapUsedMb: Long = 64,
        heapMaxMb: Long = 256
    ) = MemoryPressureSnapshot(low, availableMb * MIB, thresholdMb * MIB,
        heapUsedMb * MIB, heapMaxMb * MIB)

    @Test
    fun reclaimableSystemPageCacheDoesNotSuppressIcons() {
        // Even on an 8 GiB phone, 512 MiB available is not low memory at this threshold.
        val memory = pressure(availableMb = 512, thresholdMb = 128)
        assertFalse(memory.skipIconLoading)
        assertFalse(memory.critical)
    }

    @Test
    fun platformLowMemorySignalTakesPrecedence() {
        val memory = pressure(low = true, availableMb = 1024)
        assertTrue(memory.skipIconLoading)
        assertTrue(memory.critical)
    }

    @Test
    fun reachingThePlatformThresholdDefersDecodeAndRequestsRecovery() {
        for (available in listOf(128L, 64L, 0L)) {
            val memory = pressure(availableMb = available)
            assertTrue(memory.skipIconLoading)
            assertTrue(memory.critical)
        }
    }

    @Test
    fun unavailableSystemMetricsDoNotInventPressure() {
        val memory = pressure(availableMb = 0, thresholdMb = 0)
        assertFalse(memory.skipIconLoading)
        assertFalse(memory.critical)
    }

    @Test
    fun iconDecodingAndCriticalHeapPressureHaveSeparateBoundaries() {
        assertFalse(pressure(heapUsedMb = 84, heapMaxMb = 100).skipIconLoading)
        assertTrue(pressure(heapUsedMb = 85, heapMaxMb = 100).skipIconLoading)
        assertFalse(pressure(heapUsedMb = 91, heapMaxMb = 100).critical)
        assertTrue(pressure(heapUsedMb = 92, heapMaxMb = 100).critical)
    }

    @Test
    fun invalidOrUnboundedHeapMetricsDoNotCauseDivisionErrors() {
        assertFalse(pressure(heapMaxMb = 0).skipIconLoading)
        assertFalse(pressure(heapMaxMb = -1).critical)
        assertFalse(pressure(heapUsedMb = -1).skipIconLoading)
    }

    private companion object { const val MIB = 1024L * 1024L }
}
