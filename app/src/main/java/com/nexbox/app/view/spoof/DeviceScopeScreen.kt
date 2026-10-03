package com.nexbox.app.view.spoof

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.rememberNavController
import com.nexbox.app.R
import com.nexbox.app.data.CloneInstallCoordinator
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.ScopeApp
import com.nexbox.app.data.ScopeAppRepository
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.ConfigurationStopFailureDialog
import com.nexbox.app.ui.components.LinearProgressIndicator
import com.nexbox.app.ui.components.NexBoxCompactBadge
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.ScopeAppEmptyState
import com.nexbox.app.ui.components.ScopeAppRow
import com.nexbox.app.ui.components.ScopeGroupHeader
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.components.rememberUserDisplayName
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.NexBoxNavHost
import com.nexbox.app.ui.popFrom
import com.nexbox.app.ui.navigation.NexBoxBackGuard
import com.nexbox.app.ui.navigation.nexBoxComposable
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nexbox.core.fake.device.DeviceSpoofManager
import com.nexbox.core.utils.ConfigurationStopException

private data class DeviceScopeSnapshot(
    val target: CloneTarget,
    val apps: List<ScopeApp>,
    val selected: Set<String>,
    val independent: Set<String>
)

/** Immediate, generation-checked saves, matching the module scope's switch interaction. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceScopeScreen(userId: Int, expectedGeneration: Long?, onBack: () -> Unit) {
    val repository = remember { ScopeAppRepository() }
    val coroutineScope = rememberCoroutineScope()
    val groupName = rememberUserDisplayName(userId)
    val userChanges by UsersRepository.changes.collectAsStateWithLifecycle()
    var apps by remember(userId) { mutableStateOf<List<ScopeApp>?>(null) }
    var targets by remember(userId) { mutableStateOf<Set<String>>(emptySet()) }
    var independent by remember(userId) { mutableStateOf<Set<String>>(emptySet()) }
    var target by remember(userId) { mutableStateOf<CloneTarget?>(null) }
    var loading by remember(userId) { mutableStateOf(false) }
    var saving by remember(userId) { mutableStateOf(false) }
    var stopFailure by remember(userId) { mutableStateOf<ConfigurationStopException?>(null) }
    val busy = loading || saving
    var error by remember(userId) { mutableStateOf<Int?>(null) }
    var reload by remember(userId) { mutableStateOf(0) }
    var editedPackage by rememberSaveable(userId, expectedGeneration) { mutableStateOf<String?>(null) }
    var editedLabel by rememberSaveable(userId, expectedGeneration) { mutableStateOf<String?>(null) }
    var editedGeneration by rememberSaveable(userId, expectedGeneration) { mutableStateOf<Long?>(null) }
    val scopeNavigation = rememberNavController()
    LaunchedEffect(scopeNavigation) {
        var previousRoute: String? = null
        scopeNavigation.currentBackStackEntryFlow.collect { entry ->
            // A cancelled preview never changes this flow. Toolbar, hardware and committed
            // predictive returns all refresh the independent-profile badges exactly once.
            if (previousRoute == "editor" && entry.destination.route == "scope") reload++
            previousRoute = entry.destination.route
        }
    }

    LaunchedEffect(userId, expectedGeneration, reload, userChanges) {
        loading = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                synchronized(UsersRepository.mutationLock) {
                    val captured = CloneInstallCoordinator.captureTarget(userId)
                    check(expectedGeneration == null || expectedGeneration == captured.createTime) {
                        "User changed while editing device scope"
                    }
                    val populated = UsersRepository.cloneGroups().any {
                        it.id == userId && it.createTime == captured.createTime
                    }
                    val available = if (populated) repository.load(userId) else emptyList()
                    val packages = available.mapTo(linkedSetOf()) { it.packageName }
                    val selected = if (packages.isEmpty()) emptySet() else
                        DeviceSpoofManager.getScopePackages(userId, captured.createTime)?.intersect(packages) ?: packages
                    val overrides = packages.filterTo(linkedSetOf()) {
                        DeviceSpoofManager.hasAppProfile(it, userId, captured.createTime)
                    }
                    CloneInstallCoordinator.validateTarget(captured)
                    DeviceScopeSnapshot(captured, available, selected, overrides)
                }
            }
            target = loaded.target
            apps = loaded.apps
            targets = loaded.selected
            independent = loaded.independent
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = R.string.device_scope_load_failed
            NexLog.e("DeviceScope", "action=load userId=$userId", failure)
        } finally {
            loading = false
        }
    }

    fun change(packageName: String, checked: Boolean) {
        val captured = target ?: return
        if (loading || saving) return
        val requested = if (checked) targets + packageName else targets - packageName
        saving = true
        error = null
        coroutineScope.launch {
            try {
                var stoppingFailure: ConfigurationStopException? = null
                val accepted = withContext(Dispatchers.IO) {
                    synchronized(UsersRepository.mutationLock) {
                        CloneInstallCoordinator.validateTarget(captured)
                        val available = repository.packageNames(userId)
                        check(packageName in available) { "Scope app is no longer available" }
                        val accepted = requested.intersect(available)
                        try {
                            DeviceSpoofManager.saveScopePackages(userId, captured.createTime, accepted)
                        } catch (failure: ConfigurationStopException) {
                            stoppingFailure = failure
                        }
                        accepted
                    }
                }
                targets = accepted
                stopFailure = stoppingFailure
                reload++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = R.string.device_scope_save_failed
                NexLog.e("DeviceScope", "action=save userId=$userId", failure)
            } finally {
                saving = false
            }
        }
    }

    NexBoxNavHost(scopeNavigation, Modifier.fillMaxSize(), startDestination = "scope") {
        nexBoxComposable("editor") { entry ->
            val openedPackage = editedPackage
            if (openedPackage != null) {
                DeviceSpoofingScreen(
                    userId = userId,
                    packageName = openedPackage,
                    appLabel = editedLabel,
                    expectedGeneration = editedGeneration,
                    onBack = {
                        // Keep the editor's arguments alive until its exit transition completes.
                        scopeNavigation.popFrom(entry)
                    }
                )
            }
        }
        nexBoxComposable("scope") { entry ->
            NexBoxBackGuard(blocked = busy, allowPreview = false, onBlocked = {})
            Scaffold(topBar = {
                NexBoxTopAppBar(stringResource(R.string.device_random_scope), onBack = {
                    if (!busy && scopeNavigation.currentBackStackEntry == entry &&
                        entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onBack()
                })
            }) { padding ->
                if (apps == null && busy) {
                    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = NexBoxSpacing.screenPadding),
                        verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.md)) {
                        if (!apps.isNullOrEmpty() && (target?.createTime ?: 0L) > 0L) item { ScopeGroupHeader(groupName) }
                        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        val errorResource = error
                        if (errorResource != null) item {
                            Text(stringResource(errorResource), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { reload++ }, enabled = !busy) {
                                Text(stringResource(R.string.device_profile_retry))
                            }
                        }
                        val available = apps
                        if (!busy && errorResource == null && available != null && available.isEmpty()) item(key = "empty") {
                            ScopeAppEmptyState(Modifier.fillParentMaxSize())
                        }
                        items(available.orEmpty(), key = { it.packageName }) { app ->
                            ScopeAppRow(app, checked = app.packageName in targets, enabled = !busy,
                                onOpen = {
                                    target?.let { captured ->
                                        if (!loading && !saving) {
                                            editedGeneration = captured.createTime
                                            editedLabel = app.label
                                            editedPackage = app.packageName
                                            scopeNavigation.navigate("editor") { launchSingleTop = true }
                                        }
                                    }
                                },
                                badge = {
                                    if (app.packageName in independent) {
                                        NexBoxCompactBadge(stringResource(R.string.device_profile_independent))
                                    }
                                }
                            ) {
                                change(app.packageName, it)
                            }
                        }
                    }
                }
            }
        }
    }

    ConfigurationStopFailureDialog(stopFailure, onDismiss = { stopFailure = null })
}
