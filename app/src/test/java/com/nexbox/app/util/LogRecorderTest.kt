package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LogRecorderTest {
    private val disk = mutableListOf<NexLog.Entry>()
    private val logcat = mutableListOf<String>()
    private var saved = LogSettings()
    private var failSave = false
    private fun recorder(capacity: Int = 3000) = LogRecorder(
        capacity = capacity,
        persist = { if (failSave) error("storage unavailable") else saved = it },
        mirror = { _, _, text -> logcat += text },
        append = { disk += it },
        clearFiles = { disk.clear() },
        clock = { 123L }
    )

    @Test fun defaultsDoNotCollectOrEvaluateMessages() {
        val logger = recorder()
        logger.log(NexLog.Level.ERROR, "test") { error("must not build a stack trace while off") }
        assertEquals(LogSettings(), logger.settings.value)
        assertTrue(logger.entries.value.isEmpty())
        assertTrue(logcat.isEmpty())
        assertTrue(disk.isEmpty())
    }

    @Test fun recordingAndAdbAreIndependentInAllFourCombinations() {
        for (recording in listOf(false, true)) for (adb in listOf(false, true)) {
            disk.clear(); logcat.clear()
            val logger = recorder()
            logger.setRecordingEnabled(recording)
            logger.setAdbEnabled(adb)
            logger.log(NexLog.Level.INFO, "test") { "message" }
            assertEquals(if (recording) 1 else 0, logger.entries.value.size)
            assertEquals(if (recording) 1 else 0, disk.size)
            assertEquals(if (adb) listOf("message") else emptyList<String>(), logcat)
            assertEquals(LogSettings(recording, adb), saved)
        }
    }

    @Test fun stoppingRecordingPreservesHistoryAndDoesNotDisableAdb() {
        val logger = recorder()
        logger.setRecordingEnabled(true)
        logger.setAdbEnabled(true)
        logger.log(NexLog.Level.INFO, "test") { "before" }
        val snapshot = logger.entries.value
        logger.setRecordingEnabled(false)
        logger.log(NexLog.Level.ERROR, "test") { "after" }
        assertEquals(snapshot, logger.entries.value)
        assertEquals(snapshot, disk)
        assertEquals(listOf("before", "after"), logcat)
    }

    @Test fun settingsSurviveRecorderRecreation() {
        recorder().apply { setRecordingEnabled(true); setAdbEnabled(true) }
        val restored = recorder()
        restored.restoreSettings(saved)
        assertEquals(LogSettings(true, true), restored.settings.value)
    }

    @Test fun failedSaveRetainsPreviousState() {
        val logger = recorder()
        logger.setAdbEnabled(true)
        failSave = true
        assertFalse(logger.setRecordingEnabled(true))
        assertEquals(LogSettings(false, true), logger.settings.value)
    }

    @Test fun malformedPreferencesFallBackIndependently() {
        assertEquals(LogSettings(), LogSettings.fromPreferences(emptyMap<String, Any>()))
        assertEquals(LogSettings(false, true), LogSettings.fromPreferences(mapOf(
            LogSettings.RECORDING_KEY to "true", LogSettings.ADB_KEY to true)))
        assertEquals(LogSettings(true, false), LogSettings.fromPreferences(mapOf(
            LogSettings.RECORDING_KEY to true, LogSettings.ADB_KEY to 1)))
    }

    @Test fun boundedBufferRetainsLatestWithUniqueIdsEvenAtSameTimestamp() {
        val logger = recorder(2)
        logger.setRecordingEnabled(true)
        repeat(4) { value -> logger.log(NexLog.Level.DEBUG, "test") { "$value" } }
        assertEquals(listOf("2", "3"), logger.entries.value.map { it.message })
        assertEquals(listOf(3L, 4L), logger.entries.value.map { it.id })
        assertEquals(4, disk.size)
    }

    @Test fun clearResetsBothStoresWithoutChangingSettingsOrReusingIds() {
        val logger = recorder()
        logger.setRecordingEnabled(true)
        logger.log(NexLog.Level.INFO, "test") { "old" }
        val snapshot = logger.entries.value
        logger.clear()
        assertTrue(logger.entries.value.isEmpty())
        assertTrue(disk.isEmpty())
        assertTrue(logger.settings.value.recordingEnabled)
        logger.log(NexLog.Level.INFO, "test") { "new" }
        assertEquals("old", snapshot.single().message)
        assertTrue(logger.entries.value.single().id > snapshot.single().id)
    }

    @Test fun severityFilterIncludesHigherLevelsAndSortsNewestFirst() {
        val logger = recorder()
        logger.setRecordingEnabled(true)
        NexLog.Level.entries.forEach { level -> logger.log(level, "test") { level.label } }
        NexLog.Level.entries.forEach { minimum ->
            assertEquals(NexLog.Level.entries.filter { it.priority >= minimum.priority }.reversed(),
                logger.entries.value.newestLogsFirst(minimum).map { it.level })
        }
        assertEquals(NexLog.Level.entries.reversed(), logger.entries.value.newestLogsFirst(null).map { it.level })
        assertEquals(NexLog.Level.entries, logger.entries.value.map { it.level })
        assertTrue(NexLog.Level.entries.all { it.label.length > 1 })
    }

    @Test fun concurrentAppendClearAndSettingsPublishInFileOrder() {
        val logger = recorder(1000)
        logger.setRecordingEnabled(true)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val work = (0 until 400).map { value -> pool.submit {
                when {
                    value % 23 == 0 -> logger.clear()
                    value % 17 == 0 -> logger.setAdbEnabled(value % 2 == 0)
                    else -> logger.log(NexLog.Level.INFO, "test") { "$value" }
                }
            } }
            work.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(disk, logger.entries.value)
            val ids = logger.entries.value.map { it.id }
            assertEquals(ids.distinct().sorted(), ids)
        } finally { pool.shutdownNow() }
    }
}
