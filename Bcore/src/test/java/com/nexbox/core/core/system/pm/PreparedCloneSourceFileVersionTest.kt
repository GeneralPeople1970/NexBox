package com.nexbox.core.core.system.pm

import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreparedCloneSourceFileVersionTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun checksumRejectsChangedBytesEvenWhenSizeAndTimestampAreRestored() {
        val file = temporary.newFile("base.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val modified = Files.getLastModifiedTime(file.toPath())
        val version = PreparedCloneSource.FileVersion(file, true) { }
        file.writeBytes(byteArrayOf(3, 2, 1))
        Files.setLastModifiedTime(file.toPath(), modified)
        try {
            version.verify { }
            fail("A prepared checksum must bind the selected APK bytes")
        } catch (_: IOException) { }
    }

    @Test fun commitDigestChecksCancellationWhileReading() {
        val file = temporary.newFile("base.apk").apply { writeBytes(ByteArray(192 * 1024) { 1 }) }
        val version = PreparedCloneSource.FileVersion(file, true) { }
        var checks = 0
        try {
            version.verify {
                if (++checks == 3) throw IOException("cancelled")
            }
            fail("Cancellation must stop the commit digest")
        } catch (error: IOException) {
            assertEquals("cancelled", error.message)
            assertEquals(3, checks)
        }
    }

    @Test fun preparationRejectsAFileChangedDuringFingerprinting() {
        val file = temporary.newFile("base.apk").apply { writeBytes(byteArrayOf(1, 2)) }
        var changed = false
        try {
            PreparedCloneSource.FileVersion(file, true) {
                if (!changed) {
                    changed = true
                    file.appendBytes(byteArrayOf(3))
                }
            }
            fail("Fingerprinting must also retain the original file attributes")
        } catch (_: IOException) { }
    }
}
