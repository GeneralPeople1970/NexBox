package com.nexbox.app.view.gallery

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.nexbox.app.R
import com.nexbox.app.util.NexLog
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.LinearProgressIndicator
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Surface
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxSpacing
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.media.BlackBoxMediaEntry
import top.niunaijun.blackbox.media.BlackBoxMediaStore

/** The same gallery content is used by navigation and by external-share return paths. */
@Composable
fun GalleryScreen(userId: Int = 0, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    var entries by remember(userId) { mutableStateOf<List<BlackBoxMediaEntry>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(true) }
    var error by remember(userId) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var firstResume by remember { mutableStateOf(true) }
    var openingGuest by remember { mutableStateOf(false) }
    val preview = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (firstResume) firstResume = false else refresh++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(userId, refresh) {
        val operation = NexLog.operation("Gallery", "load", "userId=$userId")
        loading = true
        try {
            entries = withContext(Dispatchers.IO) {
                BlackBoxMediaStore.rescanUser(userId)
                BlackBoxMediaStore.listMediaEntries(userId)
            }
            error = null
            operation.finish(detail = "count=${entries.size}")
        } catch (e: CancellationException) {
            operation.fail(e)
            throw e
        } catch (e: Exception) {
            operation.fail(e)
            error = e.localizedMessage ?: e.javaClass.simpleName
        } finally {
            loading = false
        }
    }

    Scaffold(topBar = {
        NexBoxTopAppBar(title = stringResource(R.string.nexbox_gallery_title), onBack = onBack, actions = {
            IconButton(onClick = { refresh++ }, enabled = !loading) {
                Icon(Icons.Default.Refresh, stringResource(R.string.nexbox_gallery_refresh))
            }
            IconButton(enabled = !openingGuest, onClick = {
                openingGuest = true
                scope.launch {
                    try {
                        val opened = withContext(Dispatchers.IO) { NexBoxGuestGalleryInstaller.launch(context, userId) }
                        if (!opened) Toast.makeText(context, R.string.nexbox_gallery_open_guest_failed, Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        NexLog.e("Gallery", "action=openGuest userId=$userId", e)
                        Toast.makeText(context, R.string.nexbox_gallery_open_guest_failed, Toast.LENGTH_SHORT).show()
                    } finally {
                        openingGuest = false
                    }
                }
            }) {
                Icon(Icons.Default.PhotoLibrary, stringResource(R.string.nexbox_gallery_open_guest))
            }
        })
    }) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(152.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                top = padding.calculateTopPadding() + NexBoxSpacing.screenPadding,
                end = padding.calculateEndPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                bottom = padding.calculateBottomPadding() + NexBoxSpacing.screenPadding
            ),
            horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.md),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.md)
        ) {
            item(key = "gallery-profile", span = { GridItemSpan(maxLineSpan) }) {
                Text(NexBoxGalleryUserPicker.subtitleForUser(userId), style = MaterialTheme.typography.titleMedium)
            }
            if (loading) item(key = "gallery-loading", span = { GridItemSpan(maxLineSpan) }) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            error?.let { message ->
                item(key = "gallery-error", span = { GridItemSpan(maxLineSpan) }) {
                    NexBoxEmptyState(message = stringResource(R.string.load_failed, message), action = {
                        TextButton(onClick = { refresh++ }) { Text(stringResource(R.string.nexbox_gallery_refresh)) }
                    })
                }
            }
            if (!loading && error == null && entries.isEmpty()) {
                item(key = "gallery-empty", span = { GridItemSpan(maxLineSpan) }) {
                    NexBoxEmptyState(message = stringResource(R.string.nexbox_gallery_empty))
                }
            }
            items(entries, key = { "$userId:${it.id}" }) { entry ->
                NexBoxCard(modifier = Modifier.clickable {
                    preview.launch(NexBoxGalleryPreviewActivity.intentFor(context, userId, entry.id))
                }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)) {
                        GalleryThumbnail(entry, Modifier.fillMaxSize())
                        if (entry.isVideo) {
                            Surface(modifier = Modifier.align(Alignment.TopEnd).padding(NexBoxSpacing.sm),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Icon(Icons.Default.PlayArrow, stringResource(R.string.nexbox_gallery_video_badge),
                                    Modifier.padding(NexBoxSpacing.xs))
                            }
                        }
                    }
                    Text(entry.displayName.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(NexBoxSpacing.md))
                }
            }
        }
    }
}

@Composable
private fun GalleryThumbnail(entry: BlackBoxMediaEntry, modifier: Modifier) {
    if (!entry.isVideo) {
        AsyncImage(model = File(entry.filePath), contentDescription = entry.displayName,
            modifier = modifier, contentScale = ContentScale.Crop)
        return
    }
    val thumbnail by produceState<Bitmap?>(null, entry.filePath, entry.dateModified) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(entry.filePath, MediaStore.Images.Thumbnails.MINI_KIND)
            }.onFailure { NexLog.w("Gallery", "action=thumbnail mediaId=${entry.id}", it) }.getOrNull()
        }
    }
    thumbnail?.let {
        Image(it.asImageBitmap(), entry.displayName, modifier = modifier, contentScale = ContentScale.Crop)
    }
}
