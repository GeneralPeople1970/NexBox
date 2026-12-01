package com.nexbox.app.view.install

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexbox.app.R
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ApkCloneImportScreen(
    state: ApkCloneImportState,
    onConfirmTarget: () -> Unit,
    onCancelTargetConfirmation: () -> Unit,
    onConfirmNewUser: () -> Unit,
    onSkipDuplicate: () -> Unit,
    onClose: () -> Unit
) {
    BackHandler(enabled = state.awaitingTargetConfirmation, onBack = onCancelTargetConfirmation)
    BackHandler(enabled = state.busy) {
        if (state.pendingPackageName != null) onSkipDuplicate()
    }
    Scaffold(topBar = {
        NexBoxTopAppBar(
            title = stringResource(R.string.apk_install_share_label),
            onBack = if (state.busy) null else onClose
        )
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(NexBoxSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.lg)
        ) {
            item {
                Text(
                    stringResource(when {
                        state.completed -> R.string.apk_clone_import_complete
                        state.awaitingTargetConfirmation -> R.string.apk_clone_import_target_hint
                        state.pendingPackageName != null -> R.string.apk_clone_import_waiting
                        else -> R.string.apk_install_importing
                    }),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            state.target?.takeUnless { state.awaitingTargetConfirmation }?.let { target ->
                item { Text(rememberTargetDisplayName(target)) }
            }
            item {
                Text(stringResource(R.string.apk_clone_import_summary,
                    state.successful, state.skipped, state.failures.size))
            }
            if (state.busy) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.md)) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp,
                            progress = { state.processed.toFloat() / state.total.coerceAtLeast(1) })
                        Text(stringResource(R.string.appearance_import_progress, state.processed, state.total),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(state.failures, key = { it.itemNumber }) { failure ->
                Text(stringResource(R.string.apk_clone_import_failure, failure.itemNumber, stringResource(failure.message)),
                    color = MaterialTheme.colorScheme.error)
            }
            if (state.completed) {
                item { Button(onClick = onClose) { Text(stringResource(R.string.done)) } }
            }
        }
    }

    if (state.awaitingTargetConfirmation) {
        val target = checkNotNull(state.target)
        val targetName = rememberTargetDisplayName(target)
        val targetLabel = if (target.createTime == 0L) {
            stringResource(R.string.apk_clone_import_new_target, targetName)
        } else targetName
        AlertDialog(
            onDismissRequest = onCancelTargetConfirmation,
            title = { Text(stringResource(R.string.apk_clone_import_target_title)) },
            text = { Text(stringResource(R.string.apk_clone_import_target_message, state.total, targetLabel)) },
            confirmButton = {
                TextButton(onClick = onConfirmTarget) { Text(stringResource(R.string.apk_clone_import_confirm_target)) }
            },
            dismissButton = {
                TextButton(onClick = onCancelTargetConfirmation) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    state.pendingPackageName?.let { packageName ->
        val targetName = state.target?.let { target -> rememberTargetDisplayName(target) }
            ?: stringResource(R.string.user_prefix, 0)
        AlertDialog(
            onDismissRequest = onSkipDuplicate,
            title = { Text(stringResource(R.string.clone_new_user_title)) },
            text = {
                Text(stringResource(R.string.apk_clone_import_duplicate_message, packageName,
                    targetName))
            },
            confirmButton = {
                TextButton(onClick = onConfirmNewUser) { Text(stringResource(R.string.clone_create)) }
            },
            dismissButton = {
                TextButton(onClick = onSkipDuplicate) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun rememberTargetDisplayName(target: CloneTarget): String {
    val changes by UsersRepository.changes.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales.toLanguageTags()
    val fallback = stringResource(R.string.user_prefix, target.userId)
    val name by produceState(fallback, target.userId, target.createTime, changes, locale) {
        value = try {
            withContext(Dispatchers.IO) {
                if (target.createTime <= 0L) {
                    fallback
                } else {
                    UsersRepository.users()
                        .firstOrNull { it.id == target.userId && it.createTime == target.createTime }
                        ?.let { user -> UsersRepository.displayName(user) }
                        ?: fallback
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            NexLog.w("Users", "action=readDisplayName userId=${target.userId} generation=${target.createTime}", error)
            fallback
        }
    }
    return name
}
