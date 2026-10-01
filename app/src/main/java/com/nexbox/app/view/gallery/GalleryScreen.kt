package com.nexbox.app.view.gallery

import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nexbox.app.ui.navigation.rememberPageRefreshLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.nexbox.app.R
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.FloatingActionButton
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.LinearProgressIndicator
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxEmptyStateArrangement
import com.nexbox.app.ui.components.NexBoxPullToRefresh
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Surface
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.NexLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nexbox.core.media.NexBoxMediaContract
import com.nexbox.core.media.NexBoxMediaEntry

/** Host-only management UI; guests reach the same private library through MediaStore. */
@Composable
fun GalleryScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val refreshLifecycle = rememberPageRefreshLifecycle()
    val model: GalleryViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    var confirmDelete by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<List<NexBoxMediaEntry>>(emptyList()) }
    val preview = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        NexLog.i("Gallery", "action=previewResult resultCode=${it.resultCode}")
        model.refresh()
    }
    // Android Photo Picker, OEM system fallback, then ACTION_OPEN_DOCUMENT on older systems.
    // This never enumerates the real gallery or asks for broad storage access.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        NexLog.i("Gallery", "action=systemPickerResult count=${it.size} cancelled=${it.isEmpty()}")
        model.importMedia(it)
    }

    BackHandler(enabled = state.busy || state.selecting) { if (!state.busy) model.endSelection() }
    DisposableEffect(refreshLifecycle, model) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) model.refresh() }
        refreshLifecycle.addObserver(observer)
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = model.refresh()
        }
        context.contentResolver.registerContentObserver(
            NexBoxMediaContract.buildPrivateCollectionUri(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, NexBoxMediaContract.SHARED_USER_ID),
            true, contentObserver)
        onDispose {
            refreshLifecycle.removeObserver(observer)
            context.contentResolver.unregisterContentObserver(contentObserver)
        }
    }
    LaunchedEffect(state.failureMessage) {
        state.failureMessage?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); model.consumeFailure() }
    }

    Scaffold(
        topBar = {
            NexBoxTopAppBar(
                title = if (state.selecting) stringResource(R.string.gallery_selected_count, state.selected.size)
                    else stringResource(R.string.nexbox_gallery_title),
                onBack = if (state.busy) null else if (state.selecting) model::endSelection else onBack,
                actions = {
                    if (state.selecting) {
                        TextButton(onClick = model::selectAll, enabled = !state.busy) {
                            Text(stringResource(if (state.selected.size == state.entries.size) R.string.gallery_clear_selection else R.string.gallery_select_all))
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (!state.selecting && !state.busy) {
                FloatingActionButton(onClick = {
                    val operation = NexLog.operation("Gallery", "openSystemPicker")
                    try {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        operation.finish(detail = "pickerLaunched=true")
                    }
                    catch (failure: Exception) {
                        operation.fail(failure)
                        Toast.makeText(context, R.string.nexbox_gallery_import_failed, Toast.LENGTH_SHORT).show()
                    }
                }) { Icon(Icons.Default.Add, stringResource(R.string.gallery_add_media)) }
            }
        },
        bottomBar = {
            if (state.selecting) {
                Surface {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(NexBoxSpacing.md), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { sharing = state.entries.filter { it.id in state.selected } }, enabled = !state.busy && state.selected.isNotEmpty()) {
                            Icon(Icons.Default.Share, null, Modifier.padding(end = NexBoxSpacing.sm))
                            Text(stringResource(R.string.gallery_share))
                        }
                        TextButton(onClick = { confirmDelete = true }, enabled = !state.busy && state.selected.isNotEmpty()) {
                            Icon(Icons.Default.Delete, null, Modifier.padding(end = NexBoxSpacing.sm), tint = MaterialTheme.colorScheme.error)
                            Text(stringResource(R.string.nexbox_gallery_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    ) { padding ->
        val emptyContent = state.entries.isEmpty()
        val emptyArrangement = emptyContent && (state.loadFailed || !state.loading)
        NexBoxPullToRefresh(refreshing = state.loading, onRefresh = model::refresh,
            enabled = !state.busy, modifier = Modifier.fillMaxSize().padding(padding)) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(128.dp), state = gridState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = NexBoxSpacing.screenPadding, top = NexBoxSpacing.screenPadding,
                    end = NexBoxSpacing.screenPadding, bottom = if (state.selecting || emptyContent) NexBoxSpacing.screenPadding else 96.dp),
                horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm),
                verticalArrangement = if (emptyArrangement) {
                    NexBoxEmptyStateArrangement(setOf(if (state.busy) 1 else 0), NexBoxSpacing.sm)
                } else Arrangement.spacedBy(NexBoxSpacing.sm)
            ) {
                if (state.busy) item(key = "progress", span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = { state.processed.toFloat() / state.total.coerceAtLeast(1) })
                }
                if (state.loadFailed) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                    NexBoxEmptyState(message = stringResource(R.string.gallery_load_failed), action = {
                        TextButton(onClick = model::refresh) { Text(stringResource(R.string.nexbox_gallery_refresh)) }
                    })
                }
                if (!state.loading && !state.loadFailed && state.entries.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    NexBoxEmptyState(message = stringResource(R.string.gallery_empty_hint))
                }
                items(state.entries, key = { it.id }) { entry ->
                    val selected = entry.id in state.selected
                    NexBoxCard(modifier = Modifier.combinedClickable(
                        enabled = !state.busy, onLongClickLabel = stringResource(R.string.gallery_select),
                        onLongClick = { model.toggleSelection(entry.id) },
                        onClick = {
                            if (state.selecting) model.toggleSelection(entry.id)
                            else {
                                val operation = NexLog.operation("Gallery", "openPreview", "mediaId=${entry.id}")
                                try {
                                    preview.launch(NexBoxGalleryPreviewActivity.intentFor(context, entry.id))
                                    operation.finish(detail = "previewLaunched=true")
                                } catch (failure: Exception) {
                                    operation.fail(failure)
                                    Toast.makeText(context, R.string.gallery_preview_failed, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)) {
                            GalleryThumbnail(entry, Modifier.fillMaxSize())
                            if (entry.isVideo) Icon(Icons.Default.PlayArrow, stringResource(R.string.nexbox_gallery_video_badge),
                                Modifier.align(Alignment.BottomEnd).padding(NexBoxSpacing.sm), tint = androidx.compose.ui.graphics.Color.White)
                            if (state.selecting) {
                                Box(modifier = Modifier.align(Alignment.TopEnd).padding(NexBoxSpacing.sm)) {
                                    Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        stringResource(if (selected) R.string.gallery_selected else R.string.gallery_select),
                                        Modifier.size(28.dp), tint = if (selected) MaterialTheme.colorScheme.primary else Color.White)
                                }
                            }
                        }
                        Text(entry.displayName.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(NexBoxSpacing.sm))
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.gallery_delete_count, state.selected.size)) },
            text = { Text(stringResource(R.string.gallery_delete_message)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; model.deleteSelected() }) { Text(stringResource(R.string.nexbox_gallery_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (sharing.isNotEmpty()) GallerySharingDialog(sharing, onDismiss = { sharing = emptyList() })
}

@Composable
private fun GalleryThumbnail(entry: NexBoxMediaEntry, modifier: Modifier) {
    if (!entry.isVideo) {
        var failureReported by remember(entry.id, entry.filePath, entry.dateModified, entry.size) { mutableStateOf(false) }
        AsyncImage(model = File(entry.filePath), contentDescription = entry.displayName, modifier = modifier,
            contentScale = ContentScale.Crop, onError = {
                if (!failureReported) {
                    failureReported = true
                    NexLog.w("Gallery", "action=thumbnail mediaId=${entry.id} kind=image reason=${it.result.throwable.javaClass.simpleName}")
                }
            })
        return
    }
    val thumbnail by produceState<Bitmap?>(null, entry.filePath, entry.dateModified, entry.size) {
        value = withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(entry.filePath, MediaStore.Images.Thumbnails.MINI_KIND)
                    .also { if (it == null) NexLog.w("Gallery", "action=thumbnail mediaId=${entry.id} kind=video reason=unavailable") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                NexLog.w("Gallery", "action=thumbnail mediaId=${entry.id} kind=video reason=${failure.javaClass.simpleName}")
                null
            }
        }
    }
    thumbnail?.let { Image(it.asImageBitmap(), entry.displayName, modifier = modifier, contentScale = ContentScale.Crop) }
}
