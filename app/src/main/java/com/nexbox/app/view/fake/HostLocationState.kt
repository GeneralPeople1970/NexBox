package com.nexbox.app.view.fake

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nexbox.app.data.HostLocationFix
import com.nexbox.app.data.HostLocationRepository
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.awaitCancellation

internal data class HostLocationUi(val locating: Boolean, val permissionGranted: Boolean, val request: () -> Unit)

@Composable
internal fun rememberHostLocation(
    lifecycle: Lifecycle,
    selectionVersion: State<Int>,
    repository: HostLocationRepository,
    selectionReady: Boolean,
    onLocation: (HostLocationFix?) -> Unit
): HostLocationUi {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val currentSelectionVersion by selectionVersion
    val deliver by rememberUpdatedState(onLocation)
    var pending by rememberSaveable { mutableStateOf(false) }
    var permissionPending by rememberSaveable { mutableStateOf(false) }
    var settingsPending by rememberSaveable { mutableStateOf(false) }
    var requestedSelectionVersion by rememberSaveable { mutableIntStateOf(0) }
    var requestVersion by rememberSaveable { mutableIntStateOf(0) }
    var permissionGranted by remember { mutableStateOf(repository.hasPermission()) }

    fun readPermission(): Boolean = repository.hasPermission().also { permissionGranted = it }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionPending = false
        readPermission()
    }

    fun request() {
        if (pending || permissionPending || settingsPending) return
        requestedSelectionVersion = currentSelectionVersion
        requestVersion++
        pending = true
        if (readPermission()) return
        val alreadyRequested = repository.wasPermissionRequested()
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (alreadyRequested && activity != null &&
            permissions.none(activity::shouldShowRequestPermissionRationale)) {
            settingsPending = true
            try {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")))
            } catch (error: Exception) {
                settingsPending = false
                NexLog.w("Location", "action=openHostLocationSettings failed", error)
            }
            return
        }
        permissionPending = true
        try {
            repository.markPermissionRequested()
            launcher.launch(permissions)
        } catch (error: Exception) {
            permissionPending = false
            NexLog.w("Location", "action=requestHostLocationPermission failed", error)
        }
    }

    val beginRequest by rememberUpdatedState<() -> Unit>(::request)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            readPermission()
            if (settingsPending) settingsPending = false
            awaitCancellation()
        }
    }

    LaunchedEffect(lifecycle, pending, permissionPending, settingsPending, requestVersion, selectionReady) {
        if (!pending || permissionPending || settingsPending || !selectionReady) return@LaunchedEffect
        // Leaving the foreground cancels all provider requests; an unfinished request resumes on return.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val fix = repository.locate()
            pending = false
            readPermission()
            if (requestedSelectionVersion == currentSelectionVersion) deliver(fix)
            awaitCancellation()
        }
    }

    return HostLocationUi(pending || permissionPending || settingsPending,
        permissionGranted) { beginRequest() }
}
