package com.nexbox.app.view.setting

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexbox.app.R
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.HorizontalDivider
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.LocalSettingsLayout
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.NexBoxSearchField
import com.nexbox.app.ui.components.rememberNexBoxSearchState
import com.nexbox.app.ui.components.dismissSearchFocusOnBlankTap
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Surface
import com.nexbox.app.ui.components.Switch
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.components.usesMiuix
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.LocalNexBoxExtendedColors
import com.nexbox.app.util.LogSettings
import com.nexbox.app.util.NexLog
import com.nexbox.app.util.newestLogsFirst
import com.nexbox.app.util.searchLogs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val entries by NexLog.entries.collectAsStateWithLifecycle()
    val settings by NexLog.settings.collectAsStateWithLifecycle()
    val storageError by NexLog.storageError.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    fun reportSaveResult(saved: Boolean) {
        if (!saved) Toast.makeText(context, R.string.logs_settings_failed, Toast.LENGTH_SHORT).show()
    }
    fun export(diagnostics: Boolean) {
        if (exporting) return
        val snapshot = entries.toList()
        exporting = true
        NexLog.i("Diagnostics", "action=export diagnostics=$diagnostics snapshotEntries=${snapshot.size}")
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    if (diagnostics) NexLog.exportDiagnosticsForShare() else NexLog.exportForShare(snapshot)
                } ?: error("Log export unavailable")
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = if (diagnostics) "application/zip" else "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("NexBox logs", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, context.getString(R.string.logs_share_title)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                NexLog.e("Diagnostics", "action=export diagnostics=$diagnostics failed", error)
                Toast.makeText(context, R.string.logs_export_failed, Toast.LENGTH_SHORT).show()
            } finally { exporting = false }
        }
    }
    LogScreenContent(
        entries = entries,
        settings = settings,
        onRecordingChange = { reportSaveResult(NexLog.setRecordingEnabled(it)) },
        onAdbChange = { reportSaveResult(NexLog.setAdbEnabled(it)) },
        onClear = { reportSaveResult(NexLog.clear()) },
        onExportDiagnostics = { export(true) },
        storageError = storageError,
        exporting = exporting,
        onExport = { export(false) },
        onBack = onBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogScreenContent(
    entries: List<NexLog.Entry>,
    settings: LogSettings,
    onRecordingChange: (Boolean) -> Unit,
    onAdbChange: (Boolean) -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    exporting: Boolean = false,
    onExportDiagnostics: (() -> Unit)? = null,
    storageError: String? = null,
    onBack: () -> Unit = {}
) {
    var minLevel by rememberSaveable { mutableStateOf<NexLog.Level?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val search = rememberNexBoxSearchState()
    val query = search.query
    val visible = remember(entries, minLevel, query) { entries.newestLogsFirst(minLevel).searchLogs(query) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val actionsEnabled = entries.isNotEmpty() && !exporting
    val clearEnabled = !exporting && (entries.isNotEmpty() || onExportDiagnostics != null)

    Scaffold(modifier = Modifier.testTag("logs-screen").dismissSearchFocusOnBlankTap(search), topBar = {
        Column {
            NexBoxTopAppBar(
                title = stringResource(R.string.logs_title),
                onBack = onBack,
                actions = { LogLevelMenu(minLevel) { minLevel = it } }
            )
            NexBoxSearchField(search, stringResource(R.string.logs_search),
                Modifier.padding(horizontal = NexBoxSpacing.screenPadding, vertical = NexBoxSpacing.sm),
                maxQueryLength = 160, testTag = "logs-search")
        }
    }) { innerPadding ->
        // A single scrolling surface stays usable in landscape and at large font scales.
        // Stable entry IDs retain the reading position when new logs arrive.
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).testTag("logs-list"),
            contentPadding = PaddingValues(NexBoxSpacing.screenPadding)
        ) {
            item(key = "controls", contentType = "controls") {
                CompositionLocalProvider(LocalSettingsLayout provides true) {
                    NexBoxCard {
                        LogSwitchRow(
                            title = stringResource(R.string.logs_recording_title),
                            summary = stringResource(R.string.logs_recording_summary),
                            checked = settings.recordingEnabled,
                            tag = "logs-recording-switch",
                            onCheckedChange = onRecordingChange
                        )
                        HorizontalDivider(Modifier.padding(horizontal = NexBoxSpacing.cardPadding))
                        LogSwitchRow(
                            title = stringResource(R.string.logs_adb_title),
                            summary = stringResource(R.string.logs_adb_summary),
                            checked = settings.adbEnabled,
                            tag = "logs-adb-switch",
                            onCheckedChange = onAdbChange
                        )
                        if (settings.adbEnabled) {
                            SelectionContainer {
                                Text(
                                    text = "adb logcat -s ${NexLog.LOGCAT_TAG}",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = NexBoxSpacing.cardPadding,
                                        end = NexBoxSpacing.cardPadding, bottom = NexBoxSpacing.cardPadding)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.logs_scope_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = NexBoxSpacing.sm, bottom = NexBoxSpacing.sectionGap)
                )
                storageError?.let { detail ->
                    Text(stringResource(R.string.logs_storage_error, detail),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = NexBoxSpacing.md).testTag("logs-storage-error"))
                }
                onExportDiagnostics?.let { exportDiagnostics ->
                    TextButton(onClick = exportDiagnostics, enabled = !exporting,
                        modifier = Modifier.testTag("logs-export-diagnostics")) {
                        Text(stringResource(R.string.logs_export_diagnostics))
                    }
                    Text(stringResource(R.string.logs_diagnostics_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = NexBoxSpacing.md))
                }
            }
            item(key = "toolbar", contentType = "toolbar") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.logs_session_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onExport, enabled = actionsEnabled,
                        modifier = Modifier.testTag("logs-export")) {
                        Text(stringResource(if (exporting) R.string.logs_exporting else R.string.logs_export))
                    }
                    IconButton(onClick = { confirmClear = true }, enabled = clearEnabled,
                        modifier = Modifier.testTag("logs-clear").semantics {
                            // Miuix IconButton removes its click action when disabled, but does
                            // not expose Disabled. Retain an explicit accessible state here.
                            if (!clearEnabled) disabled()
                        }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.logs_clear),
                            tint = if (clearEnabled) MaterialTheme.colorScheme.onSurfaceVariant
                                else LocalNexBoxExtendedColors.current.disabledContent)
                    }
                }
                Text(
                    text = stringResource(
                        if (settings.recordingEnabled) R.string.logs_recording_status else R.string.logs_stopped_status,
                        visible.size, entries.size
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("logs-status")
                )
                Text(
                    text = if (minLevel == null) stringResource(R.string.logs_filter_hint)
                        else stringResource(R.string.logs_filter_threshold, logLevelLabel(minLevel!!)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = NexBoxSpacing.xs, bottom = NexBoxSpacing.md)
                )
            }
            if (visible.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    val filteredOut = entries.isNotEmpty()
                    NexBoxEmptyState(
                        message = stringResource(when {
                            filteredOut && query.isNotBlank() -> R.string.logs_search_empty
                            filteredOut -> R.string.logs_filtered_empty
                            !settings.recordingEnabled -> R.string.logs_recording_off
                            else -> R.string.logs_empty
                        }),
                        supporting = stringResource(when {
                            filteredOut && query.isNotBlank() -> R.string.logs_search_hint
                            filteredOut -> R.string.logs_filtered_empty_hint
                            !settings.recordingEnabled -> R.string.logs_recording_off_hint
                            else -> R.string.logs_empty_hint
                        }),
                        action = when {
                            filteredOut -> {{ TextButton(onClick = { minLevel = null; search.close() }) {
                                Text(stringResource(R.string.logs_reset_filter))
                            } }}
                            !settings.recordingEnabled -> {{ TextButton(onClick = { onRecordingChange(true) }) {
                                Text(stringResource(R.string.logs_enable_recording))
                            } }}
                            else -> null
                        }
                    )
                }
            } else {
                items(visible, key = { it.id }, contentType = { "log" }) { entry ->
                    LogEntryRow(entry, timeFormat.format(Date(entry.timeMillis)))
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.logs_clear_title)) },
            text = { Text(stringResource(R.string.logs_clear_message)) },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() },
                modifier = Modifier.testTag("logs-confirm-clear")) { Text(stringResource(R.string.logs_clear)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun LogSwitchRow(title: String, summary: String, checked: Boolean, tag: String, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(NexBoxSpacing.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.md)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.xs)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LogEntryRow(entry: NexLog.Entry, time: String) {
    Surface(color = if (usesMiuix()) MaterialTheme.colorScheme.surfaceContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().testTag("log-entry-${entry.id}").padding(NexBoxSpacing.md),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.xs)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
                Text(logLevelLabel(entry.level), color = logLevelColor(entry.level),
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(time, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.xs)) {
                    Text(entry.tag, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    entry.origin?.let { origin ->
                        Text(origin.label(), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                    }
                    Text(entry.message, style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
    }
    HorizontalDivider()
}
