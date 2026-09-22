package com.nexbox.app.view.setting

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.nexbox.app.R
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.usesMiuix
import com.nexbox.app.util.NexLog
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.extra.LocalWindowListPopupState
import top.yukonga.miuix.kmp.extra.WindowListPopup

/** Native menus in both skins, anchored to the top-right filter action. */
@Composable
internal fun LogLevelMenu(selected: NexLog.Level?, onSelect: (NexLog.Level?) -> Unit) {
    val expanded = remember { mutableStateOf(false) }
    val levels = remember { listOf(null) + NexLog.Level.entries }
    val labels = levels.map { logLevelLabel(it) }
    val selection = levels.indexOf(selected)
    val description = stringResource(R.string.logs_filter_action)
    val select: (Int) -> Unit = { index ->
        if (expanded.value) {
            expanded.value = false
            onSelect(levels[index])
        }
    }
    Box {
        // The complete selected level is repeated below the session heading. Keeping the
        // app-bar action compact leaves room for translated titles and larger font scales.
        IconButton(onClick = { expanded.value = !expanded.value },
            modifier = Modifier.testTag("logs-filter").semantics {
                contentDescription = description
                stateDescription = labels[selection]
            }) {
            Icon(Icons.Default.FilterList, contentDescription = null,
                tint = if (selected == null) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary)
        }
        if (usesMiuix()) {
            WindowListPopup(show = expanded, alignment = PopupPositionProvider.Align.End,
                onDismissRequest = { expanded.value = false }) {
                val dismiss = LocalWindowListPopupState.current
                Box(Modifier.selectableGroup(), propagateMinConstraints = true) {
                    ListPopupColumn {
                        labels.forEachIndexed { index, label ->
                            val choose = { select(index); dismiss() }
                            Box(Modifier.testTag("logs-level-$index")
                                .selectable(selection == index, role = Role.RadioButton, onClick = choose)
                                .semantics { contentDescription = label }, propagateMinConstraints = true) {
                                Box(Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false },
                                    propagateMinConstraints = true) {
                                    DropdownImpl(text = label, optionSize = labels.size,
                                        isSelected = selection == index, index = index,
                                        onSelectedIndexChange = { choose() })
                                }
                            }
                        }
                    }
                }
            }
        } else {
            DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false },
                modifier = Modifier.selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { select(index) },
                        modifier = Modifier.testTag("logs-level-$index").semantics {
                            role = Role.RadioButton
                            contentDescription = label
                            this.selected = selection == index
                        },
                        trailingIcon = {
                            if (selection == index) Icon(Icons.Default.Check, contentDescription = null)
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun logLevelLabel(level: NexLog.Level?): String = stringResource(when (level) {
    null -> R.string.logs_filter_all
    NexLog.Level.VERBOSE -> R.string.logs_level_verbose
    NexLog.Level.DEBUG -> R.string.logs_level_debug
    NexLog.Level.INFO -> R.string.logs_level_information
    NexLog.Level.WARN -> R.string.logs_level_warning
    NexLog.Level.ERROR -> R.string.logs_level_error
})

@Composable
internal fun logLevelColor(level: NexLog.Level): Color = when (level) {
    NexLog.Level.VERBOSE, NexLog.Level.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    NexLog.Level.INFO -> MaterialTheme.colorScheme.primary
    // Miuix's bridged tertiary is a container-like secondary, not a text accent:
    // on its light log surface it is indistinguishable from the background.
    NexLog.Level.WARN -> if (usesMiuix()) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.tertiary
    NexLog.Level.ERROR -> MaterialTheme.colorScheme.error
}
