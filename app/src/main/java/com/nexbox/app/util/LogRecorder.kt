package com.nexbox.app.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/** Independent destinations: local recording never implicitly enables logcat output. */
data class LogSettings(
    val recordingEnabled: Boolean = false,
    val adbEnabled: Boolean = false
) {
    companion object {
        internal const val RECORDING_KEY = "logs_recording_enabled"
        internal const val ADB_KEY = "logs_adb_enabled"

        internal fun fromPreferences(values: Map<String, *>) = LogSettings(
            recordingEnabled = values[RECORDING_KEY] as? Boolean ?: false,
            adbEnabled = values[ADB_KEY] as? Boolean ?: false
        )
    }
}

/**
 * Serializes settings, snapshots and queued file operations on one monitor. File callbacks must
 * enqueue work, not do disk I/O. Keeping publication inside the lock prevents stale snapshots from
 * reappearing after a concurrent append/clear, and keeps disk operations in the same order as UI.
 */
internal class LogRecorder(
    private val capacity: Int = 3000,
    private val persist: (LogSettings) -> Unit,
    private val mirror: (NexLog.Level, String, String) -> Unit,
    private val append: (NexLog.Entry) -> Unit,
    private val clearFiles: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val buffer = ArrayDeque<NexLog.Entry>()
    private var nextId = 0L
    private val mutableSettings = MutableStateFlow(LogSettings())
    val settings = mutableSettings.asStateFlow()
    private val mutableEntries = MutableStateFlow<List<NexLog.Entry>>(emptyList())
    val entries = mutableEntries.asStateFlow()

    init { require(capacity > 0) }

    fun restoreSettings(settings: LogSettings) = synchronized(lock) {
        mutableSettings.value = settings
    }

    fun setRecordingEnabled(enabled: Boolean) = updateSettings { it.copy(recordingEnabled = enabled) }
    fun setAdbEnabled(enabled: Boolean) = updateSettings { it.copy(adbEnabled = enabled) }

    private fun updateSettings(update: (LogSettings) -> LogSettings): Boolean = synchronized(lock) {
        val next = update(mutableSettings.value)
        try {
            persist(next)
            mutableSettings.value = next
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun log(level: NexLog.Level, tag: String, message: () -> String) = synchronized(lock) {
        val config = mutableSettings.value
        if (!config.recordingEnabled && !config.adbEnabled) return@synchronized
        val text = message()
        if (config.adbEnabled) mirror(level, tag, text)
        if (config.recordingEnabled) {
            val entry = NexLog.Entry(clock(), level, tag, text, ++nextId)
            if (buffer.size == capacity) buffer.removeFirst()
            buffer.addLast(entry)
            mutableEntries.value = buffer.toList()
            append(entry)
        }
    }

    fun clear() = synchronized(lock) {
        buffer.clear()
        mutableEntries.value = emptyList()
        clearFiles()
    }
}

/** Filtering affects display only; the snapshot remains chronological for export. */
internal fun List<NexLog.Entry>.newestLogsFirst(minLevel: NexLog.Level?): List<NexLog.Entry> =
    asReversed().filter { minLevel == null || it.level.priority >= minLevel.priority }
