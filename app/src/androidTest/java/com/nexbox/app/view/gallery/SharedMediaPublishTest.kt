package com.nexbox.app.view.gallery

import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import com.nexbox.core.core.NativeCore
import com.nexbox.core.media.SharedMediaFiles

/** Explicitly-run device regression for Android's sandbox-compatible publication primitive. */
class SharedMediaPublishTest {
    @Test
    fun privateStoragePublishesCopiedBytesAndNeverOverwritesConcurrentFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "media-publish-").toFile()
        try {
            val target = File(root, "photo.jpg")
            val bytes = byteArrayOf(1, 3, 5, 7)
            SharedMediaFiles.copyAtomically(ByteArrayInputStream(bytes), root, target) { pending, destination ->
                assertFalse(destination.exists())
                NativeCore.publishMediaFile(pending.absolutePath, destination.absolutePath)
            }
            assertArrayEquals(bytes, target.readBytes())

            val collision = File(root, "collision.jpg")
            try {
                SharedMediaFiles.copyAtomically(ByteArrayInputStream(bytes), root, collision) { pending, destination ->
                    destination.writeBytes(byteArrayOf(9))
                    NativeCore.publishMediaFile(pending.absolutePath, destination.absolutePath)
                }
                fail("Concurrent target must not be overwritten")
            } catch (expected: IOException) {
                assertArrayEquals(byteArrayOf(9), collision.readBytes())
            }
            assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".pending") })
        } finally {
            root.deleteRecursively()
        }
    }
}
