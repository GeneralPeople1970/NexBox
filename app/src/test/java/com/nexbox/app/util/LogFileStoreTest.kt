package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class LogFileStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun clearBarrierRejectsStaleProducersButPreservesPostClearCrashes() {
        val directory = temporary.newFolder()
        val host = LogFileStore(directory)
        val remote = LogFileStore(directory)
        host.writeCrash("before", 1, 100, 1)
        // The clear request has already advanced the recorder epoch but disk clearing is queued.
        val after = checkNotNull(remote.writeCrash("after", 2, 101, 2))
        host.clear(beforeEpoch = 2)
        assertNull(remote.writeCrash("stale", 2, 102, 1))
        assertEquals(listOf(after.name), host.files().map { it.name })
        assertEquals(2L, LogFileStore(directory).minimumEpoch())
        host.clear(beforeEpoch = 3)
        assertTrue(host.files().isEmpty())
    }

    @Test fun concurrentCrashWritersPublishOnlyCompleteArtifactsAndRespectRetention() {
        val directory = temporary.newFolder()
        val stores = listOf(LogFileStore(directory, crashLimit = 10), LogFileStore(directory, crashLimit = 10))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            (0 until 30).map { index -> pool.submit {
                stores[index % 2].writeCrash("complete-$index-end", index, index.toLong(), 1)
            } }.forEach { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            val files = stores.first().files()
            assertEquals(10, files.size)
            assertTrue(files.all { it.readText().startsWith("complete-") && it.readText().endsWith("-end") })
            assertTrue(File(directory, "crashes").listFiles().orEmpty().none { it.name.endsWith(".pending") })
        } finally { pool.shutdownNow() }
    }
    @Test fun rotatesBeforeCrossingLimitAndRetainsOnlyConfiguredBackups() {
        val store = LogFileStore(temporary.newFolder(), maxBytes = 12, backups = 2)
        repeat(5) { store.append("entry-$it") }
        assertEquals(listOf("entry-2\n", "entry-3\n", "entry-4\n"), store.files().map { it.readText() })
        assertTrue(store.files().all { it.length() <= 12 })
    }
    @Test fun utf8BytesNotCharacterCountControlRotation() {
        val store = LogFileStore(temporary.newFolder(), maxBytes = 10)
        store.append("日志"); store.append("日志")
        assertEquals(2, store.files().size)
    }
    @Test fun aBatchRetainsPerEntryRotationAndOrder() {
        val store = LogFileStore(temporary.newFolder(), maxBytes = 12, backups = 2)
        store.appendBatch((0 until 5).map { "entry-$it" })
        assertEquals(listOf("entry-2\n", "entry-3\n", "entry-4\n"), store.files().map { it.readText() })
        assertTrue(store.files().all { it.length() <= 12 })
    }
    @Test fun crashNamesNeverCollideAndRetentionIsBounded() {
        val store = LogFileStore(temporary.newFolder(), crashLimit = 2)
        val first = checkNotNull(store.writeCrash("token=secret", 1, 99))
        val second = checkNotNull(store.writeCrash("second", 1, 99))
        assertNotEquals(first.name, second.name)
        store.writeCrash("third", 2, 99)
        assertEquals(2, store.files().size)
        assertTrue(store.files().none { it.readText().contains("secret") })
    }
    @Test fun clearRemovesOwnedLogsButNotUnrelatedFiles() {
        val directory = temporary.newFolder()
        val unrelated = File(directory, "unrelated.txt").apply { writeText("keep") }
        val store = LogFileStore(directory)
        store.append("event"); store.writeCrash("crash", 3, 2); store.clear()
        assertTrue(store.files().isEmpty())
        assertEquals("keep", unrelated.readText())
    }
    @Test fun ioFailuresAreNotSilentlyReportedAsSuccess() {
        val obstruction = temporary.newFile()
        try { LogFileStore(obstruction).append("event"); fail("expected IO error") }
        catch (_: IOException) { }
    }
}
