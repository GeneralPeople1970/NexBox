package com.nexbox.app.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HostAppListGrantPropagationTest {
    private val denied = HostAppListAccess(AppListPermissionState.GRANTED, MiuiAppListPermission.DENIED)
    private val granted = HostAppListAccess(AppListPermissionState.DENIED, MiuiAppListPermission.GRANTED)

    @Test fun aKnownGrantDoesNotWaitOrInheritTheUnrelatedManifestPermissionBit() = runBlocking {
        var reads = 0
        val result = awaitHostAppListAccess(read = { reads++; granted }, pause = { error("must not wait") })
        assertEquals(1, reads)
        assertTrue(result.canEnumerate)
        assertEquals(AppListPermissionState.GRANTED, result.state)
    }

    @Test fun delayedVendorGrantIsReReadWithoutAnotherPromptOrManualRefresh() = runBlocking {
        var reads = 0
        val waits = mutableListOf<Long>()
        val result = awaitHostAppListAccess(
            read = { if (++reads < 4) denied else granted }, pause = { waits += it })
        assertEquals(granted, result)
        assertEquals(listOf(80L, 160L, 320L), waits)
    }

    @Test fun denialIsFiniteAndNeverConvertedToAnOptimisticGrant() = runBlocking {
        var reads = 0
        val waits = mutableListOf<Long>()
        val result = awaitHostAppListAccess(read = { reads++; denied }, pause = { waits += it })
        assertFalse(result.canEnumerate)
        assertEquals(6, reads)
        assertEquals(2200L, waits.sum())
    }

    @Test fun leavingTheScreenCancelsThePendingReRead() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        var reads = 0
        try {
            awaitHostAppListAccess(read = { reads++; denied }, pause = { throw cancellation })
            error("cancellation must escape")
        } catch (error: CancellationException) {
            assertSame(cancellation, error)
        }
        assertEquals(1, reads)
    }
}
