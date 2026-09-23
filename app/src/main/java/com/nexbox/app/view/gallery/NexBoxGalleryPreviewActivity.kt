package com.nexbox.app.view.gallery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.nexbox.app.R
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.ListItem
import com.nexbox.app.ui.components.nexBoxGlassChrome
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.OutlinedButton
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxAlpha
import com.nexbox.app.ui.theme.NexBoxAppearanceHost
import com.nexbox.app.ui.theme.NexBoxShapes
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.toast
import com.nexbox.app.util.NexLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.media.BlackBoxMediaEntry
import top.niunaijun.blackbox.media.BlackBoxMediaStore

class NexBoxGalleryPreviewActivity : ComponentActivity() {
    private val userId by lazy { intent.getIntExtra(EXTRA_USER_ID, 0) }
    private val mediaId by lazy { intent.getLongExtra(EXTRA_MEDIA_ID, -1L) }
    private var currentEntry by mutableStateOf<BlackBoxMediaEntry?>(null)
    private var busy by mutableStateOf(false)
    private var shareTargets by mutableStateOf<List<ResolveInfo>>(emptyList())
    private var pendingShareIntent: Intent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // A native video SurfaceView cannot provide a reliable backdrop. The saved setting
            // remains intact, while this window's chrome uses the active theme's solid surfaces.
            NexBoxAppearanceHost(glassAllowed = currentEntry?.isVideo != true) {
                GalleryPreviewContent(
                    entry = currentEntry,
                    userId = userId,
                    busy = busy,
                    onBack = { finish() },
                    onShare = ::shareInsideBlackBox,
                    onOpenGuest = ::openGuestGallery,
                    onDelete = ::deleteEntry
                )
                val targetListState = rememberLazyListState()
                if (shareTargets.isNotEmpty()) {
                    AlertDialog(
                        onDismissRequest = { shareTargets = emptyList(); pendingShareIntent = null },
                        title = { Text(stringResource(R.string.nexbox_gallery_share_to_app)) },
                        text = {
                            LazyColumn(state = targetListState, modifier = Modifier.heightIn(max = 360.dp)) {
                                items(shareTargets, key = { "${it.activityInfo.packageName}/${it.activityInfo.name}" }) { target ->
                                    ListItem(headlineContent = { Text(resolveLabel(target)) },
                                        modifier = Modifier.clickable {
                                            val shareIntent = pendingShareIntent
                                            shareTargets = emptyList()
                                            pendingShareIntent = null
                                            if (shareIntent != null) startShareTarget(shareIntent, target)
                                        })
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { shareTargets = emptyList(); pendingShareIntent = null }) {
                                Text(stringResource(R.string.cancel))
                            }
                        }
                    )
                }
            }
        }
        loadEntry()
    }

    private fun loadEntry() {
        busy = true
        lifecycleScope.launch {
            val operation = NexLog.operation("Gallery", "loadEntry", "userId=$userId mediaId=$mediaId")
            try {
                currentEntry = withContext(Dispatchers.IO) { BlackBoxMediaStore.getEntry(userId, mediaId) }
                operation.finish(currentEntry != null)
                if (currentEntry == null) {
                    toast(R.string.nexbox_gallery_item_missing)
                    finish()
                }
            } catch (e: CancellationException) {
                operation.fail(e)
                throw e
            } catch (e: Exception) {
                operation.fail(e)
                toast(R.string.nexbox_gallery_item_missing)
                finish()
            } finally {
                busy = false
            }
        }
    }

    private fun deleteEntry() {
        val entry = currentEntry ?: return
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val operation = NexLog.operation("Gallery", "deleteEntry", "userId=$userId mediaId=$mediaId")
            try {
                val deleted = withContext(Dispatchers.IO) { BlackBoxMediaStore.delete(userId, entry.privateUri, null, null) > 0 }
                operation.finish(deleted)
                if (deleted) {
                    setResult(RESULT_OK)
                    finish()
                } else toast(R.string.nexbox_gallery_delete_failed)
            } catch (e: CancellationException) {
                operation.fail(e)
                throw e
            } catch (e: Exception) {
                operation.fail(e)
                toast(R.string.nexbox_gallery_delete_failed)
            } finally {
                busy = false
            }
        }
    }

    private fun openGuestGallery() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) { NexBoxGuestGalleryInstaller.launch(this@NexBoxGalleryPreviewActivity, userId) }
                if (!opened) toast(R.string.nexbox_gallery_open_guest_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NexLog.e("Gallery", "action=openGuest userId=$userId", e)
                toast(R.string.nexbox_gallery_open_guest_failed)
            } finally {
                busy = false
            }
        }
    }

    private fun shareInsideBlackBox() {
        val entry = currentEntry ?: return
        if (busy) return
        val mimeType = entry.mimeType ?: if (entry.isVideo) "video/*" else "image/*"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, entry.publicUri)
            clipData = ClipData.newUri(contentResolver, entry.displayName ?: "media", entry.publicUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        busy = true
        lifecycleScope.launch {
            val operation = NexLog.operation("Gallery", "resolveShareTargets", "userId=$userId mediaId=$mediaId mime=$mimeType")
            try {
                val targets = withContext(Dispatchers.IO) { findShareTargets(shareIntent, mimeType) }
                operation.finish(targets.isNotEmpty(), "targetCount=${targets.size}")
                if (targets.isEmpty()) toast(R.string.nexbox_gallery_share_no_targets)
                else {
                    pendingShareIntent = shareIntent
                    shareTargets = targets
                }
            } catch (e: CancellationException) {
                operation.fail(e)
                throw e
            } catch (e: Exception) {
                operation.fail(e)
                toast(R.string.nexbox_gallery_share_failed)
            } finally {
                busy = false
            }
        }
    }

    private fun findShareTargets(baseIntent: Intent, mimeType: String): List<ResolveInfo> {
        val candidateTypes = linkedSetOf(mimeType, if (mimeType.startsWith("video/")) "video/*" else "image/*", "*/*")
        val byComponent = linkedMapOf<String, ResolveInfo>()
        candidateTypes.forEach { type ->
            val intent = Intent(baseIntent).apply { this.type = type }
            BlackBoxCore.getBPackageManager().queryIntentActivities(intent, 0, type, userId).orEmpty()
                .filter { it.activityInfo != null }
                .forEach { resolveInfo ->
                    val info = resolveInfo.activityInfo
                    byComponent["${info.packageName}/${info.name}"] = resolveInfo
                }
        }
        return byComponent.values.sortedBy { resolveLabel(it).lowercase() }
    }

    private fun startShareTarget(baseIntent: Intent, target: ResolveInfo) {
        val info = target.activityInfo ?: return
        val intent = Intent(baseIntent).apply {
            setClassName(info.packageName, info.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            NexLog.i("Gallery", "action=shareToGuest stage=dispatch userId=$userId mediaId=$mediaId targetPackage=${info.packageName} activity=${info.name}")
            BlackBoxCore.get().startActivity(intent, userId)
            NexLog.i("Gallery", "action=shareToGuest stage=dispatched userId=$userId mediaId=$mediaId")
        } catch (e: Exception) {
            NexLog.e("Gallery", "action=shareToGuest userId=$userId mediaId=$mediaId", e)
            toast(R.string.nexbox_gallery_share_failed)
        }
    }

    private fun resolveLabel(resolveInfo: ResolveInfo): String = try {
        resolveInfo.loadLabel(BlackBoxCore.getPackageManager()).toString()
    } catch (e: Exception) {
        resolveInfo.activityInfo?.packageName ?: getString(R.string.nexbox_gallery_share_to_app)
    }

    companion object {
        private const val EXTRA_USER_ID = "extra_user_id"
        private const val EXTRA_MEDIA_ID = "extra_media_id"

        fun intentFor(context: Context, userId: Int, mediaId: Long): Intent =
            Intent(context, NexBoxGalleryPreviewActivity::class.java)
                .putExtra(EXTRA_USER_ID, userId)
                .putExtra(EXTRA_MEDIA_ID, mediaId)
    }
}

@Composable
private fun GalleryPreviewContent(
    entry: BlackBoxMediaEntry?,
    userId: Int,
    busy: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenGuest: () -> Unit,
    onDelete: () -> Unit
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = busy) { }
    Scaffold(
        topBar = { NexBoxTopAppBar(title = stringResource(R.string.nexbox_gallery_title), onBack = if (busy) null else onBack) },
        bottomBar = {
            if (entry != null) {
                // 走共享的玻璃入口：此前这里直接调用，绕过了 LocalGlassAllowed 门控，
                // 且用了与导航栏不同的圆角。宿主窗口的 glassAllowed 现已生效。
                Box(Modifier.fillMaxWidth().nexBoxGlassChrome(
                    MaterialTheme.colorScheme.surface, NexBoxShapes.chromeEdge)) {
                    Column(Modifier.navigationBarsPadding().padding(NexBoxSpacing.screenPadding),
                        verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
                        Text(entry.displayName.orEmpty(), style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(NexBoxGalleryUserPicker.subtitleForUser(userId), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onShare, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.nexbox_gallery_share_to_app))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = onOpenGuest, enabled = !busy, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.nexbox_gallery_open_guest))
                            }
                            IconButton(onClick = { confirmDelete = true }, enabled = !busy) {
                                Icon(Icons.Default.Delete, stringResource(R.string.nexbox_gallery_delete),
                                    tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (entry != null) {
                if (entry.isVideo) {
                    GalleryVideo(entry, Modifier.fillMaxSize().padding(padding))
                } else {
                    // Full-bleed media supplies the backdrop; the unfiltered image remains fully visible
                    // inside the safe content area, so the controls never hide part of the photo.
                    AsyncImage(File(entry.filePath), null, Modifier.fillMaxSize().alpha(NexBoxAlpha.mediaBackdrop),
                        contentScale = ContentScale.Crop)
                    AsyncImage(File(entry.filePath), entry.displayName, Modifier.fillMaxSize().padding(padding),
                        contentScale = ContentScale.Fit)
                }
            }
            if (busy) CircularProgressIndicator()
        }
    }
    if (confirmDelete && entry != null) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.nexbox_gallery_delete)) },
            text = { Text(entry.displayName.orEmpty()) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.done)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun GalleryVideo(entry: BlackBoxMediaEntry, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var position by rememberSaveable(entry.id) { mutableIntStateOf(0) }
    var playWhenReady by rememberSaveable(entry.id) { mutableStateOf(true) }
    val videoView = remember(entry.filePath) {
        VideoView(context).apply {
            setMediaController(MediaController(context).also { it.setAnchorView(this) })
            setOnPreparedListener {
                if (position > 0) seekTo(position)
                if (playWhenReady) start()
            }
            setOnCompletionListener { position = 0; playWhenReady = false }
            setVideoURI(Uri.fromFile(File(entry.filePath)))
        }
    }
    DisposableEffect(videoView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    position = videoView.currentPosition
                    playWhenReady = videoView.isPlaying
                    videoView.pause()
                }
                Lifecycle.Event.ON_RESUME -> if (playWhenReady) videoView.start()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    AndroidView(factory = { videoView }, modifier = modifier, onRelease = {
        it.setMediaController(null)
        it.stopPlayback()
    })
}
