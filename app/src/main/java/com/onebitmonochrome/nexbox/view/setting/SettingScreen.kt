package com.onebitmonochrome.nexbox.view.setting

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.niunaijun.blackbox.BlackBoxCore
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.app.AppFreezeManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingScreen(
    onNavigateToDeviceSpoofing: () -> Unit = {},
    onNavigateToFakeLocation: () -> Unit = {},
    onNavigateToGms: () -> Unit = {},
    onNavigateToXpModules: () -> Unit = {},
    onNavigateToGallery: () -> Unit = {}
) {
    val context = LocalContext.current

    var isHideRoot by remember { mutableStateOf(BlackBoxCore.get().isHideRoot) }
    var isAutoFreeze by remember { mutableStateOf(AppFreezeManager.isGlobalAutoFreezeEnabled()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.setting), fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Container Sandbox & Virtualization Features
            Text(
                text = stringResource(id = R.string.setting),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.nav_device_spoofing)) },
                        supportingContent = { Text(text = stringResource(id = R.string.device_spoofing_summary)) },
                        leadingContent = { Icon(imageVector = Icons.Default.PhoneAndroid, contentDescription = null) },
                        trailingContent = { Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { onNavigateToDeviceSpoofing() }
                    )

                    HorizontalDivider()

                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.nav_fake_location)) },
                        leadingContent = { Icon(imageVector = Icons.Default.LocationOn, contentDescription = null) },
                        trailingContent = { Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { onNavigateToFakeLocation() }
                    )

                    HorizontalDivider()

                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.nav_gms)) },
                        leadingContent = { Icon(imageVector = Icons.Default.CloudSync, contentDescription = null) },
                        trailingContent = { Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { onNavigateToGms() }
                    )

                    HorizontalDivider()

                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.module_setting)) },
                        leadingContent = { Icon(imageVector = Icons.Default.Extension, contentDescription = null) },
                        trailingContent = { Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { onNavigateToXpModules() }
                    )

                    HorizontalDivider()

                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.nav_gallery)) },
                        leadingContent = { Icon(imageVector = Icons.Default.PhotoLibrary, contentDescription = null) },
                        trailingContent = { Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { onNavigateToGallery() }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Container Security & Controls
            Text(
                text = stringResource(id = R.string.permission_setting),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.hide_root)) },
                        leadingContent = { Icon(imageVector = Icons.Default.Security, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = isHideRoot,
                                onCheckedChange = { checked ->
                                    isHideRoot = checked
                                }
                            )
                        }
                    )

                    HorizontalDivider()

                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.auto_freeze_toggle_button)) },
                        supportingContent = { Text(text = stringResource(id = R.string.auto_freeze_toggle_message)) },
                        trailingContent = {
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

            Spacer(modifier = Modifier.height(20.dp))

            // About Category
            Text(
                text = stringResource(id = R.string.about_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text(text = stringResource(id = R.string.about_owner_title)) },
                        supportingContent = { Text(text = stringResource(id = R.string.about_owner_summary)) },
                        leadingContent = { Icon(imageVector = Icons.Default.Info, contentDescription = null) }
                    )
                }
            }
        }
    }
}
