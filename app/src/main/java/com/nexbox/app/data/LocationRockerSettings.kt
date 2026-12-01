package com.nexbox.app.data

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.nexbox.app.app.App
import com.nexbox.app.util.NexLog
import com.nexbox.core.NexBoxCore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal data class RockerPreferences(
    val enabled: Boolean = true,
    val speedKmh: Float = 18f,
    val autoLock: Boolean = true,
    val lockSeconds: Int = 3,
    val sizeDp: Int = 120,
    val opacity: Float = .75f,
    val baseX: Float = .75f,
    val baseY: Float = .45f,
    val positionRevision: Long = 0L
) {
    fun validate() {
        require(speedKmh.isFinite() && speedKmh in .5f..50f) { "speedKmh must be 0.5..50" }
        require(lockSeconds in setOf(2, 3, 5)) { "lockSeconds must be 2, 3 or 5" }
        require(baseX.isFinite() && baseY.isFinite() && baseX in 0f..1f && baseY in 0f..1f) { "Invalid rocker base position" }
        require(sizeDp in 96..180 && opacity.isFinite() && opacity in .3f..1f) { "Invalid rocker appearance" }
    }
    fun bundle() = Bundle().apply {
        putBoolean("enabled", enabled); putFloat("speedKmh", speedKmh); putBoolean("autoLock", autoLock)
        putInt("lockSeconds", lockSeconds); putInt("sizeDp", sizeDp); putFloat("opacity", opacity)
        putFloat("baseX", baseX); putFloat("baseY", baseY); putLong("positionRevision", positionRevision)
    }
    companion object {
        fun fromBundle(value: Bundle) = RockerPreferences(value.getBoolean("enabled"), value.getFloat("speedKmh"),
            value.getBoolean("autoLock"), value.getInt("lockSeconds"), value.getInt("sizeDp"), value.getFloat("opacity"), value.getFloat("baseX"), value.getFloat("baseY"),
            value.getLong("positionRevision")).also { it.validate() }
    }
}

/** Host-owned confirmed preferences and input fencing. Never read guest SharedPreferences. */
internal object LocationRockerSettings {
    internal val lock = Any()
    private val preferences by lazy { App.getContext().getSharedPreferences("location_rocker", Context.MODE_PRIVATE) }
    private var confirmed: RockerPreferences? = null
    private var version = UUID.randomUUID().toString()
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    fun uri(): Uri = Uri.parse("content://${NexBoxCore.getHostPkg()}.rocker/settings")
    fun read(): RockerPreferences = synchronized(lock) { readLocked() }
    internal fun versionLocked() = version
    internal fun readLocked(): RockerPreferences = confirmed ?: RockerPreferences(
        enabled = preferences.getBoolean("enabled", true), speedKmh = preferences.getFloat("speedKmh", 18f),
        autoLock = preferences.getBoolean("autoLock", true), lockSeconds = preferences.getInt("lockSeconds", 3),
        sizeDp = preferences.getInt("sizeDp", 120), opacity = preferences.getFloat("opacity", .75f),
        baseX = preferences.getFloat("baseX", .75f), baseY = preferences.getFloat("baseY", .45f),
        positionRevision = preferences.getLong("positionRevision", 0L)
    ).also { it.validate(); confirmed = it }
    fun isEnabled() = read().enabled
    fun loadState(repository: FakeLocationRepository, userId: Int, packageName: String, generation: Long): FakeLocationRockerState =
        synchronized(lock) { repository.loadRockerState(userId, packageName, generation)
            .copy(rockerEnabled = readLocked().enabled, rockerVersion = version) }
    fun move(repository: FakeLocationRepository, userId: Int, generation: Long, packageName: String,
        angle: Float, distance: Float, expectedVersion: String? = null): Boolean = synchronized(lock) {
        check(expectedVersion == null || expectedVersion == version) { "Rocker settings changed" }
        if (!readLocked().enabled) false else LocationRockerSessions.singleMove(repository, userId, generation, packageName, angle, distance)
    }
    fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }
    fun update(change: (RockerPreferences) -> RockerPreferences): LocationRockerSaveResult {
        val result = synchronized(lock) {
            val previous = readLocked()
            val next = change(previous).also { it.validate() }
            if (next == previous) return@synchronized LocationRockerSaveResult(true, previous, false)
            fun persist(value: RockerPreferences): Boolean = preferences.edit().putBoolean("enabled", value.enabled)
                .putFloat("speedKmh", value.speedKmh).putBoolean("autoLock", value.autoLock)
                .putInt("lockSeconds", value.lockSeconds).putInt("sizeDp", value.sizeDp).putFloat("opacity", value.opacity)
                .putFloat("baseX", value.baseX).putFloat("baseY", value.baseY)
                .putLong("positionRevision", value.positionRevision).commit()
            try {
                check(persist(next)) { "Rocker preference commit failed" }
                confirmed = null
                check(readLocked() == next) { "Rocker preference readback failed" }
                // Disable/appearance/lock changes retire old gestures. Speed-only refreshes are
                // adopted by the same session after an exact version transition, never by old ticks.
                version = UUID.randomUUID().toString()
                LocationRockerSessions.settingsChanged(previous, next)
                revision.value++
                LocationRockerSaveResult(true, next, false)
            } catch (failure: Exception) {
                confirmed = previous
                runCatching { check(persist(previous)) }.onFailure { NexLog.e("LocationRocker", "action=settings stage=rollbackFailed", it) }
                NexLog.e("LocationRocker", "action=settings stage=failed", failure)
                LocationRockerSaveResult(false, previous, false)
            }
        }
        if (!result.saved) return result
        val notified = runCatching { App.getContext().contentResolver.notifyChange(uri(), null); true }.getOrElse {
            NexLog.w("LocationRocker", "action=settings stage=notifyFailed", it); false
        }
        NexLog.i("LocationRocker", "action=settings stage=saved refreshNotified=$notified appsStopped=false")
        return result.copy(refreshNotified = notified)
    }
}
internal data class LocationRockerSaveResult(val saved: Boolean, val preferences: RockerPreferences, val refreshNotified: Boolean) {
    val enabled get() = preferences.enabled
}
