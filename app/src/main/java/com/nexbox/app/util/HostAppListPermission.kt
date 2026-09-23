package com.nexbox.app.util

import android.widget.Toast
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nexbox.app.R

internal data class HostAppListPermissionUi(
    val access: HostAppListAccess,
    val requesting: Boolean,
    val permanentlyDenied: Boolean,
    val retry: () -> Unit,
    val refresh: () -> Unit,
    val openSettings: () -> Unit
)

/** Injectable platform boundary; the production provider always reads the actual system state. */
internal interface HostAppListPermissionBackend {
    fun access(context: Context): HostAppListAccess
    fun wasRequested(context: Context): Boolean
    fun markRequested(context: Context)
    fun canRequest(context: Context): Boolean
}

internal val LocalHostAppListPermissionBackend = staticCompositionLocalOf<HostAppListPermissionBackend> {
    object : HostAppListPermissionBackend {
        override fun access(context: Context) = AppListPermission.access(context)
        override fun wasRequested(context: Context) = AppListPermission.wasRequested(context)
        override fun markRequested(context: Context) = AppListPermission.markRequested(context)
        override fun canRequest(context: Context) = AppListPermission.canRequest(context)
    }
}

/** One lifecycle/permission-result gate for every host enumeration entry point. */
@Composable
internal fun rememberHostAppListPermission(
    loadKey: Any? = Unit,
    enabled: Boolean = true,
    onReady: (forceRefresh: Boolean) -> Unit,
    onUnavailable: (HostAppListAccess) -> Unit
): HostAppListPermissionUi {
    val context = LocalContext.current
    val backend = LocalHostAppListPermissionBackend.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var access by remember(context, backend) { mutableStateOf(backend.access(context)) }
    var requesting by rememberSaveable { mutableStateOf(false) }
    var returningFromSettings by rememberSaveable { mutableStateOf(false) }
    var lastDelivered by remember(loadKey, enabled) { mutableStateOf<HostAppListAccess?>(null) }
    val ready by rememberUpdatedState(onReady)
    val unavailable by rememberUpdatedState(onUnavailable)
    val currentlyEnabled by rememberUpdatedState(enabled)

    fun publish(force: Boolean) {
        val next = backend.access(context)
        access = next
        if (!currentlyEnabled || requesting) return
        val previous = lastDelivered
        lastDelivered = next
        if (force || previous != next) NexLog.i("Permissions", "action=refreshHostAppList native=${next.native} vendor=${next.miui} canEnumerate=${next.canEnumerate} forced=$force")
        if (next.canEnumerate) {
            if (force || previous != next) ready(force || previous != null)
        } else if (force || previous != next) unavailable(next)
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requesting = false
        // Re-read the OEM permission bit; do not trust a stale resume or boolean result.
        publish(force = true)
    }

    fun openSettings() {
        returningFromSettings = true
        if (!AppListPermission.openSettings(context)) {
            returningFromSettings = false
            Toast.makeText(context, R.string.app_list_permission_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    fun request(force: Boolean, automatic: Boolean) {
        if (!currentlyEnabled || requesting) return
        publish(force)
        if (access.miui != MiuiAppListPermission.DENIED) return
        // Auto-prompt only before the first request. Denial never creates a resume/recompose loop.
        if (automatic && backend.wasRequested(context)) return
        if (!backend.canRequest(context)) {
            if (!automatic) openSettings()
            return
        }
        requesting = true
        try {
            backend.markRequested(context)
            launcher.launch(AppListPermission.MIUI_PERMISSION)
        }
        catch (error: RuntimeException) {
            NexLog.e("Permissions", "action=requestHostAppList failed", error)
            requesting = false
            publish(force = true)
            Toast.makeText(context, R.string.app_list_permission_request_failed, Toast.LENGTH_LONG).show()
        }
    }

    val evaluate by rememberUpdatedState<() -> Unit> {
        if (!requesting && currentlyEnabled) {
            val force = returningFromSettings
            returningFromSettings = false
            request(force, automatic = true)
        }
    }
    DisposableEffect(lifecycleOwner, loadKey, enabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) evaluate()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return HostAppListPermissionUi(access, requesting,
        access.miui == MiuiAppListPermission.DENIED && !backend.canRequest(context),
        retry = { request(force = true, automatic = false) }, refresh = { publish(force = true) }, openSettings = ::openSettings)
}
