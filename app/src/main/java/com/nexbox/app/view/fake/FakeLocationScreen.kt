package com.nexbox.app.view.fake

import com.nexbox.app.util.NexLog

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import com.nexbox.app.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import com.nexbox.app.ui.components.Icon
import androidx.compose.material3.MaterialTheme
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.components.ListItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderBase
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import com.nexbox.app.R
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.MapTilePreferences
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.LocalNexBoxDarkTheme
import java.util.Locale

private const val DEFAULT_LAT = 39.9042
private const val DEFAULT_LON = 116.4074

/**
 * 虚拟定位。
 *
 * osmdroid 的 `MapView` 有明确的生命周期要求：`onResume` / `onPause` 必须被转发，
 * `onDetach()` 必须被调用（否则瓦片线程和 `cache.db` 连接不会释放，反复进出该
 * 页面会产生第二个 MapView 打开同一个数据库，进而锁死不再加载瓦片）。
 * 这里用 [AndroidView] 的 `onRelease` 保证 `onDetach()` 只会被调用一次。
 *
 * 注意：`onDetach()` 之后 MapView 永久不可用，因此绝不能把它放在比本屏幕
 * 存活更久的地方（例如 ViewModel）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FakeLocationScreen(
    userId: Int = 0,
    onBack: () -> Unit = {},
    onOpenScope: () -> Unit = {},
    onCloneApps: () -> Unit = {}
) {
    // 玻璃采样由 NavDestination.routeAllowsGlass 在外壳层统一关闭。此处不再重复提供：
    // 导航栏是内容的兄弟节点，页面内的 provider 覆盖不到它。
    FakeLocationContent(userId, onBack, onOpenScope, onCloneApps)
}

@Composable
private fun FakeLocationContent(
    userId: Int,
    onBack: () -> Unit,
    onOpenScope: () -> Unit,
    onCloneApps: () -> Unit
) {
    val context = LocalContext.current
    val repo = remember { FakeLocationRepository() }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Keep a draft selection when appearance, navigation or configuration changes.
    val latState = rememberSaveable(userId) { mutableStateOf(DEFAULT_LAT) }
    val lonState = rememberSaveable(userId) { mutableStateOf(DEFAULT_LON) }
    var restoredSelection by rememberSaveable(userId) { mutableStateOf(false) }
    var enabled by rememberSaveable(userId) { mutableStateOf(false) }
    var noClonedApps by rememberSaveable(userId) { mutableStateOf(false) }
    var showCloneGuide by rememberSaveable(userId) { mutableStateOf(false) }
    var showScopeGuide by rememberSaveable(userId) { mutableStateOf(false) }
    var restoring by remember(userId) { mutableStateOf(true) }
    var profileRefresh by remember(userId) { mutableIntStateOf(0) }
    var serviceUnavailable by rememberSaveable(userId) { mutableStateOf(false) }
    var restoredIdentity by rememberSaveable(userId) { mutableLongStateOf(0L) }
    val busy = remember(userId) { mutableStateOf(false) }
    val mapPreferences = remember(context.applicationContext) { MapTilePreferences(context) }
    var mapSettings by remember { mutableStateOf(mapPreferences.read()) }
    val darkTheme = LocalNexBoxDarkTheme.current
    val mapSource = remember(mapSettings, darkTheme) { mapSettings.source(darkTheme) }
    var showSourceDialog by rememberSaveable { mutableStateOf(false) }
    var showCoordinateDialog by rememberSaveable { mutableStateOf(false) }
    var savingSource by remember { mutableStateOf(false) }
    var sourceSaveFailed by remember { mutableStateOf(false) }
    var mapUnavailable by remember { mutableStateOf(false) }
    var receivedTile by remember { mutableStateOf(false) }
    var retryToken by remember { mutableLongStateOf(0L) }

    val mapView = remember(context, userId) {
        MapView(context).apply {
            setTileSource(mapSource.asTileSource())
            setMultiTouchControls(true)
            controller.setZoom(12.0)
            controller.setCenter(GeoPoint(latState.value, lonState.value))
        }
    }
    val marker = remember(mapView) {
        Marker(mapView).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
    }

    // Restore only the saved scope. Newly cloned apps stay off after the first explicit save.
    LaunchedEffect(userId, profileRefresh) {
        restoring = true
        try {
            val restored = withContext(Dispatchers.IO) {
                val user = UsersRepository.users().firstOrNull { it.id == userId }
                if (user == null) RestoredLocation(null, null, false, 0, false) else {
                    val current = repo.loadScope(userId)
                    val point = current.point
                    val applied = if (!current.enabled) 0 else if (point == null) -1 else {
                        repo.applyGlobalLocation(userId, point.first, point.second, current.createTime)
                    }
                    RestoredLocation(current.createTime, point, current.enabled && applied != 0,
                        current.apps.size, applied < 0)
                }
            }
            if (!restoredSelection || (restored.identity ?: 0L) != restoredIdentity) {
                latState.value = restored.point?.first ?: DEFAULT_LAT
                lonState.value = restored.point?.second ?: DEFAULT_LON
                restoredSelection = true
                restoredIdentity = restored.identity ?: 0L
            }
            enabled = restored.enabled
            noClonedApps = restored.appCount == 0
            serviceUnavailable = restored.failed
            mapView.controller.setCenter(GeoPoint(latState.value, lonState.value))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            serviceUnavailable = true
            NexLog.w("Location", "action=restoreFromScreen userId=$userId", error)
        } finally { restoring = false }
    }

    // A source switch keeps the camera/selected WGS-84 point and only changes the tile provider.
    LaunchedEffect(mapView, mapSource, retryToken) {
        NexLog.i("Map", "action=loadTiles provider=${mapSettings.provider} cache=${mapSource.cacheName} retry=$retryToken")
        receivedTile = false
        mapUnavailable = false
        mapView.setTileSource(mapSource.asTileSource())
        if (mapView.zoomLevelDouble > mapSource.maxZoom) mapView.controller.setZoom(mapSource.maxZoom.toDouble())
        mapView.invalidate()
        delay(12_000)
        if (!receivedTile) {
            mapUnavailable = true
            NexLog.w("Map", "action=loadTiles stage=timeout provider=${mapSettings.provider} waitMs=12000")
        }
    }

    // 地图交互与生命周期转发。点击回调直接写状态持有者——它由 rememberSaveable
    // 保证跨重组稳定，不存在捕获陈旧值的问题。
    DisposableEffect(mapView, lifecycleOwner) {
        val events = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(point: GeoPoint): Boolean {
                if (busy.value) return true
                latState.value = point.latitude
                lonState.value = point.longitude
                return true
            }

            override fun longPressHelper(point: GeoPoint): Boolean = false
        })
        mapView.overlays.add(events)
        mapView.overlays.add(marker)
        val tileEvents = Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                MapTileProviderBase.MAPTILE_SUCCESS_ID -> {
                    if (!receivedTile) NexLog.i("Map", "action=loadTiles stage=firstTileReady")
                    receivedTile = true; mapUnavailable = false
                }
                MapTileProviderBase.MAPTILE_FAIL_ID -> {
                    if (!mapUnavailable) NexLog.w("Map", "action=loadTiles stage=providerFailure")
                    mapUnavailable = true
                }
            }
            false
        }
        mapView.tileProvider.tileRequestCompleteHandlers.add(tileEvents)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    mapView.onResume()
                    if (!busy.value) profileRefresh++
                }
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.overlays.clear()
            mapView.tileProvider.tileRequestCompleteHandlers.remove(tileEvents)
            tileEvents.removeCallbacksAndMessages(null)
        }
    }

    // 选点变化时同步标记位置
    LaunchedEffect(latState.value, lonState.value) {
        marker.position = GeoPoint(latState.value, lonState.value)
        mapView.invalidate()
    }

    fun applyLocation() {
        if (busy.value || restoring) return
        val latitude = latState.value
        val longitude = lonState.value
        busy.value = true
        scope.launch {
            try {
                val current = withContext(Dispatchers.IO) {
                    if (UsersRepository.users().none { it.id == userId }) null else repo.loadScope(userId)
                }
                if (current == null || current.apps.isEmpty()) {
                    noClonedApps = true
                    serviceUnavailable = false
                    showCloneGuide = true
                    return@launch
                }
                noClonedApps = false
                if (current.selectedPackages.isEmpty()) {
                    showScopeGuide = true
                    return@launch
                }
                val applied = withContext(Dispatchers.IO) {
                    repo.applyGlobalLocation(userId, latitude, longitude,
                        restoredIdentity.takeIf { it > 0L } ?: current.createTime)
                }
                if (applied < 0) {
                    serviceUnavailable = true
                    Toast.makeText(context, R.string.fake_location_operation_failed, Toast.LENGTH_SHORT).show()
                } else {
                    serviceUnavailable = false
                    enabled = applied > 0
                    if (applied == 0) showScopeGuide = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                NexLog.e("Location", "action=applyFromScreen userId=$userId", error)
                serviceUnavailable = true
                Toast.makeText(context, R.string.fake_location_operation_failed, Toast.LENGTH_SHORT).show()
            } finally {
                if (currentCoroutineContext().isActive) busy.value = false
            }
        }
    }

    fun clearLocation() {
        if (busy.value || restoring) return
        busy.value = true
        scope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) {
                    repo.clearGlobalLocation(userId, restoredIdentity.takeIf { it > 0L })
                }
                if (cleared) {
                    enabled = false
                    serviceUnavailable = false
                } else {
                    serviceUnavailable = true
                    Toast.makeText(context, R.string.fake_location_operation_failed, Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                NexLog.e("Location", "action=clearFromScreen userId=$userId", error)
                serviceUnavailable = true
                Toast.makeText(context, R.string.fake_location_operation_failed, Toast.LENGTH_SHORT).show()
            } finally {
                if (currentCoroutineContext().isActive) busy.value = false
            }
        }
    }

    Scaffold(
        topBar = {
            NexBoxTopAppBar(
                title = stringResource(id = R.string.fake_location),
                onBack = onBack,
                actions = {
                    FakeLocationMoreMenu(enabled = !busy.value && !restoring,
                        onMapSource = { sourceSaveFailed = false; showSourceDialog = true },
                        onCoordinates = { showCoordinateDialog = true })
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(
                factory = { mapView },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.onDetach() }
            )

            if (mapUnavailable) {
                NexBoxCard(modifier = Modifier.align(Alignment.TopCenter).padding(NexBoxSpacing.screenPadding)) {
                    Column(Modifier.padding(NexBoxSpacing.md)) {
                        Text(stringResource(R.string.map_tiles_unavailable), style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { retryToken++ }) { Text(stringResource(R.string.map_tiles_retry)) }
                            TextButton(onClick = { showSourceDialog = true }) { Text(stringResource(R.string.map_tile_source)) }
                        }
                    }
                }
            }

            NexBoxCard(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .heightIn(max = maxHeight * 0.64f)
                    .padding(NexBoxSpacing.screenPadding)
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(NexBoxSpacing.cardPadding)) {
                    Text(
                        text = stringResource(id = R.string.fake_location_pick),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(mapSource.attribution, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(NexBoxSpacing.xs))
                    Text(
                        text = stringResource(
                            id = R.string.fake_location_coords,
                            String.format(Locale.US, "%.4f", lonState.value),
                            String.format(Locale.US, "%.4f", latState.value)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (serviceUnavailable) {
                        Spacer(modifier = Modifier.height(NexBoxSpacing.xs))
                        Text(
                            text = stringResource(id = R.string.fake_location_operation_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    // One dedicated navigation row; the action controls never share its line.
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.location_scope_title)) },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth().padding(top = NexBoxSpacing.sm)
                            .testTag("location-open-scope")
                            .clickable(enabled = !busy.value && !restoring) {
                                onOpenScope()
                            }
                    )
                    FakeLocationActions(
                        simulationEnabled = enabled,
                        enabled = !busy.value && !restoring,
                        onApply = ::applyLocation,
                        onDisable = ::clearLocation,
                        modifier = Modifier.fillMaxWidth().padding(top = NexBoxSpacing.md)
                    )
                }
            }
        }
    }

    if (showSourceDialog) MapSourceDialog(mapSettings, savingSource, sourceSaveFailed, onSave = { candidate ->
        savingSource = true
        sourceSaveFailed = false
        scope.launch {
            try {
                if (withContext(Dispatchers.IO) { mapPreferences.save(candidate) }) {
                    mapSettings = candidate
                    showSourceDialog = false
                } else sourceSaveFailed = true
            } finally {
                if (currentCoroutineContext().isActive) savingSource = false
            }
        }
    }, onDismiss = { showSourceDialog = false })

    if (showCoordinateDialog) CoordinateDialog(latState.value, lonState.value, onSelected = { latitude, longitude ->
        latState.value = latitude
        lonState.value = longitude
        mapView.controller.animateTo(GeoPoint(latitude, longitude))
        showCoordinateDialog = false
    }, onDismiss = { showCoordinateDialog = false })

    if (showCloneGuide) AlertDialog(
        onDismissRequest = { showCloneGuide = false },
        title = { Text(stringResource(R.string.location_clone_required_title)) },
        confirmButton = {
            TextButton(onClick = { showCloneGuide = false; onCloneApps() }) {
                Text(stringResource(R.string.location_clone_action))
            }
        },
        dismissButton = {
            TextButton(onClick = { showCloneGuide = false }) { Text(stringResource(R.string.cancel)) }
        }
    )
    if (showScopeGuide) AlertDialog(
        onDismissRequest = { showScopeGuide = false },
        title = { Text(stringResource(R.string.location_scope_required_title)) },
        confirmButton = {
            TextButton(onClick = { showScopeGuide = false; onOpenScope() }) {
                Text(stringResource(R.string.location_scope_action))
            }
        },
        dismissButton = {
            TextButton(onClick = { showScopeGuide = false }) { Text(stringResource(R.string.cancel)) }
        }
    )
}

private data class RestoredLocation(
    val identity: Long?,
    val point: Pair<Double, Double>?,
    val enabled: Boolean,
    val appCount: Int,
    val failed: Boolean
)
