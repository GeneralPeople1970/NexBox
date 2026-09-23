package com.nexbox.app.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Android file locks/atomic moves, confined to a newly created synthetic cache directory. */
@RunWith(AndroidJUnit4::class)
class LogFileStoreDeviceTest {
    @Test fun androidAtomicCrashWritesRespectTheClearBarrier() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val fixture = File(cache, "nexlog-io-fixture-${UUID.randomUUID()}")
        check(fixture.mkdir())
        try {
            val host = LogFileStore(fixture, maxBytes = 32, backups = 2)
            val peer = LogFileStore(fixture)
            host.append("first-entry"); host.append("second-entry"); host.append("third-entry")
            assertTrue(host.files().any { it.name.endsWith(".1") })
            host.writeCrash("old token=private", 10, 1, 1)
            val after = checkNotNull(peer.writeCrash("new crash", 11, 2, 2))
            host.clear(2)
            assertNull(peer.writeCrash("late old crash", 11, 3, 1))
            assertEquals(listOf(after.name), host.files().map { it.name })
            assertEquals("new crash", after.readText())
            host.clear(3)
            assertTrue(host.files().isEmpty())
            assertEquals(3L, peer.minimumEpoch())
        } finally {
            check(fixture.canonicalFile.parentFile == cache.canonicalFile)
            check(fixture.deleteRecursively())
        }
    }
}
