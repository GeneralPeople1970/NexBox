package com.nexbox.app.view.gallery

import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaProvider
import com.nexbox.core.media.NexBoxMediaStore
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Real host-provider checks; cleanup is limited to this test's returned insert item URIs. */
@RunWith(AndroidJUnit4::class)
class SharedDownloadsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver

    @Test
    fun pendingTextDownloadSurvivesRescanAndIsSharedThroughFilesAlias() = withDownloads { created ->
        val name = uniqueName()
        val bytes = "NexBox shared download\nUTF-8: 下载\n".toByteArray(Charsets.UTF_8)
        val inserted = insertDownload(created, name, userId = 0, pending = 1)
        val id = NexBoxMediaContract.getIdFromUri(inserted)
        write(inserted, bytes)
        rescan(userId = 0)

        val filesAlias = withUser(NexBoxMediaContract.buildPrivateItemUri(
            MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, id, 0), 0)
        val pending = metadata(filesAlias)
        assertEquals(id, pending.id)
        assertEquals(name, pending.displayName)
        assertEquals(bytes.size.toLong(), pending.size)
        assertEquals("text/plain", pending.mimeType)
        assertEquals(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, pending.mediaType)
        assertEquals(1, pending.isPending)
        assertEquals("text/plain", resolver.getType(filesAlias))
        assertArrayEquals(bytes, read(filesAlias))

        val storedPath = File(pending.path).canonicalPath
        val downloadsRoot = NexBoxMediaStore.getDownloadsRoot().canonicalPath
        val hostData = File(context.applicationInfo.dataDir).canonicalPath
        assertTrue(storedPath.startsWith(downloadsRoot + File.separator))
        assertTrue(downloadsRoot.startsWith(hostData + File.separator))
        assertFalse(NexBoxMediaStore.listMediaEntries(0).any { it.id == id })

        assertEquals(1, resolver.update(inserted, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        // These legacy URI parameters select shared views, not real users or new groups.
        rescan(userId = 9)
        val otherUserDownload = withUser(inserted, 9)
        val otherUserFiles = withUser(filesAlias, 9)
        for (uri in listOf(otherUserDownload, otherUserFiles)) {
            val published = metadata(uri)
            assertEquals(id, published.id)
            assertEquals(0, published.isPending)
            assertEquals(bytes.size.toLong(), published.size)
            assertEquals("text/plain", published.mimeType)
            assertArrayEquals(bytes, read(uri))
        }
        assertFalse(NexBoxMediaStore.listMediaEntries(9).any { it.id == id })
    }

    @Test
    fun textItemCannotBeOpenedThroughImageOrUnknownCollection() = withDownloads { created ->
        val inserted = insertDownload(created, uniqueName())
        val bytes = "collection-boundary".toByteArray(Charsets.UTF_8)
        write(inserted, bytes)
        rescan(userId = 0)
        val id = NexBoxMediaContract.getIdFromUri(inserted)
        val imageAlias = NexBoxMediaContract.buildPrivateItemUri(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, id, 0)
        requireNotNull(resolver.query(imageAlias, arrayOf(MediaStore.MediaColumns._ID),
            null, null, null)).use { cursor ->
            assertEquals(0, cursor.count)
        }
        assertNull(resolver.getType(imageAlias))
        assertOpenRejected(imageAlias)

        val unknownCollection = Uri.Builder().scheme("content")
            .authority(NexBoxMediaContract.getPrivateAuthority())
            .appendPath("external").appendPath("unknown-downloads")
            .appendPath(id.toString()).build()
        try {
            resolver.query(unknownCollection, arrayOf(MediaStore.MediaColumns._ID),
                null, null, null)?.close()
            fail("An unknown collection must be rejected before querying stored rows")
        } catch (_: IllegalArgumentException) {
            // The provider must not treat an arbitrary collection as a Files alias.
        }
        assertOpenRejected(unknownCollection)
        assertArrayEquals(bytes, read(inserted))
    }

    @Test
    fun sameNamedDownloadsKeepSeparateIdsPathsAndContents() = withDownloads { created ->
        val name = uniqueName()
        val first = insertDownload(created, name, userId = 0)
        val firstBytes = "first download".toByteArray(Charsets.UTF_8)
        write(first, firstBytes)
        val second = insertDownload(created, name, userId = 9)
        val secondBytes = "second independent download".toByteArray(Charsets.UTF_8)
        write(second, secondBytes)
        rescan(userId = 9)

        val firstMetadata = metadata(first)
        val secondMetadata = metadata(second)
        assertNotEquals(firstMetadata.id, secondMetadata.id)
        assertNotEquals(firstMetadata.path, secondMetadata.path)
        assertNotEquals(firstMetadata.displayName, secondMetadata.displayName)
        assertEquals(firstBytes.size.toLong(), firstMetadata.size)
        assertEquals(secondBytes.size.toLong(), secondMetadata.size)
        assertArrayEquals(firstBytes, read(withUser(first, 9)))
        assertArrayEquals(secondBytes, read(withUser(second, 0)))
    }

    private fun insertDownload(created: MutableList<Uri>, name: String, userId: Int = 0,
                               pending: Int = 0): Uri {
        val collection = withUser(NexBoxMediaContract.toPrivateUri(
            NexBoxMediaContract.buildPublicDownloadsUri(), userId), userId)
        val inserted = requireNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, NexBoxMediaContract.ROOT_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, pending)
        })) { "The host provider did not create the synthetic download" }
        check(inserted.authority == NexBoxMediaContract.getPrivateAuthority()
            && NexBoxMediaContract.getIdFromUri(inserted) > 0) {
            "Cleanup requires a returned private item URI, never a collection"
        }
        created.add(inserted)
        return inserted
    }

    private fun rescan(userId: Int) {
        val result = resolver.call(NexBoxMediaContract.getPrivateAuthority(),
            NexBoxMediaProvider.METHOD_RESCAN, null, Bundle().apply {
                putInt(NexBoxMediaProvider.EXTRA_USER_ID, userId)
            })
        assertTrue("The host provider must complete its rescan", result?.getBoolean("success") == true)
    }

    private fun write(uri: Uri, bytes: ByteArray) {
        requireNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
    }

    private fun read(uri: Uri): ByteArray =
        requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

    private fun assertOpenRejected(uri: Uri) {
        try {
            resolver.openInputStream(uri)?.close()
            fail("The wrong collection must not expose an existing download")
        } catch (_: FileNotFoundException) {
            // A denied item must not fall back to another collection's matching row id.
        }
    }

    private fun metadata(uri: Uri): DownloadMetadata {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.IS_PENDING,
            NexBoxMediaContract.COL_DATA)
        return requireNotNull(resolver.query(uri, projection, null, null, null)).use { cursor ->
            assertEquals("An item URI must select exactly one download", 1, cursor.count)
            assertTrue(cursor.moveToFirst())
            DownloadMetadata(cursor.getLong(0), cursor.getString(1), cursor.getLong(2),
                cursor.getString(3), cursor.getInt(4), cursor.getInt(5), cursor.getString(6))
        }
    }

    private fun withDownloads(block: (MutableList<Uri>) -> Unit) {
        val created = mutableListOf<Uri>()
        var failure: Throwable? = null
        try {
            block(created)
        } catch (error: Throwable) {
            failure = error
        } finally {
            for (uri in created.asReversed()) {
                try {
                    assertEquals("Only the inserted synthetic item should be deleted", 1,
                        resolver.delete(uri, null, null))
                } catch (cleanupError: Throwable) {
                    val original = failure
                    if (original == null) failure = cleanupError else original.addSuppressed(cleanupError)
                }
            }
        }
        failure?.let { throw it }
    }

    private fun withUser(uri: Uri, userId: Int): Uri = uri.buildUpon().clearQuery()
        .appendQueryParameter(NexBoxMediaContract.USER_ID_QUERY_PARAM, userId.toString()).build()

    private fun uniqueName() = "nexbox-download-test-${UUID.randomUUID()}.txt"

    private data class DownloadMetadata(val id: Long, val displayName: String, val size: Long,
                                        val mimeType: String, val mediaType: Int,
                                        val isPending: Int, val path: String)
}
