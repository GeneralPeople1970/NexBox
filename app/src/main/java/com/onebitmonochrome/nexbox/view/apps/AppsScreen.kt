package com.onebitmonochrome.nexbox.view.apps

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shortcut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import top.niunaijun.blackbox.fake.device.DeviceSpoofProfile
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.bean.AppInfo
import com.onebitmonochrome.nexbox.data.AppsRepository
import com.onebitmonochrome.nexbox.util.ShortcutUtil

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppsScreen(
    onNavigateToXpModules: () -> Unit = {}
) {
    val context = LocalContext.current
    val repo = remember { AppsRepository() }

    var selectedUserId by remember { mutableIntStateOf(0) }
    var userCount by remember { mutableIntStateOf(1) }
    var appsList by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }

    var selectedAppForMenu by remember { mutableStateOf<AppInfo?>(null) }
    var showAppMenuBottomSheet by remember { mutableStateOf(false) }
    var appToDelete by remember { mutableStateOf<AppInfo?>(null) }
    var appToClearData by remember { mutableStateOf<AppInfo?>(null) }
    var appToSpoofDevice by remember { mutableStateOf<AppInfo?>(null) }

    fun loadData() {
        try {
            val users = try { BlackBoxCore.get().users } catch (e: Exception) { emptyList() }
            userCount = if (users == null || users.isEmpty()) 1 else users.size
            val list = try { repo.getVmInstallListSync(selectedUserId) } catch (e: Exception) { emptyList() }
            appsList = list
        } catch (e: Exception) {
            appsList = emptyList()
        }
    }

    LaunchedEffect(selectedUserId) {
        loadData()
    }

    val filteredApps = remember(appsList, searchQuery) {
        if (searchQuery.isBlank()) {
            appsList
        } else {
            appsList.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                        it.packageName.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (isSearchActive) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text(text = stringResource(id = R.string.search_apps_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text(
                                text = stringResource(id = R.string.nav_apps),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { isSearchActive = !isSearchActive }) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(id = R.string.filter)
                            )
                        }
                    }
                )

                PrimaryTabRow(selectedTabIndex = selectedUserId.coerceIn(0, (userCount - 1).coerceAtLeast(0))) {
                    for (i in 0 until userCount) {
                        Tab(
                            selected = selectedUserId == i,
                            onClick = { selectedUserId = i },
                            text = {
                                Text(
                                    text = stringResource(id = R.string.user_prefix, i),
                                    fontWeight = if (selectedUserId == i) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        )
                    }
                    Tab(
                        selected = false,
                        onClick = {
                            val newUserId = userCount
                            BlackBoxCore.get().createUser(newUserId)
                            userCount++
                            selectedUserId = newUserId
                        },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = stringResource(id = R.string.add_user))
                            }
                        }
                    )
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    Toast.makeText(context, context.getString(R.string.choose_app), Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(id = R.string.choose_app)
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (filteredApps.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(id = R.string.empty_empty),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredApps, key = { it.packageName }) { appInfo ->
                        AppGridItem(
                            appInfo = appInfo,
                            userId = selectedUserId,
                            onClick = {
                                val launched = BlackBoxCore.get().launchApk(appInfo.packageName, selectedUserId)
                                if (!launched) {
                                    Toast.makeText(context, context.getString(R.string.start_fail), Toast.LENGTH_SHORT).show()
                                }
                            },
                            onLongClick = {
                                selectedAppForMenu = appInfo
                                showAppMenuBottomSheet = true
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAppMenuBottomSheet && selectedAppForMenu != null) {
        val app = selectedAppForMenu!!

        ModalBottomSheet(
            onDismissRequest = { showAppMenuBottomSheet = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = app.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.launch_app)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Launch, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        BlackBoxCore.get().launchApk(app.packageName, selectedUserId)
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.device_spoofing_app_random)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Casino, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        val randomProfile = DeviceSpoofManager.randomizeAppProfile(app.packageName, selectedUserId)
                        val msg = context.getString(R.string.device_spoofing_app_random_success, app.name) +
                                "\n(" + randomProfile.manufacturer + " " + randomProfile.model + ")"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.device_spoofing_app_custom)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Edit, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        appToSpoofDevice = app
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_freeze_now)) },
                    leadingContent = { Icon(imageVector = Icons.Default.AcUnit, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        BlackBoxCore.get().stopPackage(app.packageName, selectedUserId)
                        Toast.makeText(context, context.getString(R.string.is_stop, app.name), Toast.LENGTH_SHORT).show()
                        loadData()
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_shortcut)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Shortcut, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        ShortcutUtil.createShortcut(context, app, selectedUserId)
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_clear)) },
                    leadingContent = { Icon(imageVector = Icons.Default.ClearAll, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        appToClearData = app
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_remove)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Delete, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        showAppMenuBottomSheet = false
                        appToDelete = app
                    })
                )
            }
        }
    }

    if (appToSpoofDevice != null) {
        val app = appToSpoofDevice!!
        val appProfile = remember(app.packageName, selectedUserId) {
            DeviceSpoofManager.getAppProfile(app.packageName, selectedUserId)
        }

        var mfr by remember { mutableStateOf(appProfile.manufacturer) }
        var mdl by remember { mutableStateOf(appProfile.model) }
        var aid by remember { mutableStateOf(appProfile.androidId) }

        AlertDialog(
            onDismissRequest = { appToSpoofDevice = null },
            title = { Text(text = app.name + " " + stringResource(id = R.string.device_spoofing)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = mfr,
                        onValueChange = { mfr = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_manufacturer)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = mdl,
                        onValueChange = { mdl = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = aid,
                        onValueChange = { aid = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_android_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val rnd = DeviceSpoofManager.generateRandomProfile()
                            mfr = rnd.manufacturer
                            mdl = rnd.model
                            aid = rnd.androidId
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.Casino, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(id = R.string.device_spoofing_random))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (mfr.isBlank() || mdl.isBlank()) {
                            Toast.makeText(context, context.getString(R.string.device_spoofing_fill_required), Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        if (!DeviceSpoofManager.isValidAndroidId(aid)) {
                            Toast.makeText(context, context.getString(R.string.device_spoofing_invalid_android_id), Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        val newCustomProf = DeviceSpoofProfile(
                            mfr, mfr.lowercase(), mdl, mdl.lowercase(), mdl.lowercase(),
                            mfr.lowercase() + "/" + mdl.lowercase() + ":14/UKQ1.230917.001/NEX1.1:user/release-keys",
                            DeviceSpoofManager.generateRandomSerial(), aid
                        )
                        DeviceSpoofManager.saveAppProfile(app.packageName, selectedUserId, newCustomProf)
                        Toast.makeText(context, context.getString(R.string.device_spoofing_saved), Toast.LENGTH_SHORT).show()
                        appToSpoofDevice = null
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(onClick = { appToSpoofDevice = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }

    if (appToClearData != null) {
        val app = appToClearData!!
        AlertDialog(
            onDismissRequest = { appToClearData = null },
            title = { Text(text = stringResource(id = R.string.app_clear)) },
            text = { Text(text = stringResource(id = R.string.app_clear_hint, app.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        appToClearData = null
                        BlackBoxCore.get().clearPackage(app.packageName, selectedUserId)
                        Toast.makeText(context, context.getString(R.string.clear_success), Toast.LENGTH_SHORT).show()
                        loadData()
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(onClick = { appToClearData = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }

    if (appToDelete != null) {
        val app = appToDelete!!
        AlertDialog(
            onDismissRequest = { appToDelete = null },
            title = { Text(text = stringResource(id = R.string.app_remove)) },
            text = { Text(text = stringResource(id = R.string.uninstall_app_hint, app.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        appToDelete = null
                        BlackBoxCore.get().uninstallPackageAsUser(app.packageName, selectedUserId)
                        Toast.makeText(context, context.getString(R.string.uninstall_success), Toast.LENGTH_SHORT).show()
                        loadData()
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(onClick = { appToDelete = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppGridItem(
    appInfo: AppInfo,
    userId: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth()
        ) {
            if (appInfo.icon != null) {
                val bitmap = remember(appInfo.icon) {
                    try {
                        appInfo.icon.toBitmap(width = 64, height = 64)
                    } catch (e: Exception) {
                        null
                    }
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = appInfo.name,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = appInfo.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            Text(
                text = appInfo.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}
