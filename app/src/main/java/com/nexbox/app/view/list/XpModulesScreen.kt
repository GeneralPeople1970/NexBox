package com.nexbox.app.view.list

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nexbox.app.R
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.data.XpModuleDataSource
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.rememberHostAppListPermission
import com.nexbox.app.util.HostAppListAccessException
import com.nexbox.app.util.MiuiAppListPermission
import com.nexbox.app.util.AppListPermissionState
import com.nexbox.app.view.gallery.NexBoxGalleryUserPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore

/** Profile -> module -> scope. Only server reports are evidence of a loaded entry. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XpModulesScreen(userId: Int = 0, onBack: () -> Unit = {}, repository: XpModuleDataSource? = null) {
    val repo = remember(repository) { repository ?: XpModuleRepository() }
    val scope = rememberCoroutineScope()
    var selectedUser by rememberSaveable(userId) { mutableIntStateOf(userId) }
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<XpModuleRepository.Snapshot?>(null) }
    var userIds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseUser by rememberSaveable { mutableStateOf(false) }
    var showRuntime by rememberSaveable { mutableStateOf(false) }
    var showSources by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf<List<XpModuleBean>?>(null) }
    var pickerSource by rememberSaveable { mutableStateOf("host") }
    var pickerUser by rememberSaveable { mutableIntStateOf(userId) }
    var hostRequested by rememberSaveable { mutableStateOf(false) }
    var hostRequestUser by rememberSaveable { mutableIntStateOf(userId) }
    var hostAuthorized by remember { mutableStateOf(false) }
    var pendingPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingUri by rememberSaveable { mutableStateOf<String?>(null) }
    var importUser by rememberSaveable { mutableIntStateOf(userId) }
    var selectedPackage by rememberSaveable(selectedUser) { mutableStateOf<String?>(null) }
    var editingScope by rememberSaveable(selectedUser) { mutableStateOf(false) }
    var enableAfterEdit by rememberSaveable(selectedUser) { mutableStateOf(false) }
    var pendingStop by remember { mutableStateOf<Set<String>?>(null) }
    val search = rememberNexBoxSearchState(selectedUser)
    val query = search.query
    var enabledOnly by rememberSaveable(selectedUser) { mutableStateOf(false) }
    val ready = !busy && !loading && selectedUser in userIds && snapshot != null
    val selectedModule = snapshot?.modules?.firstOrNull { it.packageName == selectedPackage }
    val savedMessage = stringResource(R.string.xp_saved_restart)
    val importedMessage = stringResource(R.string.xp_import_success)
    val stoppedMessage = stringResource(R.string.xp_stopped)
    val noSettings = stringResource(R.string.xp_no_settings)

    // Capture the profile before dispatching IO: a picker result must not follow a later selection.
    fun operation(message: String? = null, profile: Int = selectedUser,
                  onSuccess: () -> Unit = {}, block: (Int) -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block(profile) }
                if (profile == selectedUser) { notice = message; onSuccess() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
            finally { busy = false; refresh++ }
        }
    }

    fun pickModules(source: String) {
        if (!ready) return
        pickerSource = source
        pickerUser = selectedUser
        val profile = selectedUser
        val otherUsers = userIds.filter { it != profile }
        val installed = snapshot?.modules.orEmpty().map { it.packageName }.toSet()
        busy = true
        scope.launch {
            try {
                picker = withContext(Dispatchers.IO) {
                    if (source == "host") repo.hostCandidates().map { it.copy(installed = it.packageName in installed) }
                    else otherUsers.flatMap { repo.load(it).modules }.distinctBy { it.packageName }
                        .filter { it.packageName !in installed }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: HostAppListAccessException) {
                picker = null; hostRequestUser = profile; hostAuthorized = false; hostRequested = true
            }
            catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
            finally { busy = false }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingUri = uri?.toString()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(selectedUser, refresh) {
        loading = true
        try {
            val users = withContext(Dispatchers.IO) { repo.users() }
            userIds = users
            if (users.isEmpty()) snapshot = null
            else if (selectedUser !in users) { snapshot = null; selectedUser = users.first() }
            else snapshot = withContext(Dispatchers.IO) { repo.load(selectedUser) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { snapshot = null; error = e.message ?: e.javaClass.simpleName }
        finally { loading = false }
    }

    val hostPermission = rememberHostAppListPermission(loadKey = hostRequestUser,
        enabled = hostRequested || (picker != null && pickerSource == "host"),
        onReady = { hostAuthorized = true },
        onUnavailable = {
            hostAuthorized = false
            if (picker != null && pickerSource == "host") {
                hostRequestUser = pickerUser
                hostRequested = true
                picker = null
            }
        })
    LaunchedEffect(hostRequested, hostAuthorized, ready, selectedUser) {
        if (hostRequested && hostAuthorized && ready) {
            hostRequested = false
            hostAuthorized = false
            if (selectedUser == hostRequestUser) pickModules("host")
        }
    }

    fun back() {
        if (selectedPackage != null) { selectedPackage = null; editingScope = false } else onBack()
    }
    BackHandler(selectedPackage != null && !editingScope) { if (!busy) back() }

    if (editingScope && selectedModule != null) {
        XpScopeScreen(selectedModule, snapshot?.targets.orEmpty(), enableAfterEdit, busy,
            error = error, onBack = { if (!busy) { editingScope = false; error = null } },
            onSave = { targets ->
                operation(savedMessage, onSuccess = { editingScope = false }) {
                    repo.save(it, selectedModule.packageName, enableAfterEdit, targets)
                }
            })
    } else Scaffold(modifier = Modifier.dismissSearchFocusOnBlankTap(search), topBar = {
      Column {
        NexBoxTopAppBar(title = selectedModule?.name ?: stringResource(R.string.module_setting),
            onBack = { if (!busy) back() }, actions = {
                IconButton(onClick = { showRuntime = true }) {
                    Icon(Icons.Default.Info, contentDescription = stringResource(R.string.xp_runtime_heading))
                }
                IconButton(onClick = { refresh++ }, enabled = !busy && !loading) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.xp_refresh))
                }
            })
        if (selectedModule == null) NexBoxSearchField(search, stringResource(R.string.xp_search_modules),
            Modifier.padding(horizontal = NexBoxSpacing.screenPadding, vertical = NexBoxSpacing.sm))
      }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "profile") {
                NexBoxCard {
                    ListItem(headlineContent = { Text(NexBoxGalleryUserPicker.subtitleForUser(selectedUser)) },
                        supportingContent = { Text(stringResource(R.string.xp_profile_hint)) },
                        trailingContent = { TextButton(onClick = { chooseUser = true }, enabled = ready) {
                            Text(stringResource(R.string.xp_change_profile))
                        } })
                }
            }
            if (busy || loading) item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            notice?.let { message -> item {
                NexBoxCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            } }
            if (!loading && userIds.isEmpty()) item { NexBoxEmptyState(message = stringResource(R.string.no_user_profile_message)) }
            if (selectedModule == null) {
                item(key = "overview") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.xp_modules_count, snapshot?.modules?.size ?: 0), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.xp_api_summary), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { showSources = true }, enabled = ready) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Text(stringResource(R.string.xp_add_module))
                        }
                    }
                }
                if (snapshot?.status?.available == false) item {
                    Text(snapshot?.status?.message.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
                if (snapshot?.legacySelections?.isNotEmpty() == true) item {
                    Text(stringResource(R.string.xp_legacy_pending, snapshot!!.legacySelections.joinToString()),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (snapshot?.modules?.isNotEmpty() == true) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(enabledOnly, { enabledOnly = it })
                        Text(stringResource(R.string.xp_enabled_only), Modifier.padding(start = 8.dp))
                    }
                }
                val modules = snapshot?.modules.orEmpty().filter {
                    (!enabledOnly || it.isEnabled) && (it.name.contains(query, true) || it.packageName.contains(query, true))
                }
                if (ready && modules.isEmpty()) item {
                    NexBoxEmptyState(message = stringResource(if (snapshot?.modules?.isEmpty() == true)
                        R.string.xp_profile_empty else R.string.xp_no_matches), supporting = stringResource(R.string.xp_imported_disabled))
                }
                items(modules, key = { it.packageName }) { module ->
                    XpModuleRow(module, snapshot?.reports.orEmpty().filter { it.modulePackage == module.packageName }, ready,
                        onOpen = { selectedPackage = module.packageName }, onToggle = { enabled ->
                            if (enabled && module.targets.isEmpty()) {
                                selectedPackage = module.packageName; enableAfterEdit = true; editingScope = true
                            } else operation(savedMessage) { repo.save(it, module.packageName, enabled, module.targets) }
                        })
                }
            } else item(key = "detail:${selectedModule.packageName}") {
                XpModuleDetails(selectedModule, snapshot?.reports.orEmpty().filter { it.modulePackage == selectedModule.packageName },
                    ready, onToggle = { enabled ->
                        if (enabled && selectedModule.targets.isEmpty()) { enableAfterEdit = true; editingScope = true }
                        else operation(savedMessage) { repo.save(it, selectedModule.packageName, enabled, selectedModule.targets) }
                    }, onScope = { enableAfterEdit = selectedModule.isEnabled; editingScope = true; error = null },
                    onConfigure = {
                        operation {
                            val intent = repo.configurationIntent(selectedModule.packageName, it) ?: error(noSettings)
                            BlackBoxCore.get().startActivity(intent, it)
                        }
                    }, onStop = {
                        pendingStop = selectedModule.targets + snapshot?.reports.orEmpty()
                            .filter { it.modulePackage == selectedModule.packageName && it.processAlive }
                            .map { it.targetPackage }
                    })
            }
        }
    }

    if (chooseUser) AlertDialog(onDismissRequest = { chooseUser = false },
        title = { Text(stringResource(R.string.nexbox_gallery_choose_user)) }, text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) { items(userIds) { id ->
                ListItem(headlineContent = { Text(NexBoxGalleryUserPicker.subtitleForUser(id)) },
                    modifier = Modifier.clickable {
                        selectedUser = id; snapshot = null; selectedPackage = null; editingScope = false
                        pendingStop = null; chooseUser = false; notice = null; error = null
                    })
            } }
        }, confirmButton = { TextButton(onClick = { chooseUser = false }) { Text(stringResource(R.string.cancel)) } })

    if (showRuntime) AlertDialog(onDismissRequest = { showRuntime = false },
        title = { Text(stringResource(R.string.xp_runtime_heading)) },
        text = { Text(stringResource(R.string.xp_runtime_summary)) },
        confirmButton = { TextButton(onClick = { showRuntime = false }) { Text(stringResource(R.string.done)) } })

    if (showSources) AlertDialog(onDismissRequest = { showSources = false },
        title = { Text(stringResource(R.string.xp_add_module)) }, text = { Column {
            TextButton(onClick = {
                showSources = false; hostRequestUser = selectedUser; hostAuthorized = false; hostRequested = true
            }) { Text(stringResource(R.string.xp_import_host)) }
            TextButton(onClick = {
                showSources = false; importUser = selectedUser; documentPicker.launch(arrayOf("*/*"))
            }) { Text(stringResource(R.string.xp_import_apk)) }
            TextButton(onClick = { showSources = false; pickModules("existing") }) { Text(stringResource(R.string.xp_import_existing)) }
        } }, confirmButton = { TextButton(onClick = { showSources = false }) { Text(stringResource(R.string.cancel)) } })

    if (hostRequested && !hostPermission.requesting && !hostPermission.access.canEnumerate) {
        val denied = hostPermission.access.state == AppListPermissionState.DENIED
        val canRequest = hostPermission.access.miui == MiuiAppListPermission.DENIED && !hostPermission.permanentlyDenied
        AlertDialog(onDismissRequest = { hostRequested = false },
            title = { Text(stringResource(if (denied) R.string.app_list_permission_required_title else R.string.app_list_permission_check_title)) },
            text = { Column {
                Text(stringResource(if (denied) R.string.app_list_permission_required_summary else R.string.app_list_permission_check_summary))
                TextButton(onClick = {
                    hostRequested = false; importUser = hostRequestUser; documentPicker.launch(arrayOf("*/*"))
                }) { Text(stringResource(R.string.xp_import_apk)) }
            } },
            confirmButton = { Button(onClick = if (canRequest) hostPermission.retry else hostPermission.openSettings) {
                Text(stringResource(if (canRequest) R.string.app_list_permission_request else R.string.app_list_permission_settings))
            } },
            dismissButton = { TextButton(onClick = { hostRequested = false }) { Text(stringResource(R.string.cancel)) } })
    }

    picker?.let { modules -> XpModulePicker(modules, pickerSource == "host", onDismiss = { picker = null }) { module ->
        picker = null; importUser = pickerUser; pendingPackage = module.packageName
    } }
    if (pendingPackage != null || pendingUri != null) AlertDialog(
        onDismissRequest = { pendingPackage = null; pendingUri = null },
        title = { Text(stringResource(R.string.xp_import_confirm)) },
        text = { Text(NexBoxGalleryUserPicker.subtitleForUser(importUser) + "\n\n" + stringResource(R.string.xp_shared_version_warning)) },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val pkg = pendingPackage; val uri = pendingUri; val source = pickerSource
            pendingPackage = null; pendingUri = null
            operation(importedMessage, profile = importUser) {
                if (uri != null) repo.importApk(Uri.parse(uri), it)
                else if (pkg != null && source == "host") repo.importHost(pkg, it)
                else if (pkg != null) repo.installExisting(pkg, it)
            }
        }) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onClick = { pendingPackage = null; pendingUri = null }) { Text(stringResource(R.string.cancel)) } })

    pendingStop?.let { targets -> AlertDialog(onDismissRequest = { pendingStop = null },
        title = { Text(stringResource(R.string.xp_stop_targets)) }, text = { Text(stringResource(R.string.xp_stop_warning)) },
        confirmButton = { TextButton(onClick = {
            pendingStop = null
            operation(stoppedMessage) { repo.restartTargets(it, targets) }
        }) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onClick = { pendingStop = null }) { Text(stringResource(R.string.cancel)) } }) }
}
