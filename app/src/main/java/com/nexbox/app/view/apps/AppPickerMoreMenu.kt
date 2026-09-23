package com.nexbox.app.view.apps

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.nexbox.app.R
import com.nexbox.app.data.AppPickerOptions
import com.nexbox.app.data.AppPickerSort
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.NexBoxShapes
import com.nexbox.app.ui.theme.miuixChoiceLabelStyle
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.extra.LocalWindowListPopupState
import top.yukonga.miuix.kmp.extra.WindowListPopup

@Composable
internal fun AppPickerMoreMenu(
    options: AppPickerOptions,
    update: ((AppPickerOptions) -> AppPickerOptions) -> Unit,
    onOpen: () -> Unit = {}
) {
    val expanded = remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    val miuix = usesMiuix()
    val menu: @Composable (() -> Unit) -> Unit = { dismiss ->
        if (sorting) {
            PickerMenuLink(stringResource(R.string.app_picker_sort), back = true, onClick = { sorting = false })
            AppPickerSort.entries.forEach { sort ->
                PickerMenuOption(stringResource(sort.label()), options.sort == sort, false,
                    Modifier.testTag("app-picker-sort-${sort.name}")) {
                    update { it.copy(sort = sort) }
                    expanded.value = false
                    dismiss()
                }
            }
        } else {
            PickerMenuLink(stringResource(R.string.app_picker_sort), Modifier.testTag("app-picker-sort"),
                onClick = { sorting = true })
            PickerMenuOption(stringResource(R.string.app_picker_reverse), options.reverse, true,
                Modifier.testTag("app-picker-reverse")) { update { it.copy(reverse = !it.reverse) } }
            PickerMenuOption(stringResource(R.string.app_picker_show_package), options.showPackageName, true,
                Modifier.testTag("app-picker-show-package")) { update { it.copy(showPackageName = !it.showPackageName) } }
            PickerMenuOption(stringResource(R.string.app_picker_show_system), options.showSystemApps, true,
                Modifier.testTag("app-picker-show-system")) { update { it.copy(showSystemApps = !it.showSystemApps) } }
        }
    }
    Box {
        IconButton(onClick = { onOpen(); sorting = false; expanded.value = !expanded.value },
            modifier = Modifier.size(NexBoxSpacing.touchTarget).testTag("app-picker-more")) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.app_picker_more))
        }
        if (miuix) {
            WindowListPopup(show = expanded, alignment = PopupPositionProvider.Align.End,
                onDismissRequest = { expanded.value = false }) {
                val dismiss = LocalWindowListPopupState.current
                ListPopupColumn {
                    Column(Modifier.widthIn(min = 240.dp, max = 360.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.xs)) { menu(dismiss) }
                }
            }
        } else {
            DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false },
                modifier = Modifier.selectableGroup()) { menu { expanded.value = false } }
        }
    }
}

@Composable
private fun PickerMenuLink(label: String, modifier: Modifier = Modifier, back: Boolean = false, onClick: () -> Unit) {
    val leading: (@Composable () -> Unit)? = if (back) {{ Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }} else null
    val trailing: (@Composable () -> Unit)? = if (!back) {{ Icon(Icons.Default.ChevronRight, null) }} else null
    // WindowListPopup asks its content for intrinsic size. BasicComponent/ListItem performs a
    // custom measurement which cannot accept that unbounded intrinsic pass; a plain row can.
    if (usesMiuix()) Row(modifier.fillMaxWidth().clip(NexBoxShapes.choice)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = NexBoxSpacing.touchTarget)
        .padding(horizontal = NexBoxSpacing.choiceHorizontalPadding, vertical = NexBoxSpacing.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
        leading?.invoke()
        Text(label, Modifier.weight(1f), style = miuixChoiceLabelStyle(true))
        trailing?.invoke()
    }
    else DropdownMenuItem(text = { Text(label) }, leadingIcon = leading, trailingIcon = trailing,
        onClick = onClick, modifier = modifier)
}

@Composable
private fun PickerMenuOption(label: String, checked: Boolean, toggle: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (usesMiuix()) NexBoxChoiceRow(label, checked, onClick, modifier,
        role = if (toggle) Role.Checkbox else Role.RadioButton)
    else DropdownMenuItem(text = { Text(label) }, onClick = onClick,
        modifier = modifier.semantics {
            role = if (toggle) Role.Checkbox else Role.RadioButton
            if (toggle) toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            else selected = checked
        }, trailingIcon = { Box(Modifier.size(NexBoxSpacing.xxl)) { if (checked) Icon(Icons.Default.Check, null) } })
}

private fun AppPickerSort.label(): Int = when (this) {
    AppPickerSort.NAME -> R.string.app_picker_sort_name
    AppPickerSort.PACKAGE_NAME -> R.string.app_picker_sort_package
    AppPickerSort.APK_SIZE -> R.string.app_picker_sort_size
    AppPickerSort.FIRST_INSTALL_TIME -> R.string.app_picker_sort_first_install
    AppPickerSort.LAST_UPDATE_TIME -> R.string.app_picker_sort_last_update
}
