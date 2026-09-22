package com.nexbox.app.view.setting

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Security
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nexbox.app.R
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.AppManager
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxNavRow
import com.nexbox.app.ui.components.Switch
import top.niunaijun.blackbox.BlackBoxCore

/** Reusable settings group; the parent owns scrolling and navigation. */
@Composable
fun RuntimeSettings() {
    var isHideRoot by remember { mutableStateOf(BlackBoxCore.get().isHideRoot) }
    var isAutoFreeze by remember { mutableStateOf(AppFreezeManager.isGlobalAutoFreezeEnabled()) }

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
                showDivider = false,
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
        }
    }
}
