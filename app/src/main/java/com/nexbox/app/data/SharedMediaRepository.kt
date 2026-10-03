package com.nexbox.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.provider.MediaStore
import com.nexbox.app.util.NexLog
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaEntry
import com.nexbox.core.media.NexBoxMediaStore
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Host media access shared by gallery presentation, imports and the Debug command surface. */
internal object SharedMediaRepository {
    // Synchronous calls keep the caller's dispatch/cancellation policy and the core's ordering/pending semantics.
    fun listMediaEntries(): List<NexBoxMediaEntry> =
        NexBoxMediaStore.listMediaEntries(NexBoxMediaContract.SHARED_USER_ID)

    fun refreshMediaEntries(): List<NexBoxMediaEntry> =
        NexBoxMediaStore.refreshMediaEntries(NexBoxMediaContract.SHARED_USER_ID)

    fun rescan() = NexBoxMediaStore.rescanUser(NexBoxMediaContract.SHARED_USER_ID)

    fun getEntry(mediaId: Long): NexBoxMediaEntry? =
        NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, mediaId)

    fun importMedia(
        context: Context,
        sourceUri: Uri,
        mimeHint: String? = null,
        cancellation: CancellationSignal? = null
    ): NexBoxMediaEntry =
        NexBoxMediaStore.importMedia(context, NexBoxMediaContract.SHARED_USER_ID, sourceUri, mimeHint, cancellation)

    fun deleteMedia(mediaId: Long): Boolean {
        require(mediaId > 0) { "A valid media ID is required" }
        return deleteUri(NexBoxMediaContract.buildPrivateItemUri(
            MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, mediaId, NexBoxMediaContract.SHARED_USER_ID))
    }

    fun deleteMedia(entry: NexBoxMediaEntry): Boolean = deleteUri(entry.privateUri)

    private fun deleteUri(uri: Uri): Boolean =
        NexBoxMediaStore.delete(NexBoxMediaContract.SHARED_USER_ID, uri, null, null) > 0

    fun requireReadable(entry: NexBoxMediaEntry) {
        NexBoxMediaStore.openFile(NexBoxMediaContract.SHARED_USER_ID, entry.privateUri, "r").use { }
    }

    suspend fun importBatch(context: Context, uris: List<Uri>, onProgress: (Int) -> Unit): Int = withContext(Dispatchers.IO) {
        val operation = NexLog.operation("MediaImport", "importBatch", "library=shared count=${uris.size}")
        var successful = 0
        try {
            uris.forEachIndexed { index, uri ->
                ensureActive()
                try {
                    require(uri.scheme == "content") { "A readable content URI is required" }
                    // Copy the picker/share grant immediately; do not retain gallery-wide
                    // or persistable permissions after importing into NexBox's own storage.
                    withMediaCancellationSignal { cancellation ->
                        runInterruptible {
                            importMedia(context, uri, null, cancellation)
                        }
                    }
                    ensureActive()
                    successful++
                    operation.step("item", "index=${index + 1} success=true")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ensureActive()
                    NexLog.w("MediaImport", "op=${operation.id} index=${index + 1} failed", failure)
                }
                onProgress(index + 1)
            }
            operation.finish(successful == uris.size, "successful=$successful total=${uris.size}")
            successful
        } catch (cancelled: CancellationException) {
            operation.fail(cancelled)
            throw cancelled
        }
    }

    /** Publishes a copy in the host MediaStore, retaining the private shared source. */
    suspend fun export(context: Context, mediaId: Long): Uri {
        val resolver = context.applicationContext.contentResolver
        val operation = NexLog.operation("Gallery", "exportMedia", "mediaId=$mediaId")
        var destination: Uri? = null
        try {
            val result = withContext(Dispatchers.IO) {
                val entry = getEntry(mediaId)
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

/** Notify Android's blocking provider/thumbnail API as soon as its owning request is cancelled. */
internal suspend fun <T> withMediaCancellationSignal(block: suspend (CancellationSignal) -> T): T = coroutineScope {
    val signal = CancellationSignal()
    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            signal.cancel()
        }
    }
    try {
        block(signal)
    } finally {
        cancellation.cancel()
    }
}
