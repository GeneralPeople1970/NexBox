package com.nexbox.app.view.fake

import com.nexbox.app.util.NexLog

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EditLocation
import androidx.compose.material.icons.filled.Layers
import com.nexbox.app.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import androidx.compose.material3.MaterialTheme
import com.nexbox.app.ui.components.OutlinedButton
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import com.nexbox.app.data.FakeLocationPrefs
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.MapTilePreferences
import com.nexbox.app.data.MapTileSettings
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.LocalGlassAllowed
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.LocalNexBoxDarkTheme
import top.niunaijun.blackbox.BlackBoxCore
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
    onBack: () -> Unit = {}
) {
    // 玻璃采样由 NavDestination.routeAllowsGlass 在外壳层统一关闭。此处不再重复提供：
    // 导航栏是内容的兄弟节点，页面内的 provider 覆盖不到它。
    FakeLocationContent(userId, onBack)
}

@Composable
private fun FakeLocationContent(
    userId: Int,
    onBack: () -> Unit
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
    var appliedCount by rememberSaveable(userId) { mutableStateOf(0) }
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

    // 恢复上次的选点与开关状态；开启中则按当前应用列表重新应用一遍
    // （开关打开之后新增的克隆应用默认仍是 CLOSE_MODE）。
    LaunchedEffect(userId) {
        val restored = withContext(Dispatchers.IO) {
            val identity = runCatching {
                BlackBoxCore.get().getUsers().firstOrNull { it.id == userId }?.createTime
            }.getOrNull()?.takeIf { it > 0L }
            val point = FakeLocationPrefs.point(userId)
            val wasEnabled = FakeLocationPrefs.isEnabled(userId)
            val count = if (wasEnabled && point != null) {
                repo.applyGlobalLocation(userId, point.first, point.second)
            } else if (wasEnabled) {
                repo.enabledAppCount(userId)
            } else {
                0
            }
            RestoredLocation(identity, point, wasEnabled, count)
        }
        if (!restoredSelection || restored.identity != restoredIdentity) {
            latState.value = restored.point?.first ?: DEFAULT_LAT
            lonState.value = restored.point?.second ?: DEFAULT_LON
            restoredSelection = true
            restoredIdentity = restored.identity ?: 0L
        }
        enabled = restored.enabled
        appliedCount = restored.count.coerceAtLeast(0)
        serviceUnavailable = restored.count < 0 || restored.identity == null
        mapView.controller.setCenter(GeoPoint(latState.value, lonState.value))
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
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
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
        if (busy.value) return
        val latitude = latState.value
        val longitude = lonState.value
        busy.value = true
        scope.launch {
            try {
                val applied = withContext(Dispatchers.IO) { repo.applyGlobalLocation(userId, latitude, longitude) }
                if (applied < 0) {
                    serviceUnavailable = true
                    Toast.makeText(context, R.string.fake_location_operation_failed, Toast.LENGTH_SHORT).show()
                } else {
                    serviceUnavailable = false
                    enabled = true
                    appliedCount = applied
                    Toast.makeText(context, context.getString(R.string.set_location,
                        latitude.toString(), longitude.toString()), Toast.LENGTH_SHORT).show()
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
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) { repo.clearGlobalLocation(userId) }
                if (cleared) {
                    enabled = false
                    appliedCount = 0
                    serviceUnavailable = false
                    Toast.makeText(context, R.string.close_fake_location, Toast.LENGTH_SHORT).show()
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
                    IconButton(onClick = { sourceSaveFailed = false; showSourceDialog = true }) {
                        Icon(Icons.Default.Layers, stringResource(R.string.map_tile_source))
                    }
                    IconButton(onClick = { showCoordinateDialog = true }, enabled = !busy.value) {
                        Icon(Icons.Default.EditLocation, stringResource(R.string.map_manual_coordinates))
                    }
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

                    if (enabled) {
                        Spacer(modifier = Modifier.height(NexBoxSpacing.xs))
                        Text(
                            text = if (appliedCount > 0) {
                                stringResource(
                                    id = R.string.fake_location_applied_count,
                                    appliedCount
                                )
                            } else {
                                stringResource(id = R.string.fake_location_no_app)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (serviceUnavailable) {
                        Spacer(modifier = Modifier.height(NexBoxSpacing.xs))
                        Text(
                            text = stringResource(id = R.string.fake_location_operation_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = NexBoxSpacing.md)
                    ) {
                        Button(
                            onClick = { applyLocation() },
                            enabled = !busy.value,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.Check, contentDescription = null)
                            Spacer(modifier = Modifier.width(NexBoxSpacing.xs))
                            Text(text = stringResource(id = R.string.done))
                        }

                        if (enabled) {
                            Spacer(modifier = Modifier.width(NexBoxSpacing.sm))
                            OutlinedButton(
                                onClick = { clearLocation() },
                                enabled = !busy.value,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(imageVector = Icons.Default.Clear, contentDescription = null)
                                Spacer(modifier = Modifier.width(NexBoxSpacing.xs))
                                Text(text = stringResource(id = R.string.close_fake_location))
                            }
                        }
                    }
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
}

private data class RestoredLocation(
    val identity: Long?, val point: Pair<Double, Double>?, val enabled: Boolean, val count: Int
)
