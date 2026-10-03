package com.nexbox.app.view.gallery

import android.os.CancellationSignal
import android.os.OperationCanceledException
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.core.media.SharedMediaImportStage
import com.nexbox.core.media.SharedMediaSnapshot
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Explicitly-run regressions use only their own cache directory, never an existing shared album. */
class SharedMediaPipelineTest {
    @Test
    fun thumbnailIdentityChangesWhenAnEqualSizeFileWithTheSameTimestampIsReplaced() = withMediaDirectory { _, media ->
        val target = File(media, "photo.jpg").apply {
            writeBytes(byteArrayOf(1, 2))
            check(setLastModified(1_700_000_000_000L))
        }
        val before = GalleryFileVersion.read(target.path)
        val replacement = File(media, "replacement.jpg").apply {
            writeBytes(byteArrayOf(3, 4))
            check(setLastModified(target.lastModified()))
        }
        Files.move(replacement.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val after = GalleryFileVersion.read(target.path)
        assertEquals(before.length, after.length)
        assertEquals(before.modifiedSeconds, after.modifiedSeconds)
        assertNotEquals(before.cacheIdentity, after.cacheIdentity)
    }

    @Test
    fun snapshotEnumeratesRootOnceAndKeepsHiddenStagingOutOfItsFileVersions() = withMediaDirectory { _, media ->
        File(media, "photo.jpg").writeBytes(byteArrayOf(1, 2))
        File(media, ".nexbox-import-hidden.jpg").writeBytes(byteArrayOf(9))
        File(media, "notes.txt").writeText("ordinary download")
        val counted = CountingDirectory(media.path)
        val snapshot = SharedMediaSnapshot.capture(counted, false)
        assertEquals(1, counted.enumerations)
        assertEquals(listOf("photo.jpg"), snapshot.files.map { it.file.name })
        val original = snapshot.files.single()
        File(media, "photo.jpg").appendBytes(byteArrayOf(3))
        assertEquals(2L, original.size)
        assertEquals(2, SharedMediaSnapshot.capture(media, true).files.size)
    }

    @Test
    fun cancelledPartialCopyRemovesOnlyItsHiddenFile() = withMediaDirectory { root, media ->
        val existing = File(media, "existing.jpg").apply { writeBytes(byteArrayOf(7)) }
        val cancellation = CancellationSignal()
        val source = object : ByteArrayInputStream(ByteArray(160 * 1024) { 1 }) {
            private var reads = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, length)
                if (++reads == 2) cancellation.cancel()
                return count
            }
        }
        try {
            SharedMediaImportStage.create(root, media).use { staged ->
                assertTrue(staged.file.name.startsWith('.'))
                staged.copyFrom(source, cancellation)
            }
            fail("Cancellation must interrupt the prepared copy")
        } catch (expected: OperationCanceledException) {
            assertArrayEquals(byteArrayOf(7), existing.readBytes())
        }
        assertEquals(listOf("existing.jpg"), media.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun preparedCopyIsInvisibleUntilNoReplacePublicationAndCanRollback() = withMediaDirectory { root, media ->
        val bytes = byteArrayOf(2, 4, 6, 8)
        val target = File(media, "photo.jpg")
        SharedMediaImportStage.create(root, media).use { staged ->
            staged.copyFrom(ByteArrayInputStream(bytes), null)
            assertTrue(SharedMediaSnapshot.capture(media, true).files.isEmpty())
            staged.publish(target)
            assertArrayEquals(bytes, target.readBytes())
            assertEquals(listOf("photo.jpg"), SharedMediaSnapshot.capture(media, false).files.map { it.file.name })
            staged.rollbackPublished(target)
            assertFalse(target.exists())
        }
        assertTrue(media.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun collisionAndPostPublicationChangesAreNotDeleted() = withMediaDirectory { root, media ->
        val target = File(media, "photo.jpg").apply { writeBytes(byteArrayOf(9)) }
        SharedMediaImportStage.create(root, media).use { staged ->
            staged.copyFrom(ByteArrayInputStream(byteArrayOf(2, 4)), null)
            try {
                staged.publish(target)
                fail("Existing destinations must not be overwritten")
            } catch (expected: IOException) {
                assertArrayEquals(byteArrayOf(9), target.readBytes())
            }
        }
        assertTrue(target.delete())
        SharedMediaImportStage.create(root, media).use { staged ->
            staged.copyFrom(ByteArrayInputStream(byteArrayOf(2, 4)), null)
            staged.publish(target)
            target.writeBytes(byteArrayOf(5, 7, 9))
            try {
                staged.rollbackPublished(target)
                fail("A changed publication no longer belongs to rollback")
            } catch (expected: IOException) {
                assertArrayEquals(byteArrayOf(5, 7, 9), target.readBytes())
            }
        }
        assertFalse(media.listFiles().orEmpty().any { it.name.startsWith(".nexbox-import-") })
    }

    private class CountingDirectory(path: String) : File(path) {
        var enumerations = 0
        override fun listFiles(): Array<File>? {
            enumerations++
            return super.listFiles()
        }
    }

    private fun withMediaDirectory(action: (File, File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "media-pipeline-").toFile()
        try {
            val media = File(root, "Pictures").apply { check(mkdir()) }
            action(root, media)
        } finally {
            root.deleteRecursively()
        }
    }
}
