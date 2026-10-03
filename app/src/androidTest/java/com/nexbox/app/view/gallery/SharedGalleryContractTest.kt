package com.nexbox.app.view.gallery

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

}
