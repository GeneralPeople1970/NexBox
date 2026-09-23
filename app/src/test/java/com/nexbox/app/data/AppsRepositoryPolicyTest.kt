package com.nexbox.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsRepositoryPolicyTest {
    @Test
    fun invalidationWinsOverAnInFlightScanIncludingItsFinalPublication() {
        val version = HostPreviewVersion()
        assertFalse(version.isLoaded)
        val stale = version.current
        version.invalidate()
        version.markLoaded(stale)
        assertFalse(version.isLoaded)
        version.markLoaded(version.current)
        assertTrue(version.isLoaded)
        version.invalidate()
        assertFalse(version.isLoaded)
    }

    private data class Entry(val packageName: String?, val icon: String? = null)

    @Test
    fun nullAndMalformedEntriesCannotDiscardOtherApplications() {
        val valid = Entry("com.example.valid")
        val later = Entry("com.example.later")
        val entries = listOf(null, Entry(null), Entry(""), valid, Entry("  "), null, later)

        assertEquals(listOf(valid, later), validPackageEntries(entries) { it.packageName })
    }

    @Test
    fun deferredIconsAreRetriedWithoutReloadingAlreadyCachedIcons() {
        val entries = mutableListOf(Entry("cached", "existing"), Entry("deferred"))
        var underPressure = true
        var attempts = 0
        fun refresh() = retryMissingEntries(entries, canRetry = { !underPressure },
            isMissing = { it.icon == null }, retry = { attempts++; it.copy(icon = "decoded") })

        refresh()
        assertEquals(0, attempts)
        underPressure = false
        refresh()
        refresh()

        assertEquals(1, attempts)
        assertEquals(listOf(Entry("cached", "existing"), Entry("deferred", "decoded")), entries)
    }

    @Test
    fun aFailedIconAttemptRemainsRetryableOnTheNextLoad() {
        val entries = mutableListOf(Entry("com.example.app"))
        retryMissingEntries(entries, { true }, { it.icon == null }, { it })
        retryMissingEntries(entries, { true }, { it.icon == null }, { it.copy(icon = "recovered") })
        assertEquals("recovered", entries.single().icon)
    }

    @Test
    fun successCallbackRunsOnlyAfterCleanupAndTargetVerification() {
        val events = mutableListOf<String>()
        val confirmed = completeInstallAfterScan(true,
            scanUsers = { events += "scan" },
            confirmTarget = { events += "verify"; true },
            onSuccess = { events += "success" })

        assertTrue(confirmed)
        assertEquals(listOf("scan", "verify", "success"), events)
    }

    @Test
    fun profileRemovedDuringCleanupCannotProduceASuccessCallback() {
        var targetExists = true
        var notified = false
        val confirmed = completeInstallAfterScan(true,
            scanUsers = { targetExists = false },
            confirmTarget = { targetExists },
            onSuccess = { notified = true })

        assertFalse(confirmed)
        assertFalse(notified)
    }

    @Test
    fun failedInstallationStillCleansUpButCannotBeRescuedByAnExistingPackage() {
        val events = mutableListOf<String>()
        val confirmed = completeInstallAfterScan(false,
            scanUsers = { events += "scan" },
            confirmTarget = { events += "verify"; true },
            onSuccess = { events += "success" })

        assertFalse(confirmed)
        assertEquals(listOf("scan"), events)
    }

    @Test
    fun failedCleanupOrVerificationNeverPublishesSuccess() {
        var notified = false
        assertThrows(IllegalStateException::class.java) {
            completeInstallAfterScan(true, { error("scan failed") }, { true }, { notified = true })
        }
        assertThrows(IllegalStateException::class.java) {
            completeInstallAfterScan(true, {}, { error("service unavailable") }, { notified = true })
        }
        assertFalse(notified)
    }
}
