package com.nexbox.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsRepositoryPolicyTest {
    @Test fun cachedHostMetadataTracksPackageAndLocaleChanges() {
        val revision = HostPackageRevision("base.apk", listOf("split.apk"), 10, 20, 0, "zh-CN")
        assertEquals(revision, revision.copy())
        assertFalse(revision == revision.copy(sourcePath = "new-base.apk"))
        assertFalse(revision == revision.copy(splitPaths = listOf("updated-split.apk")))
        assertFalse(revision == revision.copy(lastUpdateTime = 30))
        assertFalse(revision == revision.copy(localeTags = "en-US"))
        assertFalse(revision == revision.copy(flags = 1))
    }

    @Test fun installedAbiFastPathOnlyAcceptsAKnownCompatibleArchitecture() {
        assertTrue(hostAbiKnownCompatible("arm64-v8a", null, true))
        assertTrue(hostAbiKnownCompatible("arm64-v8a", "armeabi-v7a", false))
        assertTrue(hostAbiKnownCompatible("armeabi", null, false))
        assertFalse(hostAbiKnownCompatible(null, null, true))
        assertFalse(hostAbiKnownCompatible("x86_64", null, true))
        assertFalse(hostAbiKnownCompatible("arm64-v8a", null, false))
        // False means inspect the archive, not reject it: the APK may carry other ABIs.
    }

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
    fun deferredIconsAreRetriedWithoutReloadingAlreadyCachedIcons() = runBlocking {
        val entries = listOf(Entry("cached", "existing"), Entry("deferred"))
        val cache = BoundedIconCache<String, Entry>(8) { 1L }
        cache.getOrLoad("cached") { entries.first() }
        var underPressure = true
        var attempts = 0
        suspend fun refresh() = entries.map { entry ->
            cache.getOrLoad(checkNotNull(entry.packageName)) {
                if (underPressure) null else { attempts++; entry.copy(icon = "decoded") }
            } ?: entry
        }

        refresh()
        assertEquals(0, attempts)
        underPressure = false
        refresh()
        val refreshed = refresh()

        assertEquals(1, attempts)
        assertEquals(listOf(Entry("cached", "existing"), Entry("deferred", "decoded")), refreshed)
    }

    @Test
    fun aFailedIconAttemptRemainsRetryableOnTheNextLoad() = runBlocking {
        val cache = BoundedIconCache<String, Entry>(8) { 1L }
        cache.getOrLoad("com.example.app") { null }
        val recovered = cache.getOrLoad("com.example.app") { Entry("com.example.app", "recovered") }
        assertEquals("recovered", recovered?.icon)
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
