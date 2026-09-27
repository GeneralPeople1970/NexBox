package com.nexbox.app.view.setting

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nexbox.app.R
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.AppManager
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxNavRow
import com.nexbox.app.ui.components.Switch
import com.nexbox.core.NexBoxCore
import com.nexbox.core.fake.device.DeviceSpoofManager
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reusable settings group; the parent owns scrolling and navigation. */
@Composable
fun RuntimeSettings() {
    var isHideRoot by remember { mutableStateOf(NexBoxCore.get().isHideRoot) }
    var isAutoFreeze by remember { mutableStateOf(AppFreezeManager.isGlobalAutoFreezeEnabled()) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isEsimEnabled by remember { mutableStateOf<Boolean?>(null) }
    var esimBusy by remember { mutableStateOf(false) }
    var esimLoadAttempt by remember { mutableStateOf(0) }

    LaunchedEffect(esimLoadAttempt) {
        esimBusy = true
        try {
            isEsimEnabled = withContext(Dispatchers.IO) { DeviceSpoofManager.initializeGlobalEsimSpoofSetting() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            NexLog.e("DeviceProfile", "action=loadGlobalEsim", failure)
            Toast.makeText(context, R.string.device_esim_setting_failed, Toast.LENGTH_SHORT).show()
        } finally {
            esimBusy = false
        }
    }

    Column {
        NexBoxCard {
            NexBoxNavRow(
                icon = Icons.Default.Security,
                title = stringResource(id = R.string.hide_root),
                subtitle = stringResource(id = R.string.hide_root_summary),
                trailing = {
                    Switch(
                        checked = isHideRoot,
                        onCheckedChange = { checked ->
                            isHideRoot = checked
                            // 该值由 ClientConfiguration.isHideRoot() 读取，供 Bcore 做隐藏检测
                            AppManager.mNexBoxLoader.invalidHideRoot(checked)
                        }
                    )
                }
            )
            NexBoxNavRow(
                icon = Icons.Default.AcUnit,
                title = stringResource(id = R.string.auto_freeze_title),
                subtitle = stringResource(id = R.string.auto_freeze_summary),
                trailing = {
                    Switch(
                        checked = isAutoFreeze,
                        onCheckedChange = { checked ->
                            isAutoFreeze = checked
                            AppFreezeManager.setGlobalAutoFreezeEnabled(checked)
                        }
                    )
                }
            )
            NexBoxNavRow(
                icon = Icons.Default.SimCard,
                title = stringResource(R.string.device_spoofing_esim),
                subtitle = stringResource(R.string.device_spoofing_esim_summary),
                showDivider = false,
                onClick = if (isEsimEnabled == null && !esimBusy) ({ esimLoadAttempt++ }) else null,
                trailing = {
                    Switch(
                        checked = isEsimEnabled == true,
                        enabled = isEsimEnabled != null && !esimBusy,
                        onCheckedChange = { checked ->
                            if (!esimBusy) {
                                esimBusy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { DeviceSpoofManager.setGlobalEsimSpoofEnabled(checked) }
                                        isEsimEnabled = checked
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        NexLog.e("DeviceProfile", "action=saveGlobalEsim", failure)
                                        Toast.makeText(context, R.string.device_esim_setting_failed, Toast.LENGTH_SHORT).show()
                                    } finally {
                                        esimBusy = false
                                    }
                                }
                            }
                        }
                    )
                }
            )
        }
    }
}
