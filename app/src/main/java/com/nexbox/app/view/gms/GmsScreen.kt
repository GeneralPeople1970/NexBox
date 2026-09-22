package com.nexbox.app.view.gms

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.nexbox.app.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import com.nexbox.app.ui.components.ListItem
import androidx.compose.material3.MaterialTheme
import com.nexbox.app.ui.components.OutlinedButton
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Switch
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexbox.app.R
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.data.GmsRepository
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.theme.NexBoxSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GmsScreen(
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { GmsRepository() }
    val listState = rememberLazyListState()
    val layoutDirection = LocalLayoutDirection.current

    var userGmsList by remember { mutableStateOf<List<GmsBean>>(emptyList()) }
    var pendingDialogUser by remember { mutableStateOf<GmsBean?>(null) }
    var dialogType by remember { mutableStateOf("") } // "enable", "disable", "wipe"

    fun refreshList() {
        scope.launch {
            userGmsList = repo.getGmsInstalledListSync()
        }
    }

    LaunchedEffect(Unit) {
        refreshList()
    }

    Scaffold(
        topBar = {
            NexBoxTopAppBar(
                title = stringResource(id = R.string.gms_manager),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                top = innerPadding.calculateTopPadding() + NexBoxSpacing.screenPadding,
                end = innerPadding.calculateEndPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                bottom = innerPadding.calculateBottomPadding() + NexBoxSpacing.screenPadding
            ),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.md)
        ) {
            item(key = "gms-hint") {
                NexBoxCard {
                    Text(
                        text = stringResource(id = R.string.enable_gms_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(NexBoxSpacing.cardPadding)
                    )
                }
            }
            if (userGmsList.isEmpty()) {
                item(key = "gms-empty") {
                    NexBoxEmptyState(message = stringResource(id = R.string.empty_no_profile))
                }
            }
            items(userGmsList, key = { it.userID }) { item ->
                NexBoxCard(containerColor = MaterialTheme.colorScheme.surface) {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = stringResource(id = R.string.user_prefix, item.userID),
                                style = MaterialTheme.typography.titleSmall
                            )
                        },
                        supportingContent = {
                            Text(
                                text = if (item.isInstalledGms) stringResource(id = R.string.gms_state_enabled)
                                else stringResource(id = R.string.gms_state_disabled)
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (item.hasGmsTraces) {
                                    OutlinedButton(onClick = {
                                        pendingDialogUser = item
                                        dialogType = "wipe"
                                    }) {
                                        Text(text = stringResource(id = R.string.wipe_gms))
                                    }
                                }
                                Switch(
                                    checked = item.isInstalledGms,
                                    onCheckedChange = { checked ->
                                        pendingDialogUser = item
                                        dialogType = if (checked) "enable" else "disable"
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    if (pendingDialogUser != null) {
        val user = pendingDialogUser!!
        when (dialogType) {
            "enable" -> {
                AlertDialog(
                    onDismissRequest = { pendingDialogUser = null },
                    title = { Text(text = stringResource(id = R.string.enable_gms)) },
                    text = {
                        Text(
                            text = stringResource(id = R.string.enable_gms_hint) + "\n\n" +
                                    stringResource(id = R.string.enable_gms_warning)
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                pendingDialogUser = null
                                repo.installGms(user.userID)
                                Toast.makeText(context, context.getString(R.string.install_success), Toast.LENGTH_SHORT).show()
                                refreshList()
                            }
                        ) {
                            Text(text = stringResource(id = R.string.done))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDialogUser = null }) {
                            Text(text = stringResource(id = R.string.cancel))
                        }
                    }
                )
            }
            "disable" -> {
                AlertDialog(
                    onDismissRequest = { pendingDialogUser = null },
                    title = { Text(text = stringResource(id = R.string.disable_gms)) },
                    text = { Text(text = stringResource(id = R.string.disable_gms_hint)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                pendingDialogUser = null
                                repo.uninstallGms(user.userID)
                                Toast.makeText(context, context.getString(R.string.uninstall_success), Toast.LENGTH_SHORT).show()
                                refreshList()
                            }
                        ) {
                            Text(text = stringResource(id = R.string.done))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDialogUser = null }) {
                            Text(text = stringResource(id = R.string.cancel))
                        }
                    }
                )
            }
            "wipe" -> {
                AlertDialog(
                    onDismissRequest = { pendingDialogUser = null },
                    title = { Text(text = stringResource(id = R.string.wipe_gms)) },
                    text = { Text(text = stringResource(id = R.string.wipe_gms_hint)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                pendingDialogUser = null
                                repo.clearGmsData(user.userID)
                                Toast.makeText(context, context.getString(R.string.clear_success), Toast.LENGTH_SHORT).show()
                                refreshList()
                            }
                        ) {
                            Text(text = stringResource(id = R.string.done))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDialogUser = null }) {
                            Text(text = stringResource(id = R.string.cancel))
                        }
                    }
                )
            }
        }
    }
}
