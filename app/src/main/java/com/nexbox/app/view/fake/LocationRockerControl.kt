package com.nexbox.app.view.fake

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nexbox.app.R
import com.nexbox.app.data.LocationRockerSettings
import com.nexbox.app.data.RockerPreferences
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class LocationRockerUi(val open: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberLocationRockerControl(lifecycle: Lifecycle): LocationRockerUi {
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<RockerPreferences?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle, reload) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            LocationRockerSettings.changes.collectLatest {
                try { settings = withContext(Dispatchers.IO) { LocationRockerSettings.read() }; failed = false }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { settings = null; failed = true; NexLog.w("LocationRocker", "action=readPanel stage=failed", failure) }
            }
        }
    }
    fun save(update: (RockerPreferences) -> RockerPreferences) {
        if (settings == null || saving) return
        saving = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { LocationRockerSettings.update(update) }
                settings = result.preferences; failed = !result.saved || !result.refreshNotified
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { failed = true; NexLog.w("LocationRocker", "action=savePanel stage=failed", failure) }
            finally { saving = false }
        }
    }
    if (shown) ModalBottomSheet(onDismissRequest = { shown = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(NexBoxSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
            Text(stringResource(R.string.location_joystick), style = MaterialTheme.typography.titleLarge)
            if (failed) {
                Text(stringResource(R.string.location_joystick_save_failed), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = {
                    if (settings == null) reload++ else save { it }
                }, enabled = !saving) { Text(stringResource(R.string.location_retry)) }
            }
            val current = settings
            if (current == null) {
                if (!failed) CircularProgressIndicator()
            } else {
                ListItem(headlineContent = { Text(stringResource(R.string.rocker_enable)) }, trailingContent = {
                    Switch(current.enabled, { value -> save { it.copy(enabled = value) } }, enabled = !saving)
                })
                Text(stringResource(R.string.rocker_movement_speed), style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(5f to R.string.rocker_walk, 10f to R.string.rocker_run, 20f to R.string.rocker_cycle).forEach { (speed, label) ->
                        TextButton(onClick = { save { it.copy(speedKmh = speed) } }, enabled = !saving) {
                            Text(stringResource(label) + if (current.speedKmh == speed) " ✓" else "")
                        }
                    }
                }
                RockerSettingSlider(current.speedKmh, .5f..50f, !saving,
                    stringResource(R.string.rocker_custom_speed, current.speedKmh)) { value -> save { it.copy(speedKmh = value) } }
                ListItem(headlineContent = { Text(stringResource(R.string.rocker_auto_lock)) }, trailingContent = {
                    Switch(current.autoLock, { value -> save { it.copy(autoLock = value) } }, enabled = !saving)
                })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(2, 3, 5).forEach { seconds ->
                        TextButton(onClick = { save { it.copy(lockSeconds = seconds) } }, enabled = !saving && current.autoLock) {
                            Text(stringResource(R.string.rocker_lock_seconds, seconds) + if (seconds == current.lockSeconds) " ✓" else "")
                        }
                    }
                }
                Text(stringResource(R.string.rocker_appearance), style = MaterialTheme.typography.titleMedium)
                RockerSettingSlider(current.sizeDp.toFloat(), 96f..180f, !saving,
                    stringResource(R.string.rocker_size, current.sizeDp)) { value -> save { it.copy(sizeDp = value.roundToInt()) } }
                RockerSettingSlider(current.opacity, .3f..1f, !saving,
                    stringResource(R.string.rocker_opacity, (current.opacity * 100).roundToInt())) { value -> save { it.copy(opacity = value) } }
                TextButton(onClick = { save { it.copy(baseX = .75f, baseY = .45f, positionRevision = it.positionRevision + 1) } }, enabled = !saving) {
                    Text(stringResource(R.string.rocker_reset_position))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    return LocationRockerUi { shown = true }
}

@Composable
private fun RockerSettingSlider(value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean,
    title: String, onSave: (Float) -> Unit) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Text(title, style = MaterialTheme.typography.bodyMedium)
    if (usesMiuix()) top.yukonga.miuix.kmp.basic.Slider(value = draft, onValueChange = { draft = it },
        enabled = enabled, valueRange = range, onValueChangeFinished = { onSave(draft) })
    else androidx.compose.material3.Slider(value = draft, onValueChange = { draft = it }, enabled = enabled,
        valueRange = range, onValueChangeFinished = { onSave(draft) })
}
