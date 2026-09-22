package com.nexbox.app.ui

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.view.gallery.NexBoxGuestGalleryInstaller
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests cache/version migration without installing or modifying any virtual users. */
@RunWith(AndroidJUnit4::class)
class GuestGalleryBrandingTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun oldGalleryUpgradesWhileCurrentAndNewerVersionsArePreserved() {
        assertTrue(NexBoxGuestGalleryInstaller.needsGalleryUpgrade(null, 3))
        assertTrue(NexBoxGuestGalleryInstaller.needsGalleryUpgrade(1, 3))
        assertTrue(NexBoxGuestGalleryInstaller.needsGalleryUpgrade(2, 3))
        assertFalse(NexBoxGuestGalleryInstaller.needsGalleryUpgrade(3, 3))
        assertFalse(NexBoxGuestGalleryInstaller.needsGalleryUpgrade(4, 3))
    }

    @Test
    fun staleAndTruncatedCacheAreReplacedWithTheCurrentBrandedBundle() {
        val temporaryCache = Files.createTempDirectory(context.cacheDir.toPath(), "branding-cache-test-").toFile()
        val fixture = object : ContextWrapper(context) {
            override fun getCacheDir(): File = temporaryCache
        }
        try {
            val cacheFile = File(temporaryCache, "nexbox-gallery-stub.apk")
            val expected = context.assets.open("blackbox-gallery-stub.apk").use { it.readBytes() }
            listOf("old non-empty cached APK".toByteArray(), expected.copyOf(64)).forEach { stale ->
                cacheFile.writeBytes(stale)
                val refreshed = NexBoxGuestGalleryInstaller.refreshBundledGallery(fixture)
                assertArrayEquals(expected, refreshed.readBytes())
                val info = requireNotNull(context.packageManager.getPackageArchiveInfo(refreshed.path, 0))
                assertEquals("com.nexbox.gallery", info.packageName)
                assertTrue("The lynx bundle must upgrade galleries with the previous icon", info.longVersionCode >= 3)
                assertTrue("The gallery must not use the default robot icon", requireNotNull(info.applicationInfo).icon != 0)
                assertFalse(File(temporaryCache, "nexbox-gallery-stub.apk.new").exists())
            }
        } finally {
            // This directory is created by this test only; real gallery/user data is untouched.
            temporaryCache.deleteRecursively()
        }
    }
}
