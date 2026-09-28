package com.nexbox.app.view.gallery

import android.content.ClipData
import android.content.Intent
import android.content.pm.ResolveInfo
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexbox.app.R
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.ListItem
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nexbox.core.NexBoxCore
import com.nexbox.core.media.NexBoxMediaEntry

private data class GalleryShareTarget(val userId: Int, val generation: Long, val userName: String, val info: ResolveInfo, val label: String)

/** Chooses the recipient, not the gallery's owner: media is identical for every group. */
@Composable
internal fun GallerySharingDialog(entries: List<NexBoxMediaEntry>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targets by remember(entries) { mutableStateOf<List<GalleryShareTarget>?>(null) }
    var dispatching by remember { mutableStateOf(false) }
    val baseIntent = remember(entries) { galleryShareIntent(entries) }
    val userChanges by UsersRepository.changes.collectAsStateWithLifecycle()
    LaunchedEffect(entries, userChanges) {
        val operation = NexLog.operation("Gallery", "resolveShareTargets", "library=shared count=${entries.size}")
        try {
            targets = withContext(Dispatchers.IO) {
                val resolved = linkedMapOf<String, GalleryShareTarget>()
                val types = linkedSetOf(baseIntent.type.orEmpty(), "*/*")
                NexBoxCore.get().users.orEmpty().forEach { user ->
                    types.forEach { mime ->
                        val query = Intent(baseIntent).apply { type = mime }
                        NexBoxCore.getBPackageManager().queryIntentActivities(query, 0, mime, user.id).orEmpty()
                            .filter { it.activityInfo?.exported == true && it.activityInfo.enabled }
                            .forEach { info ->
                                val label = runCatching { info.loadLabel(NexBoxCore.getPackageManager()).toString() }
                                    .getOrDefault(info.activityInfo.packageName)
                                val key = "${user.id}/${info.activityInfo.packageName}/${info.activityInfo.name}"
                                resolved[key] = GalleryShareTarget(user.id, user.createTime, UsersRepository.displayName(user), info, label)
                            }
                    }
                }
                resolved.values.sortedWith(compareBy<GalleryShareTarget> { it.label.lowercase() }.thenBy { it.userId })
            }
            operation.finish(detail = "targetCount=${targets?.size}")
        } catch (cancelled: CancellationException) {
            operation.fail(cancelled)
            throw cancelled
        } catch (failure: Exception) {
            operation.fail(failure)
            targets = emptyList()
        }
    }
    AlertDialog(
        onDismissRequest = { if (!dispatching) onDismiss() },
        contentScrollable = false,
        title = { Text(stringResource(R.string.gallery_share)) },
        text = {
            if (targets == null || dispatching) CircularProgressIndicator()
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item(key = "system-share") {
                    ListItem(headlineContent = { Text(stringResource(R.string.gallery_other_apps)) },
                        modifier = Modifier.clickable {
                            val operation = NexLog.operation("Gallery", "shareToSystem", "count=${entries.size}")
                            try {
                                context.startActivity(Intent.createChooser(baseIntent, context.getString(R.string.gallery_share)))
                                // Launching the chooser does not prove that another app received the media.
                                operation.finish(detail = "chooserLaunched=true recipientCompletion=unconfirmed")
                                onDismiss()
                            } catch (failure: Exception) {
                                operation.fail(failure)
                                Toast.makeText(context, R.string.nexbox_gallery_share_failed, Toast.LENGTH_SHORT).show()
                            }
                        })
                }
                items(targets.orEmpty(), key = { "${it.userId}/${it.info.activityInfo.packageName}/${it.info.activityInfo.name}" }) { target ->
                    ListItem(headlineContent = { Text(target.label) },
                        supportingContent = { Text(target.userName,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.clickable {
                            dispatching = true
                            scope.launch {
                                val operation = NexLog.operation("Gallery", "shareToGuest",
                                    "userId=${target.userId} generation=${target.generation} count=${entries.size}")
                                try {
                                    withContext(Dispatchers.IO) {
                                        check(NexBoxCore.get().users.orEmpty().any { it.id == target.userId && it.createTime == target.generation }) {
                                            "The recipient group changed"
                                        }
                                        val info = target.info.activityInfo
                                        val intent = Intent(baseIntent).apply {
                                            setClassName(info.packageName, info.name)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        NexBoxCore.get().startActivity(intent, target.userId)
                                    }
                                    operation.finish(detail = "launchRequested=true recipientCompletion=unconfirmed")
                                    onDismiss()
                                } catch (cancelled: CancellationException) {
                                    operation.fail(cancelled)
                                    throw cancelled
                                } catch (failure: Exception) {
                                    operation.fail(failure)
                                    Toast.makeText(context, R.string.nexbox_gallery_share_failed, Toast.LENGTH_SHORT).show()
                                } finally { dispatching = false }
                            }
                        })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !dispatching) { Text(stringResource(R.string.cancel)) } }
    )
}

internal fun galleryShareIntent(entries: List<NexBoxMediaEntry>): Intent {
    require(entries.isNotEmpty())
    val mimeTypes = entries.map { it.mimeType ?: if (it.isVideo) "video/*" else "image/*" }.distinct()
    val mime = when {
        mimeTypes.size == 1 -> mimeTypes.single()
        mimeTypes.all { it.startsWith("image/") } -> "image/*"
        mimeTypes.all { it.startsWith("video/") } -> "video/*"
        else -> "*/*"
    }
    // Both host and cloned recipients receive a URI owned by NexBox, never a synthetic
    // content://media id which could refer to a different image in the real gallery.
    val uris = ArrayList(entries.map { it.privateUri })
    return Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = mime
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.single()) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = ClipData.newRawUri("NexBox media", uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
