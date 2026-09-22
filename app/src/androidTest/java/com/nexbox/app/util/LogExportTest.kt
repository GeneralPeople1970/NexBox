package com.nexbox.app.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses only explicit synthetic snapshots and new cache files, never the user's log history. */
@RunWith(AndroidJUnit4::class)
class LogExportTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sharesExactlyTheSuppliedSnapshotWithCompleteLevelNamesAndMultilineMessages() {
        val snapshot = NexLog.Level.entries.mapIndexed { index, level ->
            NexLog.Entry(index.toLong(), level, "ExportFixture", "message-$index\ncontinuation-$index", index + 1L)
        }
        val uri = checkNotNull(NexLog.exportForShare(snapshot))
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        val exported = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        assertTrue(exported.contains("collected host logs (5); all levels"))
        snapshot.forEach { entry ->
            assertTrue(exported.contains("${entry.level.label}/ExportFixture: ${entry.message}"))
        }
        assertTrue(exported.indexOf("message-0") < exported.indexOf("message-4"))
        assertEquals("text/plain", context.contentResolver.getType(uri))
    }

    @Test fun separateExportsNeverOverwriteOrAppendToOneAnother() {
        val first = checkNotNull(NexLog.exportForShare(listOf(
            NexLog.Entry(0L, NexLog.Level.ERROR, "ExportFixture", "isolated-first-export", 1L)
        )))
        val second = checkNotNull(NexLog.exportForShare(emptyList()))
        assertNotEquals(first, second)
        val firstText = context.contentResolver.openInputStream(first)!!.bufferedReader().use { it.readText() }
        val secondText = context.contentResolver.openInputStream(second)!!.bufferedReader().use { it.readText() }
        assertTrue(firstText.contains("isolated-first-export"))
        assertTrue(secondText.contains("collected host logs (0); all levels"))
        assertFalse(secondText.contains("isolated-first-export"))
    }
}
