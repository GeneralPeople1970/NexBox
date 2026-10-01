package com.nexbox.app.view.fake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nexbox.app.R
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.FakeLocationScopeSnapshot
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.LocalSettingsLayout
import com.nexbox.app.ui.components.NexBoxCompactBadge
import com.nexbox.app.ui.components.NexBoxEmptyState
import com.nexbox.app.ui.components.NexBoxPullToRefresh
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.ScopeAppEmptyState
import com.nexbox.app.ui.components.ScopeAppRow
import com.nexbox.app.ui.components.ScopeGroupHeader
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.components.rememberUserDisplayName
import com.nexbox.app.ui.components.usesMiuix
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.navigation.rememberPageRefreshLifecycle
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Location uses the same scope rows as modules, without a module-management launch action. */
@Composable
fun FakeLocationScopeScreen(
    userId: Int,
    onBack: () -> Unit = {},
    onOpenApp: (packageName: String, appLabel: String, generation: Long) -> Unit = { _, _, _ -> }
) {
    val repository = remember { FakeLocationRepository() }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val refreshLifecycle = rememberPageRefreshLifecycle()
    var snapshot by remember(userId) { mutableStateOf<FakeLocationScopeSnapshot?>(null) }
    var loading by remember(userId) { mutableStateOf(true) }
    var busy by remember(userId) { mutableStateOf(false) }
    var failed by remember(userId) { mutableStateOf(false) }
    var saveFailed by remember(userId) { mutableStateOf(false) }
    var refreshVersion by remember(userId) { mutableIntStateOf(0) }
    val busyNow by rememberUpdatedState(busy)
    val groupName = rememberUserDisplayName(userId)

    suspend fun load(): FakeLocationScopeSnapshot? = withContext(Dispatchers.IO) {
        // A group does not exist until its first clone. This is a normal empty state.
        if (UsersRepository.cloneGroups().none { it.id == userId }) null else repository.loadScope(userId)
    }

    DisposableEffect(refreshLifecycle, userId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && !busyNow) refreshVersion++
        }
        refreshLifecycle.addObserver(observer)
        onDispose { refreshLifecycle.removeObserver(observer) }
    }
    LaunchedEffect(userId, refreshVersion) {
        loading = true
        try {
            snapshot = load()
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failed = true
            NexLog.w("Location", "action=loadScope userId=$userId", error)
        } finally { loading = false }
    }

    fun setSelected(packageName: String, checked: Boolean) {
        val current = snapshot ?: return
        if (busy || loading || failed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val selected = if (checked) current.selectedPackages + packageName else current.selectedPackages - packageName
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(repository.saveScope(userId, current.createTime, selected)) { "Could not save location scope" }
                }
                snapshot = load()
                failed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                NexLog.w("Location", "action=saveScope userId=$userId", error)
                saveFailed = true
                // The repository rolls back, but a failed remote rollback still needs read-back.
                try { snapshot = load() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (reloadError: Exception) {
                    failed = true
                    NexLog.w("Location", "action=reloadScope userId=$userId", reloadError)
                }
            } finally { busy = false }
        }
    }

    CompositionLocalProvider(LocalSettingsLayout provides true) {
        Scaffold(topBar = {
            NexBoxTopAppBar(title = stringResource(R.string.location_scope_title), onBack = onBack)
        }) { padding ->
            NexBoxPullToRefresh(refreshing = loading, onRefresh = { if (!busy) refreshVersion++ },
                enabled = !busy, modifier = Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(Modifier.fillMaxSize().testTag("location-scope-list"),
                    contentPadding = PaddingValues(
                        horizontal = if (usesMiuix()) NexBoxSpacing.settingsPageInset else NexBoxSpacing.screenPadding,
                        vertical = NexBoxSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!failed && !snapshot?.apps.isNullOrEmpty()) {
                        item(key = "group") { ScopeGroupHeader(groupName) }
                    }
                    if (failed) {
                        item(key = "error") {
                            NexBoxEmptyState(message = stringResource(R.string.location_scope_load_failed),
                                modifier = Modifier.fillParentMaxSize())
                        }
                    } else if (!loading && snapshot?.apps.isNullOrEmpty()) {
                        item(key = "empty") {
                            ScopeAppEmptyState(Modifier.fillParentMaxSize())
                        }
                    } else {
                        items(snapshot?.apps.orEmpty(), key = { it.packageName }) { app ->
                            ScopeAppRow(app, checked = app.packageName in snapshot?.selectedPackages.orEmpty(),
                                enabled = !busy && !loading,
                                onOpen = {
                                    snapshot?.let { current ->
                                        if (!busy && !loading && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                            onOpenApp(app.packageName, app.label, current.createTime)
                                        }
                                    }
                                },
                                badge = {
                                    if (app.packageName in snapshot?.independentPackages.orEmpty()) {
                                        NexBoxCompactBadge(stringResource(R.string.location_app_independent))
                                    }
                                },
                                onToggle = { setSelected(app.packageName, it) })
                        }
                    }
                }
            }
        }
    }
    if (saveFailed) AlertDialog(onDismissRequest = { saveFailed = false },
        title = { Text(stringResource(R.string.location_scope_save_failed)) },
        confirmButton = { TextButton(onClick = { saveFailed = false }) { Text(stringResource(R.string.done)) } })
}
