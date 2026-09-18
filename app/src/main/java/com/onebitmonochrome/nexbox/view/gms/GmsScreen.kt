package com.onebitmonochrome.nexbox.view.gms

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.bean.GmsBean
import com.onebitmonochrome.nexbox.data.GmsRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GmsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { GmsRepository() }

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
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.gms_manager), fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(id = R.string.enable_gms_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(userGmsList, key = { it.userID }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = stringResource(id = R.string.user_prefix, item.userID),
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = if (item.isInstalledGms) stringResource(id = R.string.auto_freeze_toggle_on)
                                    else stringResource(id = R.string.auto_freeze_toggle_off)
                                )
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (item.hasGmsTraces) {
                                        OutlinedButton(
                                            onClick = {
                                                pendingDialogUser = item
                                                dialogType = "wipe"
                                            }
                                        ) {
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
    }

    // Action Confirmation Dialog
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
