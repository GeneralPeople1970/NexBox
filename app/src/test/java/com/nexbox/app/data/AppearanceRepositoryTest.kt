package com.nexbox.app.data

import android.content.SharedPreferences
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceRepositoryTest {
    @Test
    fun freshInstallUsesMaterialSystemAndNoGlassWithoutCreatingLegacyChoice() {
        val preferences = MemoryPreferences()

        val repository = AppearanceRepository(preferences)

        assertEquals(AppearanceSettings(), repository.settings.value)
        assertEquals(emptyMap<String, Any>(), preferences.all)
        assertEquals(0, preferences.writeCount.get())
    }

    @Test
    fun migratesBothExistingLegacyChoicesWithoutRemovingOtherPreferences() {
        listOf(true to ThemeMode.DARK, false to ThemeMode.LIGHT).forEach { (legacy, expected) ->
            val preferences = MemoryPreferences(mapOf(LEGACY to legacy, "other_setting" to "kept"))

            val repository = AppearanceRepository(preferences)

            assertEquals(expected, repository.settings.value.themeMode)
            assertEquals(expected.storedValue, preferences.all[THEME])
            assertEquals(legacy, preferences.all[LEGACY])
            assertEquals("kept", preferences.all["other_setting"])
            assertEquals(1, preferences.writeCount.get())
        }
    }

    @Test
    fun anExplicitThemeAlwaysWinsOverLegacyAndIsNotRewritten() {
        ThemeMode.entries.forEach { mode ->
            val preferences = MemoryPreferences(mapOf(THEME to mode.storedValue, LEGACY to true))

            val repository = AppearanceRepository(preferences)

            assertEquals(mode, repository.settings.value.themeMode)
            assertEquals(0, preferences.writeCount.get())
        }
    }

    @Test
    fun invalidExistingThemeDoesNotTriggerLegacyMigration() {
        listOf("future-theme", 42, true).forEach { invalid ->
            val preferences = MemoryPreferences(mapOf(THEME to invalid, LEGACY to true))

            assertEquals(ThemeMode.SYSTEM, AppearanceRepository(preferences).settings.value.themeMode)
            assertEquals(invalid, preferences.all[THEME])
            assertEquals(0, preferences.writeCount.get())
        }
    }

    @Test
    fun malformedLegacyValueIsNotTreatedAsAnExplicitLightChoice() {
        val preferences = MemoryPreferences(mapOf(LEGACY to "false"))

        assertEquals(AppearanceSettings(), AppearanceRepository(preferences).settings.value)
        assertFalse(preferences.contains(THEME))
    }

    @Test
    fun wrongTypesAndUnknownEnumsFallBackWithoutDiscardingValidFields() {
        val preferences = MemoryPreferences(mapOf(STYLE to 7, THEME to "dark", GLASS to "true"))
        val repository = AppearanceRepository(preferences)

        assertEquals(AppearanceSettings(themeMode = ThemeMode.DARK), repository.settings.value)

        preferences.edit().putString(STYLE, "miuix").putString(THEME, "future").putBoolean(GLASS, true).apply()

        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.SYSTEM, true), repository.settings.value)
        assertEquals(UiStyle.MATERIAL3, UiStyle.fromStoredValue("future"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStoredValue(null))
    }

    @Test
    fun allThreeChoicesSurviveRepositoryRecreation() {
        val preferences = MemoryPreferences()
        val repository = AppearanceRepository(preferences)

        repository.setUiStyle(UiStyle.MIUIX)
        repository.setThemeMode(ThemeMode.DARK)
        repository.setLiquidGlassEnabled(true)

        val restored = AppearanceRepository(preferences)
        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true), restored.settings.value)
        assertEquals(repository.settings.value, restored.settings.value)
    }

    @Test
    fun predictiveBackChoicePersistsIndependentlyOfTheThemeAndExistingGlassKey() {
        val preferences = MemoryPreferences(mapOf(GLASS to true, "unrelated" to "kept"))
        val repository = AppearanceRepository(preferences)
        assertFalse(repository.settings.value.predictiveBackEnabled)

        repository.setPredictiveBackEnabled(true)
        repository.setUiStyle(UiStyle.MIUIX)
        repository.setThemeMode(ThemeMode.DARK)

        val restored = AppearanceRepository(preferences)
        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true, true), restored.settings.value)
        assertEquals("kept", preferences.all["unrelated"])
        restored.setPredictiveBackEnabled(false)
        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true, false), repository.settings.value)
    }

    @Test
    fun invalidPredictiveBackPreferenceFallsBackAndExternalUpdatesAreObserved() {
        val key = AppearanceRepository.KEY_PREDICTIVE_BACK
        val preferences = MemoryPreferences(mapOf(key to "true", GLASS to true))
        val repository = AppearanceRepository(preferences)
        assertFalse(repository.settings.value.predictiveBackEnabled)
        assertTrue(repository.settings.value.liquidGlassEnabled)

        preferences.edit().putBoolean(key, true).apply()
        assertTrue(repository.settings.value.predictiveBackEnabled)
        preferences.edit().remove(key).apply()
        assertFalse(repository.settings.value.predictiveBackEnabled)
    }

    @Test
    fun styleAndGlassRemainIndependentAndNeverClearUnrelatedSettings() {
        val preferences = MemoryPreferences(mapOf("other_setting" to 73))
        val repository = AppearanceRepository(preferences)
        repository.setThemeMode(ThemeMode.LIGHT)
        repository.setLiquidGlassEnabled(true)

        UiStyle.entries.forEach { style ->
            repository.setUiStyle(style)
            assertEquals(AppearanceSettings(style, ThemeMode.LIGHT, true), repository.settings.value)
        }
        repository.setUiStyle(UiStyle.MIUIX)
        repository.setLiquidGlassEnabled(false)

        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.LIGHT, false), repository.settings.value)
        assertEquals(73, preferences.all["other_setting"])
        assertFalse(preferences.contains(LEGACY))
    }

    @Test
    fun allThemeModesCanBeSelectedWithoutCallingAndroidThemeApis() {
        val preferences = MemoryPreferences()
        val repository = AppearanceRepository(preferences)

        ThemeMode.entries.forEach { mode ->
            repository.setThemeMode(mode)
            assertEquals(mode, repository.settings.value.themeMode)
            assertEquals(mode.storedValue, preferences.all[THEME])
        }
    }

    @Test
    fun settersPublishImmediatelyEvenWhenPlatformCallbacksAreDelayed() {
        val preferences = MemoryPreferences().apply { notifyImmediately = false }
        val repository = AppearanceRepository(preferences)

        repository.setUiStyle(UiStyle.MIUIX)
        repository.setLiquidGlassEnabled(true)
        repository.setThemeMode(ThemeMode.DARK)
        repository.setUiStyle(UiStyle.MATERIAL3)

        val expected = AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.DARK, true)
        assertEquals(expected, repository.settings.value)
        preferences.dispatchPendingChanges()
        assertEquals(expected, repository.settings.value)
    }

    @Test
    fun externalChangesAndClearRefreshTheStateButUnrelatedChangesDoNot() {
        val preferences = MemoryPreferences()
        val repository = AppearanceRepository(preferences)
        val readsBeforeUnrelatedChange = preferences.snapshotReads.get()

        preferences.edit().putString("unrelated", "value").apply()
        assertEquals(readsBeforeUnrelatedChange, preferences.snapshotReads.get())

        preferences.edit().putString(STYLE, "miuix").putString(THEME, "dark").putBoolean(GLASS, true).apply()
        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true), repository.settings.value)

        preferences.edit().clear().apply()
        assertEquals(AppearanceSettings(), repository.settings.value)
    }

    @Test
    fun listenerIsRegisteredBeforeTheInitialSnapshot() {
        val preferences = MemoryPreferences().apply {
            onRegistration = { edit().putString(STYLE, "miuix").putBoolean(GLASS, true).apply() }
        }

        assertEquals(
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.SYSTEM, true),
            AppearanceRepository(preferences).settings.value
        )
    }

    @Test
    fun rejectedWritesKeepTheSelectionEmitAnErrorAndCanBeRetried() = runBlocking {
        val preferences = MemoryPreferences(mapOf(THEME to "dark"))
        val repository = AppearanceRepository(preferences)
        val failure = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) { repository.saveErrors.first() }
        }
        preferences.rejectWrites = true

        repository.setUiStyle(UiStyle.MIUIX)

        failure.await()
        assertEquals(AppearanceSettings(themeMode = ThemeMode.DARK), repository.settings.value)
        assertFalse(preferences.contains(STYLE))

        preferences.rejectWrites = false
        repository.setUiStyle(UiStyle.MIUIX)
        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK), repository.settings.value)
    }

    @Test
    fun failedMigrationKeepsTheLegacyChoiceDuringLaterIndependentEdits() {
        val preferences = MemoryPreferences(mapOf(LEGACY to true)).apply { rejectWrites = true }
        val repository = AppearanceRepository(preferences)

        assertEquals(ThemeMode.DARK, repository.settings.value.themeMode)
        assertFalse(preferences.contains(THEME))

        preferences.rejectWrites = false
        repository.setLiquidGlassEnabled(true)
        assertEquals(AppearanceSettings(themeMode = ThemeMode.DARK, liquidGlassEnabled = true), repository.settings.value)

        val restored = AppearanceRepository(preferences)
        assertEquals(repository.settings.value, restored.settings.value)
        assertEquals("dark", preferences.all[THEME])
    }

    @Test
    fun failedReadsRetainKnownStateAndDoNotUndoSuccessfulEdits() {
        val preferences = MemoryPreferences(mapOf(STYLE to "miuix", THEME to "dark"))
        val repository = AppearanceRepository(preferences)
        preferences.rejectReads = true

        repository.setLiquidGlassEnabled(true)

        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true), repository.settings.value)
        preferences.rejectReads = false
        assertEquals(repository.settings.value, AppearanceRepository(preferences).settings.value)
    }

    @Test
    fun unavailableInitialReadUsesDefaultsAndCanRecover() {
        val preferences = MemoryPreferences(mapOf(STYLE to "miuix")).apply { rejectReads = true }
        val repository = AppearanceRepository(preferences)
        assertEquals(AppearanceSettings(), repository.settings.value)

        preferences.rejectReads = false
        repository.setLiquidGlassEnabled(true)

        assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.SYSTEM, true), repository.settings.value)
    }

    @Test
    fun concurrentWritersPreserveEveryIndependentChoiceAndPublishTheLatestSnapshot() {
        val preferences = MemoryPreferences(mapOf("other_setting" to "preserved"))
        val repository = AppearanceRepository(preferences)
        val secondRepository = AppearanceRepository(preferences)
        val ready = CountDownLatch(3)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(3)
        val operations = listOf<() -> Unit>(
            {
                repeat(250) { repository.setUiStyle(UiStyle.entries[it % UiStyle.entries.size]) }
                repository.setUiStyle(UiStyle.MIUIX)
            },
            {
                repeat(250) { secondRepository.setThemeMode(ThemeMode.entries[it % ThemeMode.entries.size]) }
                secondRepository.setThemeMode(ThemeMode.DARK)
            },
            {
                repeat(250) { repository.setLiquidGlassEnabled(it % 2 == 0) }
                repository.setLiquidGlassEnabled(true)
            }
        )
        try {
            val tasks = operations.map { operation ->
                pool.submit {
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    operation()
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }

            val expected = AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true)
            assertEquals(expected, repository.settings.value)
            assertEquals(expected, secondRepository.settings.value)
            assertEquals(expected, AppearanceRepository(preferences).settings.value)
            assertEquals("preserved", preferences.all["other_setting"])
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }

    private companion object {
        const val STYLE = AppearanceRepository.KEY_UI_STYLE
        const val THEME = AppearanceRepository.KEY_THEME_MODE
        const val GLASS = AppearanceRepository.KEY_LIQUID_GLASS
        const val LEGACY = AppearanceRepository.LEGACY_DARK_MODE
    }
}

/** A pure JVM fake: atomic snapshots/edits, real callbacks, and controllable storage failures. */
internal class MemoryPreferences(initialValues: Map<String, Any> = emptyMap()) : SharedPreferences {
    private val monitor = Any()
    private val values = initialValues.toMutableMap()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val pendingChanges = ConcurrentLinkedQueue<Set<String?>>()
    val writeCount = AtomicInteger()
    val snapshotReads = AtomicInteger()
    @Volatile var rejectWrites = false
    @Volatile var rejectReads = false
    @Volatile var notifyImmediately = true
    var onRegistration: (() -> Unit)? = null

    override fun getAll(): MutableMap<String, *> {
        snapshotReads.incrementAndGet()
        check(!rejectReads) { "Preference read unavailable" }
        return synchronized(monitor) { values.toMutableMap() }
    }

    override fun contains(key: String?): Boolean = synchronized(monitor) { values.containsKey(key) }

    @Suppress("UNCHECKED_CAST")
    private fun <T> value(key: String?, default: T): T = synchronized(monitor) {
        if (values.containsKey(key)) values[key] as T else default
    }

    override fun getString(key: String?, defValue: String?): String? = value(key, defValue)
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = value(key, defValues)
    override fun getInt(key: String?, defValue: Int): Int = value(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long = value(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float = value(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = value(key, defValue)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.add(listener)
        onRegistration?.invoke()
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.remove(listener)
    }

    fun dispatchPendingChanges() {
        while (true) dispatch(pendingChanges.poll() ?: return)
    }

    private fun dispatch(keys: Set<String?>) {
        keys.forEach { key -> listeners.forEach { it.onSharedPreferenceChanged(this, key) } }
    }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val updates = mutableMapOf<String, Any?>()
        private var clearRequested = false

        private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply {
            updates[requireNotNull(key)] = value
        }

        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toMutableSet())
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun remove(key: String?) = put(key, null)
        override fun clear(): SharedPreferences.Editor = apply { clearRequested = true }
        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            val changedKeys: Set<String?> = synchronized(monitor) {
                check(!rejectWrites) { "Preference write rejected" }
                val previous = values.toMap()
                if (clearRequested) values.clear()
                updates.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
                writeCount.incrementAndGet()
                if (clearRequested) setOf(null)
                else (previous.keys + values.keys).filter { previous[it] != values[it] }.toSet()
            }
            if (notifyImmediately) dispatch(changedKeys) else pendingChanges.add(changedKeys)
        }
    }
}
