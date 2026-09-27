package com.nexbox.app.view.gallery

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaEntry
import com.nexbox.core.media.NexBoxMediaStore

/** Read-only contracts: no real gallery, virtual user, MediaStore database, or APK is changed. */
@RunWith(AndroidJUnit4::class)
class SharedGalleryContractTest {
    @Test fun everyVirtualUserUsesOnePrivateLibrary() {
        assertEquals(NexBoxMediaStore.getImagesRoot(0), NexBoxMediaStore.getImagesRoot(9))
        assertEquals(NexBoxMediaStore.getVideosRoot(0), NexBoxMediaStore.getVideosRoot(9))
        val hostData = File(InstrumentationRegistry.getInstrumentation().targetContext.applicationInfo.dataDir).canonicalPath
        val shared = NexBoxMediaStore.getSharedMediaRoot().canonicalPath
        assertTrue(shared.startsWith(hostData + File.separator))
        assertFalse(shared.contains("storage/emulated"))
        assertFalse(shared.contains("/data/user/0/nexbox/data/user/"))
        assertTrue(shared.endsWith("/nexbox/shared-media"))
    }

    @Test fun legacyUserUriNormalizesWithoutLosingTheMediaIdOrOtherQueryOptions() {
        val publicUri = Uri.parse("content://media/external/images/media/123?nexbox_user_id=7&limit=20")
        val zero = NexBoxMediaContract.toPrivateUri(publicUri, 0)
        val other = NexBoxMediaContract.toPrivateUri(publicUri, 42)
        assertEquals(zero, other)
        assertEquals(123L, NexBoxMediaContract.getIdFromUri(zero))
        assertEquals(listOf(NexBoxMediaContract.SHARED_USER_ID.toString()), zero.getQueryParameters("nexbox_user_id"))
        assertEquals("20", zero.getQueryParameter("limit"))
        assertNotEquals("media", zero.authority)
    }

    @Test fun androidPrimaryVolumeIsRecognizedAsTheSharedImageCollection() {
        assertTrue(NexBoxMediaContract.isImagesUri(Uri.parse("content://media/external_primary/images/media")))
        assertTrue(NexBoxMediaContract.isVideosUri(Uri.parse("content://media/external_primary/video/media")))
        assertEquals(NexBoxMediaContract.toPrivateUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 0),
            NexBoxMediaContract.toPrivateUri(Uri.parse("content://media/external_primary/images/media"), 3))
    }

    @Test fun batchShareGrantsReadOnlyUrisOwnedByNexBox() {
        val share = galleryShareIntent(listOf(entry(1, 0), entry(2, 4)))
        assertEquals(Intent.ACTION_SEND_MULTIPLE, share.action)
        assertEquals("image/jpeg", share.type)
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, share.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(0, share.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        val clip = requireNotNull(share.clipData)
        assertEquals(2, clip.itemCount)
        for (index in 0 until clip.itemCount) {
            assertEquals(NexBoxMediaContract.getPrivateAuthority(), clip.getItemAt(index).uri.authority)
            assertEquals(NexBoxMediaContract.SHARED_USER_ID, NexBoxMediaContract.getUserId(clip.getItemAt(index).uri))
        }
    }

    private fun entry(id: Long, userId: Int) = NexBoxMediaEntry(id, userId,
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, "$id.jpg", "$id", "image/jpeg",
        0L, 1L, 1L, 1L, "DCIM/NexBox/", "NexBox", 0, 0, 0, 0L, 0,
        "/not-opened/$id.jpg", "/not-opened/$id.jpg", "/not-opened")
}
