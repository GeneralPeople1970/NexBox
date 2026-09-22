package com.nexbox.app.view.apps

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nexbox.app.R
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import top.niunaijun.blackbox.core.system.user.BUserInfo

@Composable
fun UserActionsDialog(user: BUserInfo, busy: Boolean, onDismiss: () -> Unit,
    onRename: (String) -> Unit, onDelete: () -> Unit) {
    val displayName = user.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.user_prefix, user.id)
    var mode by rememberSaveable(user.id, user.createTime) { mutableStateOf("menu") }
    var name by rememberSaveable(user.id, user.createTime) { mutableStateOf(displayName) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (mode == "delete") stringResource(R.string.user_delete) else displayName) },
        text = {
            when (mode) {
                "rename" -> OutlinedTextField(value = name,
                    onValueChange = { if (!busy && it.length <= 32) name = it }, enabled = !busy,
                    singleLine = true, label = { Text(stringResource(R.string.user_name)) })
                "delete" -> Text(stringResource(R.string.user_delete_warning, displayName))
                else -> Column {
                    TextButton(enabled = !busy, onClick = { if (!busy) mode = "rename" }) {
                        Text(stringResource(R.string.user_rename))
                    }
                    TextButton(enabled = !busy, onClick = { if (!busy) mode = "delete" }) {
                        Text(stringResource(R.string.user_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            if (mode != "menu") TextButton(enabled = !busy && (mode != "rename" || name.isNotBlank()),
                onClick = { if (!busy) {
                    if (mode == "delete") onDelete() else if (name.isNotBlank()) onRename(name.trim())
                } }) {
                Text(stringResource(if (mode == "delete") R.string.user_delete else R.string.done))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { if (!busy) onDismiss() }) {
            Text(stringResource(R.string.cancel))
        } }
    )
}
