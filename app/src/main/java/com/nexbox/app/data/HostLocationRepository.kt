package com.nexbox.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.concurrent.Executor

internal data class HostLocationFix(val latitude: Double, val longitude: Double, val approximate: Boolean)

internal class HostLocationRepository(context: Context) {
    private val context = context.applicationContext
    private val preferences = this.context.getSharedPreferences("host_location", Context.MODE_PRIVATE)

    fun hasPermission(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
        granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun wasPermissionRequested(): Boolean = preferences.getBoolean("permission_requested", false)

    fun markPermissionRequested() {
        preferences.edit().putBoolean("permission_requested", true).apply()
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    suspend fun locate(): HostLocationFix? = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext null
        val manager = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        try {
            val precise = granted(Manifest.permission.ACCESS_FINE_LOCATION)
            val providers = listOfNotNull(
                LocationManager.FUSED_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER.takeIf { precise }
            ).filter { manager.hasProvider(it) && manager.isProviderEnabled(it) }
            if (providers.isEmpty()) return@withContext null
            val location = withTimeoutOrNull(10_000L) {
                coroutineScope {
                    val results = Channel<Location?>(Channel.UNLIMITED)
                    val requests = providers.map { provider ->
                        launch { results.send(awaitFix(manager, provider)) }
                    }
                    try {
                        repeat(providers.size) {
                            val candidate = results.receive()
                            if (candidate != null) return@coroutineScope candidate
                        }
                        null
                    } finally {
                        requests.forEach { it.cancel() }
                        results.close()
                    }
                }
            }
            if (!hasPermission()) return@withContext null
            location?.let {
                HostLocationFix(it.latitude, it.longitude, !granted(Manifest.permission.ACCESS_FINE_LOCATION))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            NexLog.w("Location", "action=locateHost unavailable", error)
            null
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitFix(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                manager.getCurrentLocation(provider, signal, callbackExecutor) { location ->
                    val recent = location?.takeIf {
                        val age = SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos
                        age in 0L..120_000_000_000L && isValidWgs84Point(it.latitude, it.longitude)
                    }
                    if (continuation.isActive) continuation.resume(recent)
                }
            } catch (error: Exception) {
                if (continuation.isActive) {
                    NexLog.w("Location", "action=locateHost provider=$provider unavailable", error)
                    continuation.resume(null)
                }
            }
        }

    companion object {
        const val DEFAULT_LATITUDE = 39.9042
        const val DEFAULT_LONGITUDE = 116.4074
        private val callbackExecutor = Executor { it.run() }
    }
}
