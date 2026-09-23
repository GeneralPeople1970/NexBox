package com.nexbox.app.view.apps

import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.LinearProgressIndicator
import com.nexbox.app.ui.components.ListItem
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nexbox.app.R
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.AppPickerPreferences
import com.nexbox.app.data.sortHostApps
import com.nexbox.app.data.filterHostApps
import com.nexbox.app.ui.components.InstalledBadge
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.NexBoxSearchField
import com.nexbox.app.ui.components.rememberNexBoxSearchState
import com.nexbox.app.ui.components.dismissSearchFocusOnBlankTap
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.InjectionUtil
import com.nexbox.app.util.AppListPermission
import com.nexbox.app.util.AppListPermissionState
import com.nexbox.app.util.MiuiAppListPermission
import com.nexbox.app.util.rememberHostAppListPermission
import com.nexbox.app.view.list.ListViewModel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 应用选择器：把宿主已安装的应用克隆进指定分身。
 *
 * 这是「多开」的入口。此前该界面在 Compose 重构中被整体删除，导致主界面的
 * 悬浮按钮只弹一个 Toast，用户无法克隆任何应用。
 *
 * @param userId 目标分身。新分身不必预先创建——Bcore 在首次安装时会按需建用户。
 * @param onInstalled 安装成功时回调目标分身，供主界面切换选中项。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppPickerScreen(
    userId: Int,
    onBack: () -> Unit = {},
    onInstalled: (Int) -> Unit = {},
    viewModel: ListViewModel = viewModel(factory = InjectionUtil.getListFactory())
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val search = rememberNexBoxSearchState()
    val query = search.query
    val preferences = remember(context.applicationContext) { AppPickerPreferences.get(context) }
    val options by preferences.options.collectAsStateWithLifecycle()
    LaunchedEffect(preferences) {
        preferences.saveErrors.collect {
            Toast.makeText(context, R.string.app_picker_preferences_failed, Toast.LENGTH_LONG).show()
        }
    }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    var appToUninstall by remember { mutableStateOf<Pair<InstalledAppBean, CloneTarget>?>(null) }
    val listState = rememberLazyListState()
    var activeUserId by rememberSaveable(userId) { mutableStateOf(userId) }
    val pendingClone by viewModel.pendingClone.observeAsState()
    val installing by viewModel.installing.observeAsState(false)

    val installed by viewModel.installedLiveData.observeAsState(emptyList())
    val loading by viewModel.loadingLiveData.observeAsState(true)
    val installResult by viewModel.installResultLiveData.observeAsState()
    val installedUser by viewModel.installedUserLiveData.observeAsState()
    val loadError by viewModel.loadError.observeAsState()
    val accessBlocked by viewModel.hostAccessBlocked.observeAsState(false)
    val permission = rememberHostAppListPermission(loadKey = activeUserId,
        onReady = { viewModel.loadForUser(activeUserId, forceRefreshHost = it) },
        onUnavailable = { viewModel.blockHostAccess() })

    // 安装/卸载完成后：提示、清空事件、刷新徽标状态（无需重扫宿主）
    LaunchedEffect(installResult) {
        val message = installResult ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.consumeInstallResult()
        if (permission.access.canEnumerate) viewModel.reloadForUser(activeUserId)
    }

    // 新分身是随首次安装才被 Bcore 创建的，主界面需要据此切过去
    LaunchedEffect(installedUser) {
        val target = installedUser ?: return@LaunchedEffect
        viewModel.consumeInstalledUser()
        activeUserId = target
        onInstalled(target)
    }

    val apkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        viewModel.installDocument(uri?.toString())
    }

    fun chooseApk() {
        val targetId = activeUserId
        scope.launch {
            if (viewModel.beginDocumentSelection(targetId)) {
                apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream"))
            }
        }
    }

    val sorted = remember(installed, options.sort, options.reverse, options.showSystemApps, locale) {
        sortHostApps(installed, options, locale)
    }
    val visible = remember(sorted, query) { filterHostApps(sorted, query) }

    Scaffold(
        modifier = Modifier.dismissSearchFocusOnBlankTap(search),
        topBar = {
          Column {
            NexBoxTopAppBar(
                onBack = onBack,
                title = stringResource(id = R.string.app_picker_title),
                actions = {
                    IconButton(
                        onClick = ::chooseApk
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = stringResource(id = R.string.install_from_file)
                        )
                    }
                    IconButton(
                        onClick = permission.retry, enabled = !permission.requesting
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(id = R.string.xp_refresh)
                        )
                    }
                }
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = NexBoxSpacing.screenPadding,
                vertical = NexBoxSpacing.sm), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
                NexBoxSearchField(search, stringResource(R.string.search_apps_hint), Modifier.weight(1f))
                AppPickerMoreMenu(options, preferences::update, onOpen = search::clearFocus)
            }
          }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
        ) {
            when {
                permission.requesting -> {
                    Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                !permission.access.canEnumerate || accessBlocked -> {
                    AppListPermissionEmptyState(
                        permission = if (!permission.access.canEnumerate) permission.access.state else AppListPermissionState.DENIED,
                        modifier = Modifier.padding(innerPadding), onOpenSettings = permission.openSettings,
                        onRetry = permission.refresh, onInstallFile = ::chooseApk,
                        onRequest = if (permission.access.miui == MiuiAppListPermission.DENIED && !permission.permanentlyDenied)
                            permission.retry else null)
                }
                loadError != null -> {
                    NexBoxEmptyState(modifier = Modifier.padding(innerPadding),
                        message = stringResource(R.string.load_failed, loadError.orEmpty()),
                        action = { Button(onClick = permission.refresh) { Text(stringResource(R.string.xp_refresh)) } })
                }
                // 首次扫描宿主应用涉及遍历 APK 的 ABI，较慢；给出明确的进行中状态
                visible.isEmpty() && loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(innerPadding),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                AppListPermission.shouldShowHelp(
                    permission.access.state, loading, installed.size, AppListPermission.isMiuiDevice()
                ) -> {
                    AppListPermissionEmptyState(
                        permission = permission.access.state,
                        modifier = Modifier.padding(innerPadding),
                        onOpenSettings = permission.openSettings,
                        onRetry = permission.refresh,
                        onInstallFile = ::chooseApk
                    )
                }

                visible.isEmpty() -> {
                    NexBoxEmptyState(
                        modifier = Modifier.padding(innerPadding),
                        message = if (query.isNotBlank()) {
                            stringResource(id = R.string.search_no_result)
                        } else {
                            stringResource(id = R.string.app_picker_empty)
                        }
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = innerPadding
                    ) {
                        items(visible, key = { it.packageName }) { bean ->
                            AppPickerRow(
                                bean = bean,
                                showPackageName = options.showPackageName,
                                onClick = {
                                    viewModel.install(bean.packageName, activeUserId)
                                },
                                onLongClick = {
                                    if (bean.isInstalled) {
                                        viewModel.targetForAction(activeUserId)?.let { appToUninstall = bean to it }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            if ((loading || installing) && visible.isNotEmpty()) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(innerPadding)
                        .padding(top = NexBoxSpacing.xs)
                )
            }
        }
    }

    if (pendingClone != null) {
        AlertDialog(
            onDismissRequest = viewModel::cancelNewUser,
            title = { Text(stringResource(R.string.clone_new_user_title)) },
            text = { Text(stringResource(R.string.clone_new_user_message)) },
            confirmButton = { TextButton(onClick = viewModel::confirmNewUser) { Text(stringResource(R.string.clone_create)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelNewUser) { Text(stringResource(R.string.cancel)) } }
        )
    }

    if (appToUninstall != null) {
        val (app, target) = appToUninstall!!
        AlertDialog(
            onDismissRequest = { appToUninstall = null },
            title = { Text(text = stringResource(id = R.string.app_remove)) },
            text = { Text(text = stringResource(id = R.string.uninstall_app_hint, app.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        appToUninstall = null
                        viewModel.uninstall(app.packageName, target)
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(onClick = { appToUninstall = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }
}

@Composable
internal fun AppListPermissionEmptyState(
    permission: AppListPermissionState,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    onInstallFile: () -> Unit,
    onRequest: (() -> Unit)? = null
) {
    val denied = permission == AppListPermissionState.DENIED
    NexBoxEmptyState(
        modifier = modifier.verticalScroll(rememberScrollState()),
        message = stringResource(if (denied) R.string.app_list_permission_required_title else R.string.app_list_permission_check_title),
        supporting = stringResource(if (denied) R.string.app_list_permission_required_summary else R.string.app_list_permission_check_summary),
        action = {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)) {
                Button(onClick = onRequest ?: onOpenSettings) {
                    Text(stringResource(if (onRequest != null) R.string.app_list_permission_request else R.string.app_list_permission_settings))
                }
                if (onRequest != null) TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.app_list_permission_settings)) }
                else TextButton(onClick = onRetry) { Text(stringResource(R.string.xp_refresh)) }
                TextButton(onClick = onInstallFile) { Text(stringResource(R.string.install_from_file)) }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppPickerRow(
    bean: InstalledAppBean,
    showPackageName: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(
                text = bean.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = if (showPackageName) {{
            Text(
                text = bean.packageName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }} else null,
        leadingContent = { AppIcon(drawable = bean.icon, label = bean.name) },
        trailingContent = {
            if (bean.isInstalled) {
                InstalledBadge()
            } else {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(id = R.string.choose_app)
                )
            }
        },
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    )
}

/**
 * 应用图标。宿主图标可能很大，统一缩到列表尺寸再上屏，
 * 解码失败时静默降级为不显示图标（不阻断列表）。
 */
@Composable
private fun AppIcon(drawable: Drawable?, label: String) {
    if (drawable == null) return
    val bitmap = remember(drawable) {
        try {
            drawable.toBitmap(width = 96, height = 96)
        } catch (e: Exception) {
            null
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = label,
            modifier = Modifier
                .size(NexBoxSpacing.listIcon)
                .clip(RoundedCornerShape(NexBoxSpacing.sm))
        )
    }
}
