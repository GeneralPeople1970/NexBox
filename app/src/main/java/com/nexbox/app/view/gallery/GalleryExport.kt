package com.nexbox.app.view.gallery

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.nexbox.app.util.NexLog
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Publishes a copy in the host's MediaStore; the container library remains shared and private. */
internal object GalleryMediaExporter {
    suspend fun export(context: Context, mediaId: Long): Uri {
        val resolver = context.applicationContext.contentResolver
        val operation = NexLog.operation("Gallery", "exportMedia", "mediaId=$mediaId")
        var destination: Uri? = null
        try {
            val result = withContext(Dispatchers.IO) {
                val entry = NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, mediaId)
                    ?: throw IOException("Media item is unavailable")
                check(entry.isPending == 0) { "Media item has not finished saving" }
                val collection = if (entry.isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, entry.displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, entry.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH,
                        "${if (entry.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/NexBox")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    if (entry.dateTaken > 0) put(MediaStore.MediaColumns.DATE_TAKEN, entry.dateTaken)
                }
                val exportedUri = resolver.insert(collection, values)
                    ?: throw IOException("Could not create the exported media")
                destination = exportedUri
                resolver.openInputStream(entry.privateUri).use { input ->
                    if (input == null) throw IOException("Could not read the media")
                    resolver.openOutputStream(exportedUri, "w").use { output ->
                        if (output == null) throw IOException("Could not write the exported media")
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                check(resolver.update(exportedUri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null) == 1) { "Could not publish the exported media" }
                operation.step("published")
                exportedUri
            }
            operation.finish()
            return result
        } catch (failure: Throwable) {
            // Includes prompt cancellation while returning from IO after publishing the copy.
            destination?.let { uri ->
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        val deleted = resolver.delete(uri, null, null)
                        operation.step("rollback", "deleted=$deleted")
                    } catch (cleanup: Exception) {
                        failure.addSuppressed(cleanup)
                        NexLog.w("Gallery", "action=exportRollback mediaId=$mediaId", cleanup)
                    }
                }
            }
            operation.fail(failure)
            throw failure
        }
    }
}
