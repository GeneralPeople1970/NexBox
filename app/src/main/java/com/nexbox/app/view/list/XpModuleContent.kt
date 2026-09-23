package com.nexbox.app.view.list

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexbox.app.R
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.ui.components.*
import top.niunaijun.blackbox.entity.pm.ModuleLoadState
import java.text.DateFormat
import java.util.Date

internal enum class XpModuleState { UNSUPPORTED, RESTART, DISABLED, NO_SCOPE, FAILED, LOADED, WAITING }

internal fun moduleState(module: XpModuleBean, reports: List<ModuleLoadState>): XpModuleState {
    val alive = reports.filter { it.processAlive }
    return when {
        !module.supported -> XpModuleState.UNSUPPORTED
        alive.any { it.restartRequired } -> XpModuleState.RESTART
        !module.isEnabled -> XpModuleState.DISABLED
        module.targets.isEmpty() -> XpModuleState.NO_SCOPE
        alive.any { !it.loaded } -> XpModuleState.FAILED
        alive.any { it.loaded } -> XpModuleState.LOADED
        else -> XpModuleState.WAITING
    }
}

@Composable
private fun ModuleStatus(module: XpModuleBean, reports: List<ModuleLoadState>) {
    val state = moduleState(module, reports)
    val label = when (state) {
        XpModuleState.UNSUPPORTED -> R.string.xp_unsupported
        XpModuleState.RESTART -> R.string.xp_report_restart
        XpModuleState.DISABLED -> R.string.xp_disabled
        XpModuleState.NO_SCOPE -> R.string.xp_choose_scope
        XpModuleState.FAILED -> R.string.xp_report_failed
        XpModuleState.LOADED -> R.string.xp_loaded_short
        XpModuleState.WAITING -> R.string.xp_waiting
    }
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
        color = if (state in listOf(XpModuleState.UNSUPPORTED, XpModuleState.FAILED)) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.primary)
}

@Composable
internal fun XpModuleRow(module: XpModuleBean, reports: List<ModuleLoadState>, enabled: Boolean,
                         onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    NexBoxCard {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onOpen).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ModuleIcon(module, Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(module.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (module.modern) R.string.xp_modern_type else R.string.xp_legacy_type)
                        + " · " + module.versionName.orEmpty(), style = MaterialTheme.typography.bodySmall)
                ModuleStatus(module, reports)
                Text(stringResource(R.string.xp_scope_count, module.targets.size), style = MaterialTheme.typography.bodySmall)
            }
            val toggleLabel = stringResource(R.string.xp_enable_named, module.name)
            Switch(checked = module.isEnabled, onCheckedChange = onToggle, enabled = enabled && (module.supported || module.isEnabled),
                modifier = Modifier.semantics { contentDescription = toggleLabel })
            Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun XpModuleDetails(module: XpModuleBean, reports: List<ModuleLoadState>, enabled: Boolean,
    onToggle: (Boolean) -> Unit, onScope: () -> Unit, onConfigure: () -> Unit, onStop: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NexBoxCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModuleIcon(module, Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Text(module.name, style = MaterialTheme.typography.titleLarge)
                        Text(module.packageName, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(if (module.modern) R.string.xp_modern_type else R.string.xp_legacy_type)
                                + " · " + module.versionName.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                }
                module.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                ModuleStatus(module, reports)
                if (!module.supported) Text(module.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.xp_enable_module), Modifier.weight(1f))
                    Switch(module.isEnabled, onToggle, enabled = enabled && (module.supported || module.isEnabled))
                }
            }
        }
        NexBoxCard {
            ListItem(headlineContent = { Text(stringResource(R.string.xp_scope_edit)) },
                supportingContent = { Text(stringResource(R.string.xp_scope_count, module.targets.size)) },
                trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                modifier = Modifier.clickable(enabled = enabled && module.supported, onClick = onScope))
            TextButton(onClick = onConfigure, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.xp_configure))
            }
            TextButton(onClick = onStop, enabled = enabled && (module.targets.isNotEmpty() || reports.any { it.processAlive }),
                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.xp_stop_targets)) }
        }
        NexBoxSectionHeader(stringResource(R.string.xp_reports_heading))
        Text(stringResource(R.string.xp_report_explanation), style = MaterialTheme.typography.bodySmall)
        if (reports.isEmpty()) Text(stringResource(R.string.xp_not_loaded), style = MaterialTheme.typography.bodyMedium)
        reports.forEach { report ->
            NexBoxCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(report.processName.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(when {
                        !report.processAlive -> R.string.xp_report_previous
                        report.restartRequired -> R.string.xp_report_restart
                        report.loaded -> R.string.xp_report_loaded
                        else -> R.string.xp_report_failed
                    }), color = if (!report.loaded && report.processAlive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(report.timestamp)),
                        style = MaterialTheme.typography.labelSmall)
                    Text(report.detail.orEmpty(), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ModuleIcon(module: XpModuleBean, modifier: Modifier) {
    if (module.icon != null) AsyncImage(model = module.icon, contentDescription = null, modifier = modifier)
    else Icon(Icons.Default.Extension, contentDescription = null, modifier = modifier,
        tint = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun XpModulePicker(modules: List<XpModuleBean>, host: Boolean, onDismiss: () -> Unit, onPick: (XpModuleBean) -> Unit) {
    val search = rememberNexBoxSearchState()
    val query = search.query
    val filtered = modules.filter { it.name.contains(query, true) || it.packageName.contains(query, true) }
    AlertDialog(onDismissRequest = onDismiss, searchState = search,
        title = { Text(stringResource(if (host) R.string.xp_import_host else R.string.xp_import_existing)) }, text = {
            Column(Modifier.dismissSearchFocusOnBlankTap(search)) {
                NexBoxSearchField(search, stringResource(R.string.xp_search_modules))
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    if (filtered.isEmpty()) item { Text(stringResource(if (modules.isEmpty()) R.string.xp_no_modules_found else R.string.xp_no_matches), Modifier.padding(vertical = 16.dp)) }
                    items(filtered, key = { it.packageName }) { module ->
                        ListItem(headlineContent = { Text(module.name) }, supportingContent = {
                            Column { Text(module.packageName)
                                Text(stringResource(if (module.modern) R.string.xp_modern_type else R.string.xp_legacy_type))
                                if (host && module.installed) Text(stringResource(R.string.xp_update_existing), color = MaterialTheme.colorScheme.primary)
                                if (!module.supported) Text(module.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                            }
                        }, modifier = Modifier.clickable(enabled = module.supported) { onPick(module) })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

/** A full page keeps long app lists and search usable; leaving a changed draft is explicit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun XpScopeScreen(module: XpModuleBean, apps: List<XpModuleRepository.TargetApp>, enableOnSave: Boolean,
    busy: Boolean, error: String?, onBack: () -> Unit, onSave: (Set<String>) -> Unit) {
    val available = apps.filter { !module.staticScope || it.packageName in module.recommendedScope }
    val allowed = available.map { it.packageName }.toSet()
    var selected by rememberSaveable(module.packageName, module.userId) { mutableStateOf(ArrayList(module.targets.intersect(allowed))) }
    val search = rememberNexBoxSearchState(module.packageName, module.userId)
    val query = search.query
    var discard by rememberSaveable { mutableStateOf(false) }
    val dirty = selected.toSet() != module.targets.intersect(allowed)
    fun leave() { if (!busy) { if (dirty) discard = true else onBack() } }
    BackHandler { leave() }
    Scaffold(modifier = Modifier.dismissSearchFocusOnBlankTap(search), topBar = {
        Column {
            NexBoxTopAppBar(title = stringResource(R.string.xp_scope_edit), onBack = { leave() })
            NexBoxSearchField(search, stringResource(R.string.xp_search_apps),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    },
        bottomBar = {
            Surface { Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.xp_scope_count, selected.size), Modifier.weight(1f))
                Button(onClick = { onSave(selected.toSet().intersect(allowed)) }, enabled = !busy && (!enableOnSave || selected.any { it in allowed })) {
                    Text(stringResource(if (enableOnSave) R.string.xp_save_enable else R.string.xp_save_scope))
                }
            } }
        }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(module.name, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.xp_scope_hint), style = MaterialTheme.typography.bodySmall)
                if (module.staticScope) Text(stringResource(R.string.xp_static_scope), style = MaterialTheme.typography.bodySmall)
                if (enableOnSave && selected.isEmpty()) Text(stringResource(R.string.xp_choose_scope), color = MaterialTheme.colorScheme.primary)
                if (busy) CircularProgressIndicator()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (module.recommendedScope.any { it in allowed }) TextButton(enabled = !busy, onClick = {
                        selected = ArrayList(selected.toSet() + module.recommendedScope.intersect(allowed))
                    }) { Text(stringResource(R.string.xp_select_recommended)) }
                    TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { selected = arrayListOf() }) {
                        Text(stringResource(R.string.xp_clear_selection))
                    }
                }
            }
            val filtered = available.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
                .sortedWith(compareByDescending<XpModuleRepository.TargetApp> { it.packageName in module.recommendedScope }.thenBy { it.label.lowercase() })
            if (filtered.isEmpty()) item { NexBoxEmptyState(message = stringResource(if (available.isEmpty()) R.string.xp_no_targets else R.string.xp_no_matches)) }
            items(filtered, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                if (usesMiuix()) {
                    NexBoxChoiceRow(app.label, checked, onClick = {
                        selected = ArrayList(if (!checked) selected + app.packageName else selected - app.packageName)
                    }, enabled = !busy, role = Role.Checkbox,
                        supporting = app.packageName + if (app.packageName in module.recommendedScope)
                            " · " + stringResource(R.string.xp_recommended) else "")
                } else ListItem(headlineContent = { Text(app.label) }, supportingContent = {
                    Column {
                        Text(app.packageName)
                        if (app.packageName in module.recommendedScope) Text(stringResource(R.string.xp_recommended), color = MaterialTheme.colorScheme.primary)
                    }
                }, trailingContent = { Checkbox(checked, onCheckedChange = null, enabled = !busy) },
                    modifier = Modifier.toggleable(checked, enabled = !busy, role = Role.Checkbox) { value ->
                        selected = ArrayList(if (value) selected + app.packageName else selected - app.packageName)
                    })
            }
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.xp_discard_title)) }, text = { Text(stringResource(R.string.xp_discard_message)) },
        confirmButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.xp_discard)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.cancel)) } })
}
