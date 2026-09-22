package com.nexbox.app.view.apps

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.automirrored.filled.Shortcut
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.Card
import androidx.compose.material3.CardDefaults
import com.nexbox.app.ui.components.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import com.nexbox.app.ui.components.FloatingActionButton
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.ListItem
import androidx.compose.material3.MaterialTheme
import com.nexbox.app.ui.components.ModalBottomSheet
import com.nexbox.app.ui.components.OutlinedButton
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.NexBoxUserBar
import com.nexbox.app.ui.components.UserTab
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.user.BUserInfo
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import top.niunaijun.blackbox.fake.device.DeviceSpoofProfile
import com.nexbox.app.R
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CurrentUserSelection
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.usesMiuix
import com.nexbox.app.ui.theme.NexBoxShapes
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.ShortcutUtil
import com.nexbox.app.util.DeviceSpoofProfileSaver
import com.nexbox.app.view.spoof.DeviceModelControls
import com.nexbox.app.view.spoof.SimProfileEditor

private const val TAG = "AppsScreen"

/**
 * 主界面：按分身列出已克隆的应用。
 *
 * 分身列表始终取自 [BlackBoxCore.get].users 这一真实来源——此前用一个自增计数
 * 假装有分身，并假设「Tab 下标 == userId」，在分身被回收后会出现标签与实际
 * 目标错位的问题。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppsScreen(
    selectedUserId: Int = 0,
    onSelectedUserChange: (Int) -> Unit = {},
    onNavigateToAppPicker: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val repo = remember { AppsRepository() }
    val scope = rememberCoroutineScope()
    val currentSelectedUserId by rememberUpdatedState(selectedUserId)
    var userActionRunning by remember { mutableStateOf(false) }
    var userToManage by remember { mutableStateOf<BUserInfo?>(null) }

    var users by remember { mutableStateOf<List<BUserInfo>>(emptyList()) }
    var ownedApps by remember { mutableStateOf<OwnedAppList<AppInfo>?>(null) }
    val appsList = ownedApps?.apps.orEmpty()
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    var selectedAppForMenu by remember { mutableStateOf<AppInfo?>(null) }
    var selectedAppTarget by remember { mutableStateOf<CloneTarget?>(null) }
    var showAppMenuBottomSheet by remember { mutableStateOf(false) }
    var appToDelete by remember { mutableStateOf<Pair<AppInfo, CloneTarget>?>(null) }
    var appToClearData by remember { mutableStateOf<Pair<AppInfo, CloneTarget>?>(null) }
    var appToSpoofDevice by remember { mutableStateOf<AppSpoofRequest?>(null) }

    fun closeAppOverlays() {
        showAppMenuBottomSheet = false
        selectedAppForMenu = null
        selectedAppTarget = null
        appToDelete = null
        appToClearData = null
        appToSpoofDevice = null
    }

    fun canActOn(target: CloneTarget): Boolean =
        ownedApps?.accepts(target, currentSelectedUserId, isLoading) == true

    // User-bound work runs off the UI thread, with the captured identity checked
    // inside the same host mutation boundary used by installation and deletion.
    fun <T> runAppAction(target: CloneTarget, action: () -> T, onSuccess: (T) -> Unit) {
        if (userActionRunning || !canActOn(target)) return
        userActionRunning = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    synchronized(UsersRepository.mutationLock) {
                        CloneInstallCoordinator.validateTarget(target)
                        action()
                    }
                }
                // A delayed read must not reopen an old user's dialog after a switch.
                if (canActOn(target)) onSuccess(result)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.user_action_failed, Toast.LENGTH_SHORT).show() }
            finally { userActionRunning = false }
        }
    }

    LaunchedEffect(selectedUserId, ownedApps?.owner) {
        closeAppOverlays()
        userToManage = null
    }

    // 「回到本页」时刷新。选中分身后首次进入由下面的 LaunchedEffect 负责，
    // 此处的 resume 只处理从选择器 / 子页面返回的情况。
    var reloadToken by remember { mutableIntStateOf(0) }
    var isFirstResume by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (isFirstResume) {
                    isFirstResume = false
                } else {
                    reloadToken++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun load(targetUserId: Int) {
        currentCoroutineContext().ensureActive()
        isLoading = true
        try {
            // 这些调用都会跨进程访问 Bcore，必须在 IO 线程执行，否则会阻塞主线程
            val (userList, snapshot) = withContext(Dispatchers.IO) {
                UsersRepository.pruneEmptyUsers()
                val userList = UsersRepository.users()
                // scanUser() 会在安装/卸载后回收空分身，选中项可能已经不存在
                val effectiveUserId = if (userList.any { it.id == targetUserId }) {
                    targetUserId
                } else {
                    userList.firstOrNull()?.id ?: 0
                }
                val owner = CloneTarget(effectiveUserId,
                    userList.firstOrNull { it.id == effectiveUserId }?.createTime ?: 0L)
                val installedApps = repo.getVmInstallListSync(effectiveUserId).toList()
                CloneInstallCoordinator.validateTarget(owner)
                userList to OwnedAppList(owner, installedApps)
            }
            currentCoroutineContext().ensureActive()
            users = userList
            ownedApps = snapshot
            CurrentUserSelection.select(snapshot.owner)
            errorMessage = null
            if (snapshot.owner.userId != targetUserId) {
                onSelectedUserChange(snapshot.owner.userId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "load failed for user $targetUserId", e)
            errorMessage = e.message
            ownedApps = null
        } finally {
            if (currentCoroutineContext().isActive) isLoading = false
        }
    }

    LaunchedEffect(selectedUserId, reloadToken) {
        load(selectedUserId)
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
    // Capture the rendered list's owner, not a target reconstructed from live selection.
    val listOwner = ownedApps?.owner
    val appActionsEnabled = listOwner != null && canActOn(listOwner) && !userActionRunning
    val miuix = usesMiuix()
    val headerScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        state = rememberTopAppBarState(), canScroll = { !miuix && !isSearchActive }
    )

    Scaffold(
        modifier = Modifier.nestedScroll(headerScrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                HomeHeader(
                    searchQuery = searchQuery,
                    isSearchActive = isSearchActive,
                    onQueryChange = { searchQuery = it },
                    onSearchActiveChange = { isSearchActive = it },
                    scrollBehavior = headerScrollBehavior
                )

                NexBoxUserBar(
                    users = users.map { UserTab(it.id, it.name) },
                    selectedUserId = selectedUserId,
                    onSelectUser = { id ->
                        users.firstOrNull { it.id == id }?.let {
                            if (id != currentSelectedUserId) {
                                isLoading = true
                                closeAppOverlays()
                                userToManage = null
                            }
                            CurrentUserSelection.select(CloneTarget(it.id, it.createTime))
                            onSelectedUserChange(id)
                        }
                    },
                    onManageUser = { id -> userToManage = users.firstOrNull { it.id == id } }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onNavigateToAppPicker(selectedUserId) }) {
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
        ) {
            when {
                isLoading && appsList.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(innerPadding),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                errorMessage != null -> {
                    NexBoxEmptyState(
                        modifier = Modifier.padding(innerPadding),
                        message = stringResource(id = R.string.load_failed, errorMessage.orEmpty()),
                        action = {
                            Button(onClick = { reloadToken++ }) {
                                Text(text = stringResource(id = R.string.xp_refresh))
                            }
                        }
                    )
                }

                filteredApps.isEmpty() -> {
                    if (isSearchFilteredEmpty(searchQuery, appsList)) {
                        NexBoxEmptyState(message = stringResource(id = R.string.search_no_result),
                            modifier = Modifier.padding(innerPadding))
                    } else if (users.isEmpty()) {
                        // 全新安装：必须给出可执行的下一步，不能是死路
                        NexBoxEmptyState(
                            modifier = Modifier.padding(innerPadding),
                            message = stringResource(id = R.string.empty_no_profile),
                            action = {
                                Button(onClick = { onNavigateToAppPicker(0) }) {
                                    Text(text = stringResource(id = R.string.choose_app))
                                }
                            }
                        )
                    } else {
                        NexBoxEmptyState(
                            modifier = Modifier.padding(innerPadding),
                            message = stringResource(id = R.string.empty_empty),
                            action = {
                                Button(onClick = { onNavigateToAppPicker(selectedUserId) }) {
                                    Text(text = stringResource(id = R.string.choose_app))
                                }
                            }
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(NexBoxSpacing.gridMinCell),
                        state = gridState,
                        contentPadding = PaddingValues(
                            start = innerPadding.calculateStartPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                            top = innerPadding.calculateTopPadding() + NexBoxSpacing.screenPadding,
                            end = innerPadding.calculateEndPadding(layoutDirection) + NexBoxSpacing.screenPadding,
                            bottom = innerPadding.calculateBottomPadding() + NexBoxSpacing.screenPadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.md),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredApps, key = { it.packageName }) { appInfo ->
                            AppGridItem(
                                appInfo = appInfo,
                                enabled = appActionsEnabled,
                                onClick = {
                                    listOwner?.let { target ->
                                        runAppAction(target, {
                                            BlackBoxCore.get().launchApk(appInfo.packageName, target.userId)
                                        }) { launched ->
                                            if (!launched) Toast.makeText(context, R.string.start_fail, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                onLongClick = {
                                    listOwner?.takeIf { canActOn(it) && !userActionRunning }?.let { target ->
                                        selectedAppTarget = target
                                        selectedAppForMenu = appInfo
                                        showAppMenuBottomSheet = true
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    userToManage?.let { user ->
        UserActionsDialog(user = user, busy = userActionRunning, onDismiss = { userToManage = null },
            onRename = { name ->
                if (userActionRunning) return@UserActionsDialog
                userActionRunning = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { UsersRepository.rename(user, name) }
                        userToManage = null
                        reloadToken++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Toast.makeText(context, R.string.user_action_failed, Toast.LENGTH_SHORT).show() }
                    finally { userActionRunning = false }
                }
            },
            onDelete = {
                if (userActionRunning) return@UserActionsDialog
                userActionRunning = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { UsersRepository.delete(user) }
                        userToManage = null
                        reloadToken++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Toast.makeText(context, R.string.user_action_failed, Toast.LENGTH_SHORT).show() }
                    finally { userActionRunning = false }
                }
            })
    }

    if (showAppMenuBottomSheet && selectedAppForMenu != null && selectedAppTarget?.let(::canActOn) == true) {
        val app = selectedAppForMenu!!
        val target = selectedAppTarget!!

        ModalBottomSheet(
            onDismissRequest = { showAppMenuBottomSheet = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = NexBoxSpacing.xxl)
            ) {
                Text(
                    text = app.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(
                        horizontal = NexBoxSpacing.xxl,
                        vertical = NexBoxSpacing.md
                    )
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.launch_app)) },
                    leadingContent = {
                        Icon(imageVector = Icons.AutoMirrored.Filled.Launch, contentDescription = null)
                    },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        runAppAction(target, {
                            BlackBoxCore.get().launchApk(app.packageName, target.userId)
                        }) { launched ->
                            if (!launched) Toast.makeText(context, R.string.start_fail, Toast.LENGTH_SHORT).show()
                        }
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.device_spoofing_app_random)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Casino, contentDescription = null) },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        runAppAction(target, {
                            DeviceSpoofManager.randomizeAppProfile(app.packageName, target.userId)
                        }) { randomProfile ->
                            val msg = context.getString(R.string.device_spoofing_app_random_success, app.name) +
                                    "\n(" + randomProfile.manufacturer + " " + randomProfile.model + ")"
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.device_spoofing_app_custom)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Edit, contentDescription = null) },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        runAppAction(target, {
                            DeviceSpoofManager.getAppProfile(app.packageName, target.userId)
                        }) { profile -> appToSpoofDevice = AppSpoofRequest(app, target, profile) }
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_freeze_now)) },
                    leadingContent = { Icon(imageVector = Icons.Default.AcUnit, contentDescription = null) },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        runAppAction(target, {
                            BlackBoxCore.get().stopPackage(app.packageName, target.userId)
                        }) {
                            Toast.makeText(context, context.getString(R.string.is_stop, app.name), Toast.LENGTH_SHORT).show()
                            reloadToken++
                        }
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_shortcut)) },
                    leadingContent = {
                        Icon(imageVector = Icons.AutoMirrored.Filled.Shortcut, contentDescription = null)
                    },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        // ShortcutUtil opens an Android dialog: validate on IO, then
                        // open it on Main only if this captured owner is still selected.
                        runAppAction(target, { Unit }) {
                            ShortcutUtil.createShortcut(context, app, target.userId)
                        }
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_clear)) },
                    leadingContent = { Icon(imageVector = Icons.Default.ClearAll, contentDescription = null) },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        appToClearData = app to target
                    })
                )

                ListItem(
                    headlineContent = { Text(text = stringResource(id = R.string.app_remove)) },
                    leadingContent = { Icon(imageVector = Icons.Default.Delete, contentDescription = null) },
                    modifier = Modifier.combinedClickable(enabled = !userActionRunning, onClick = {
                        showAppMenuBottomSheet = false
                        appToDelete = app to target
                    })
                )
            }
        }
    }

    if (appToSpoofDevice?.target?.let(::canActOn) == true) {
        val (app, target, appProfile) = appToSpoofDevice!!

        var draftProfile by rememberSaveable(app.packageName, target.userId, target.createTime,
            stateSaver = DeviceSpoofProfileSaver) { mutableStateOf(appProfile) }
        var mfr by rememberSaveable(app.packageName, target.userId, target.createTime) { mutableStateOf(appProfile.manufacturer) }
        var mdl by rememberSaveable(app.packageName, target.userId, target.createTime) { mutableStateOf(appProfile.model) }
        var aid by rememberSaveable(app.packageName, target.userId, target.createTime) { mutableStateOf(appProfile.androidId) }

        AlertDialog(
            onDismissRequest = { if (!userActionRunning) appToSpoofDevice = null },
            title = { Text(text = app.name + " " + stringResource(id = R.string.device_spoofing)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    DeviceModelControls(draftProfile) { selected ->
                        draftProfile = selected
                        mfr = selected.manufacturer
                        mdl = selected.model
                    }
                    Text(stringResource(R.string.device_identity_independent), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = mfr,
                        onValueChange = { mfr = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_manufacturer)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(NexBoxSpacing.sm))
                    OutlinedTextField(
                        value = mdl,
                        onValueChange = { mdl = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(NexBoxSpacing.sm))
                    OutlinedTextField(
                        value = aid,
                        onValueChange = { aid = it },
                        label = { Text(text = stringResource(id = R.string.device_spoofing_android_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(NexBoxSpacing.md))
                    OutlinedButton(
                        enabled = !userActionRunning,
                        onClick = {
                            val rnd = DeviceSpoofManager.randomizeIdentifiers(draftProfile)
                            draftProfile = rnd
                            aid = rnd.androidId
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.Casino, contentDescription = null)
                        Spacer(modifier = Modifier.width(NexBoxSpacing.xs))
                        Text(text = stringResource(id = R.string.device_randomize_ids))
                    }
                    SimProfileEditor(draftProfile.simProfile) { sim -> draftProfile = draftProfile.withSimProfile(sim) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !userActionRunning,
                    onClick = {
                        if (userActionRunning || !canActOn(target)) return@TextButton
                        if (mfr.isBlank() || mdl.isBlank()) {
                            Toast.makeText(context, context.getString(R.string.device_spoofing_fill_required), Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        if (!DeviceSpoofManager.isValidAndroidId(aid)) {
                            Toast.makeText(context, context.getString(R.string.device_spoofing_invalid_android_id), Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        if (draftProfile.simProfile.validationError() != null) {
                            Toast.makeText(context, R.string.sim_profile_invalid, Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        val newCustomProf = DeviceSpoofManager.editProfile(target.userId, draftProfile, mfr, mdl, aid)
                        runAppAction(target, {
                            DeviceSpoofManager.saveAppProfile(app.packageName, target.userId, newCustomProf)
                        }) {
                            Toast.makeText(context, context.getString(R.string.device_spoofing_saved), Toast.LENGTH_SHORT).show()
                            appToSpoofDevice = null
                        }
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(enabled = !userActionRunning, onClick = { if (!userActionRunning) appToSpoofDevice = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }

    if (appToClearData?.second?.let(::canActOn) == true) {
        val (app, target) = appToClearData!!
        AlertDialog(
            onDismissRequest = { if (!userActionRunning) appToClearData = null },
            title = { Text(text = stringResource(id = R.string.app_clear)) },
            text = { Text(text = stringResource(id = R.string.app_clear_hint, app.name)) },
            confirmButton = {
                TextButton(
                    enabled = !userActionRunning,
                    onClick = {
                        if (userActionRunning || !canActOn(target)) return@TextButton
                        userActionRunning = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { CloneInstallCoordinator.clearData(app.packageName, target) }
                                appToClearData = null
                                Toast.makeText(context, R.string.clear_success, Toast.LENGTH_SHORT).show()
                                reloadToken++
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { Toast.makeText(context, R.string.user_action_failed, Toast.LENGTH_SHORT).show() }
                            finally { userActionRunning = false }
                        }
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(enabled = !userActionRunning, onClick = { if (!userActionRunning) appToClearData = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }

    if (appToDelete?.second?.let(::canActOn) == true) {
        val (app, target) = appToDelete!!
        AlertDialog(
            onDismissRequest = { if (!userActionRunning) appToDelete = null },
            title = { Text(text = stringResource(id = R.string.app_remove)) },
            text = { Text(text = stringResource(id = R.string.uninstall_app_hint, app.name)) },
            confirmButton = {
                TextButton(
                    enabled = !userActionRunning,
                    onClick = {
                        if (userActionRunning || !canActOn(target)) return@TextButton
                        userActionRunning = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { CloneInstallCoordinator.uninstall(app.packageName, target) }
                                appToDelete = null
                                Toast.makeText(context, R.string.uninstall_success, Toast.LENGTH_SHORT).show()
                                reloadToken++
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { Toast.makeText(context, R.string.user_action_failed, Toast.LENGTH_SHORT).show() }
                            finally { userActionRunning = false }
                        }
                    }
                ) {
                    Text(text = stringResource(id = R.string.done))
                }
            },
            dismissButton = {
                TextButton(enabled = !userActionRunning, onClick = { if (!userActionRunning) appToDelete = null }) {
                    Text(text = stringResource(id = R.string.cancel))
                }
            }
        )
    }
}

/** 有原始数据但被搜索过滤掉，说明是「没搜到」而不是「什么都没装」。 */
private fun isSearchFilteredEmpty(query: String, apps: List<AppInfo>): Boolean {
    return query.isNotBlank() && apps.isNotEmpty()
}

private data class AppSpoofRequest(val app: AppInfo, val target: CloneTarget, val profile: DeviceSpoofProfile)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppGridItem(
    appInfo: AppInfo,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    enabled: Boolean = true
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .clip(NexBoxShapes.tile)
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .padding(NexBoxSpacing.md)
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
                            .size(NexBoxSpacing.appIcon)
                            .clip(CircleShape)
                    )
                }
            }

            Spacer(modifier = Modifier.height(NexBoxSpacing.sm))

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
