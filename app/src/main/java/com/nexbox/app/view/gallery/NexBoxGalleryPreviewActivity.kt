package com.nexbox.app.view.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.nexbox.app.R
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.components.nexBoxGlassChrome
import com.nexbox.app.ui.theme.NexBoxAlpha
import com.nexbox.app.ui.theme.NexBoxAppearanceHost
import com.nexbox.app.ui.theme.NexBoxShapes
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.NexLog
import com.nexbox.app.util.toast
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaEntry
import com.nexbox.core.media.NexBoxMediaStore

class NexBoxGalleryPreviewActivity : ComponentActivity() {
    private val mediaId by lazy { intent.getLongExtra(EXTRA_MEDIA_ID, -1L) }
    private var currentEntry by mutableStateOf<NexBoxMediaEntry?>(null)
    private var busy by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NexBoxAppearanceHost(glassAllowed = currentEntry?.isVideo != true) {
                GalleryPreviewContent(currentEntry, busy, onBack = { finish() }, onDelete = ::deleteEntry)
            }
        }
        loadEntry()
    }

    private fun loadEntry() {
        busy = true
        lifecycleScope.launch {
            val operation = NexLog.operation("Gallery", "loadEntry", "library=shared mediaId=$mediaId")
            try {
                currentEntry = withContext(Dispatchers.IO) { NexBoxMediaStore.getEntry(NexBoxMediaContract.SHARED_USER_ID, mediaId) }
                operation.finish(currentEntry != null)
                if (currentEntry == null) { toast(R.string.nexbox_gallery_item_missing); finish() }
            } catch (cancelled: CancellationException) {
                operation.fail(cancelled)
                throw cancelled
            } catch (failure: Exception) {
                operation.fail(failure)
                toast(R.string.nexbox_gallery_item_missing)
                finish()
            } finally { busy = false }
        }
    }

    private fun deleteEntry() {
        val entry = currentEntry ?: return
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val operation = NexLog.operation("Gallery", "deleteEntry", "library=shared mediaId=$mediaId")
            try {
                val deleted = withContext(Dispatchers.IO) { NexBoxMediaStore.delete(NexBoxMediaContract.SHARED_USER_ID, entry.privateUri, null, null) > 0 }
                operation.finish(deleted)
                if (deleted) { setResult(RESULT_OK); finish() } else toast(R.string.nexbox_gallery_delete_failed)
            } catch (cancelled: CancellationException) {
                operation.fail(cancelled)
                throw cancelled
            } catch (failure: Exception) {
                operation.fail(failure)
                toast(R.string.nexbox_gallery_delete_failed)
            } finally { busy = false }
        }
    }

    companion object {
        private const val EXTRA_MEDIA_ID = "extra_media_id"
        fun intentFor(context: Context, mediaId: Long): Intent =
            Intent(context, NexBoxGalleryPreviewActivity::class.java).putExtra(EXTRA_MEDIA_ID, mediaId)
    }
}

@Composable
private fun GalleryPreviewContent(entry: NexBoxMediaEntry?, busy: Boolean, onBack: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    var imageFailed by remember(entry?.id, entry?.filePath, entry?.dateModified, entry?.size) { mutableStateOf(false) }
    BackHandler(enabled = busy) { }
    Scaffold(
        topBar = { NexBoxTopAppBar(title = stringResource(R.string.nexbox_gallery_title), onBack = if (busy) null else onBack) },
        bottomBar = {
            if (entry != null) Box(Modifier.fillMaxWidth().nexBoxGlassChrome(MaterialTheme.colorScheme.surface, NexBoxShapes.chromeEdge)) {
                Column(Modifier.navigationBarsPadding().padding(NexBoxSpacing.screenPadding), verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
                    Text(entry.displayName.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { sharing = true }, enabled = !busy) {
                            Icon(Icons.Default.Share, null, Modifier.padding(end = NexBoxSpacing.sm))
                            Text(stringResource(R.string.gallery_share))
                        }
                        TextButton(onClick = { confirmDelete = true }, enabled = !busy) {
                            Icon(Icons.Default.Delete, null, Modifier.padding(end = NexBoxSpacing.sm), tint = MaterialTheme.colorScheme.error)
                            Text(stringResource(R.string.nexbox_gallery_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (entry != null) {
                if (entry.isVideo) GalleryVideo(entry, Modifier.fillMaxSize().padding(padding))
                else {
                    AsyncImage(File(entry.filePath), null, Modifier.fillMaxSize().alpha(NexBoxAlpha.mediaBackdrop), contentScale = ContentScale.Crop)
                    AsyncImage(File(entry.filePath), entry.displayName, Modifier.fillMaxSize().padding(padding),
                        contentScale = ContentScale.Fit, onSuccess = { imageFailed = false }, onError = {
                            if (!imageFailed) {
                                imageFailed = true
                                NexLog.w("Gallery", "action=previewImage mediaId=${entry.id} reason=${it.result.throwable.javaClass.simpleName}")
                            }
                        })
                    if (imageFailed) Text(stringResource(R.string.gallery_preview_failed), Modifier.padding(padding))
                }
            }
            if (busy) CircularProgressIndicator()
        }
    }
    if (confirmDelete && entry != null) AlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text(stringResource(R.string.nexbox_gallery_delete)) },
        text = { Text(stringResource(R.string.gallery_delete_message)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.nexbox_gallery_delete)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } })
    if (sharing && entry != null) GallerySharingDialog(listOf(entry), onDismiss = { sharing = false })
}

@Composable
private fun GalleryVideo(entry: NexBoxMediaEntry, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var position by rememberSaveable(entry.id) { mutableIntStateOf(0) }
    var playWhenReady by rememberSaveable(entry.id) { mutableStateOf(true) }
    var playbackFailed by remember(entry.id, entry.filePath, entry.dateModified, entry.size) { mutableStateOf(false) }
    fun reportPlaybackFailure(reason: String) {
        if (!playbackFailed) NexLog.w("Gallery", "action=playVideo mediaId=${entry.id} $reason")
        playbackFailed = true
        playWhenReady = false
    }
    val videoView = remember(context, entry.id, entry.filePath, entry.dateModified, entry.size) {
        VideoView(context).apply {
            setMediaController(MediaController(context).also { it.setAnchorView(this) })
            setOnPreparedListener {
                NexLog.i("Gallery", "action=playVideo mediaId=${entry.id} stage=prepared")
                if (position > 0) seekTo(position)
                if (playWhenReady && !playbackFailed) start()
            }
            setOnCompletionListener {
                position = 0
                playWhenReady = false
                NexLog.i("Gallery", "action=playVideo mediaId=${entry.id} stage=completed")
            }
            setOnErrorListener { _, what, extra ->
                reportPlaybackFailure("stage=failed what=$what extra=$extra")
                true
            }
            try {
                setVideoURI(Uri.fromFile(File(entry.filePath)))
            } catch (failure: Exception) {
                reportPlaybackFailure("stage=failed reason=${failure.javaClass.simpleName}")
            }
        }
    }
    DisposableEffect(videoView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!playbackFailed) {
                    position = videoView.currentPosition; playWhenReady = videoView.isPlaying; videoView.pause()
                }
                Lifecycle.Event.ON_RESUME -> if (playWhenReady && !playbackFailed) videoView.start()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(factory = { videoView }, modifier = Modifier.fillMaxSize(), onRelease = {
            it.setOnPreparedListener(null)
            it.setOnCompletionListener(null)
            it.setOnErrorListener(null)
            it.setMediaController(null)
            it.stopPlayback()
        })
        if (playbackFailed) Text(stringResource(R.string.gallery_video_failed), Modifier.padding(NexBoxSpacing.screenPadding))
    }
}
