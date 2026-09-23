package com.nexbox.app.view.setting

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.util.LogSettings
import com.nexbox.app.util.NexLog
import com.nexbox.app.view.list.XpForegroundHostRule
import androidx.compose.ui.text.AnnotatedString
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Production screen, isolated state: never clears the user's logs or changes their preferences. */
@RunWith(Parameterized::class)
class LogScreenUiTest(private val style: UiStyle, private val dark: Boolean) {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun switchesAreIndependentAndStoppingKeepsHistory() {
        val state = State()
        compose.setContent { Fixture(state) }
        recording().assertIsOff()
        adb().assertIsOff().performClick().assertIsOn()
        recording().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { state.entries = sampleEntries }
        recording().performClick().assertIsOff()
        adb().assertIsOn()
        compose.runOnIdle {
            assertEquals(LogSettings(false, true), state.settings)
            assertEquals(sampleEntries, state.entries)
        }
        toolbar("logs-export").assertIsEnabled()
        list().performScrollToNode(hasTestTag("log-entry-5"))
        compose.onNodeWithTag("log-entry-5").assertIsDisplayed()
    }

    @Test fun searchRestoresAndNeverRestrictsTheExportSnapshot() {
        val state = State().apply { entries = sampleEntries }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Fixture(state) }
        toolbar("logs-search").performTextInput("Fixture Warning")
        restoration.emulateSavedInstanceStateRestore()
        toolbar("logs-search").assertTextContains("Fixture Warning")
        list().performScrollToNode(hasTestTag("log-entry-4"))
        compose.onNodeWithTag("log-entry-4").assertIsDisplayed()
        compose.onNodeWithTag("log-entry-5").assertDoesNotExist()
        toolbar("logs-export").performClick()
        compose.runOnIdle { assertEquals(sampleEntries, state.exports.single()) }
    }

    @Test fun closingSearchKeepsTheSeverityFilterAndItsExistingInputLimit() {
        val state = State().apply { entries = sampleEntries }
        compose.setContent { Fixture(state) }
        selectLevel(4)
        toolbar("logs-search").performTextInput("x".repeat(200))
        toolbar("logs-search").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("x".repeat(160))))
        compose.onNodeWithContentDescription(text(R.string.app_search_close)).performClick()
        toolbar("logs-search").assertIsNotFocused()
        assertFilter(NexLog.Level.WARN)
        toolbar("logs-export").performClick()
        compose.runOnIdle { assertEquals(sampleEntries, state.exports.single()) }
    }

    @Test fun diagnosticsAndStorageErrorsRemainAccessibleWithoutCurrentEntries() {
        val state = State().apply { diagnostics = true; storageError = "fixture disk failure" }
        compose.setContent { Fixture(state) }
        toolbar("logs-storage-error").assertTextContains("fixture disk failure", substring = true)
        toolbar("logs-export-diagnostics").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, state.diagnosticExports) }
        toolbar("logs-export").assertIsNotEnabled()
        toolbar("logs-clear").assertIsEnabled()
        compose.runOnIdle { state.exporting = true }
        toolbar("logs-export-diagnostics").assertIsNotEnabled()
        toolbar("logs-clear").assertIsNotEnabled()
        toolbar("logs-storage-error")
        capture("diagnostics-storage-error")
    }

    @Test fun completeLevelNamesFilterAtTheSelectedThresholdAndRestoreAfterRecreation() {
        val state = State().apply { entries = sampleEntries }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Fixture(state) }
        filter().performClick()
        listOf(R.string.logs_filter_all, R.string.logs_level_verbose, R.string.logs_level_debug,
            R.string.logs_level_information, R.string.logs_level_warning, R.string.logs_level_error)
            .forEachIndexed { index, resource ->
                compose.onNodeWithTag("logs-level-$index").assertIsDisplayed()
                    .assertContentDescriptionEquals(text(resource))
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            }
        compose.onNodeWithTag("logs-level-0").assertIsSelected()
        compose.onNodeWithTag("logs-level-4").performClick()
        assertFilter(NexLog.Level.WARN)
        restoration.emulateSavedInstanceStateRestore()
        assertFilter(NexLog.Level.WARN)
        list().performScrollToNode(hasTestTag("logs-status"))
        compose.onNodeWithTag("logs-status").assertTextEquals(text(R.string.logs_stopped_status, 2, 5))
        list().performScrollToNode(hasTestTag("log-entry-5"))
        compose.onNodeWithTag("log-entry-5").assertIsDisplayed()
        list().performScrollToNode(hasTestTag("log-entry-4"))
        compose.onNodeWithTag("log-entry-4").assertIsDisplayed()
        compose.onNodeWithTag("log-entry-3").assertDoesNotExist()
        filter().performClick()
        compose.onNodeWithTag("logs-level-4").assertIsSelected()
        Espresso.pressBack()
        compose.onNodeWithTag("logs-level-4").assertDoesNotExist()
        assertFilter(NexLog.Level.WARN)
    }

    @Test fun filteredEmptyStateCanResetAndStillExportsTheFullSnapshot() {
        val state = State().apply { entries = sampleEntries.take(2) }
        compose.setContent { Fixture(state) }
        selectLevel(5)
        list().performScrollToNode(hasText(text(R.string.logs_filtered_empty)))
        compose.onNodeWithText(text(R.string.logs_filtered_empty)).assertIsDisplayed()
        toolbar("logs-export").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(sampleEntries.take(2)), state.exports) }
        list().performScrollToNode(hasText(text(R.string.logs_reset_filter)))
        compose.onNodeWithText(text(R.string.logs_reset_filter)).performClick()
        assertFilter(null)
        list().performScrollToNode(hasTestTag("log-entry-2"))
        compose.onNodeWithTag("log-entry-2").assertIsDisplayed()
    }

    @Test fun clearRequiresConfirmationAndPreservesBothSwitches() {
        val state = State().apply { entries = sampleEntries; settings = LogSettings(true, true) }
        compose.setContent { Fixture(state) }
        selectLevel(5)
        toolbar("logs-clear").performClick()
        compose.onNodeWithText(text(R.string.logs_clear_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.runOnIdle { assertEquals(0, state.clears); assertEquals(sampleEntries, state.entries) }
        toolbar("logs-clear").performClick()
        compose.onNodeWithTag("logs-confirm-clear").performClick()
        compose.runOnIdle {
            assertEquals(1, state.clears)
            assertTrue(state.entries.isEmpty())
            assertEquals(LogSettings(true, true), state.settings)
        }
        toolbar("logs-clear").assertIsNotEnabled()
        toolbar("logs-export").assertIsNotEnabled()
        list().performScrollToNode(hasText(text(R.string.logs_empty)))
        compose.onNodeWithText(text(R.string.logs_empty)).assertIsDisplayed()
    }

    @Test fun emptyAndExportingStatesExposeOnlyAvailableActions() {
        val state = State()
        compose.setContent { Fixture(state) }
        toolbar("logs-export").assertIsNotEnabled()
        toolbar("logs-clear").assertIsNotEnabled()
        toolbar("logs-clear").performTouchInput { click() }
        compose.onNodeWithTag("logs-confirm-clear").assertDoesNotExist()
        list().performScrollToNode(hasText(text(R.string.logs_enable_recording)))
        compose.onNodeWithText(text(R.string.logs_enable_recording)).performClick()
        compose.runOnIdle { assertEquals(LogSettings(true, false), state.settings) }
        list().performScrollToNode(hasText(text(R.string.logs_empty)))
        compose.onNodeWithText(text(R.string.logs_empty)).assertIsDisplayed()
        compose.runOnIdle { state.entries = sampleEntries; state.exporting = true }
        toolbar("logs-export").assertIsNotEnabled()
        toolbar("logs-clear").assertIsNotEnabled()
        compose.runOnIdle { state.exporting = false }
        toolbar("logs-export").assertIsEnabled()
        toolbar("logs-clear").assertIsEnabled()
    }

    @Test fun compactLargeTextLayoutKeepsControlsAndLongMessagesReachable() {
        val state = State().apply {
            entries = listOf(NexLog.Entry(123, NexLog.Level.ERROR, "LongTag", "Long diagnostic message. ".repeat(60), 99))
        }
        compose.setContent { Fixture(state, compact = true) }
        filter().assertIsDisplayed().performClick()
        compose.onNodeWithTag("logs-level-5").performClick()
        recording().performScrollTo().performClick().assertIsOn()
        adb().performScrollTo().performClick().assertIsOn()
        toolbar("logs-export").assertIsDisplayed().performClick()
        list().performScrollToNode(hasTestTag("log-entry-99"))
        compose.onNodeWithTag("log-entry-99").assertIsDisplayed()
        compose.runOnIdle { assertEquals(state.entries, state.exports.single()) }
        capture("compact")
    }

    @Test fun captureDefaultPopulatedAndFilterViews() {
        val state = State()
        compose.setContent { Fixture(state) }
        capture("default")
        compose.runOnIdle { state.entries = sampleEntries; state.settings = LogSettings(true, true) }
        capture("recording")
        list().performScrollToNode(hasTestTag("log-entry-5"))
        capture("entries")
        filter().performClick()
        compose.onNodeWithTag("logs-level-5").assertIsDisplayed()
        val directory = screenshotDirectory()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(directory, "$style-$dark-menu.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        Espresso.pressBack()
    }

    @Test fun severityLabelsRemainVisibleAgainstTheirRenderedSurfaces() {
        val state = State().apply { entries = sampleEntries }
        compose.setContent { Fixture(state) }
        val labels = listOf(R.string.logs_level_verbose, R.string.logs_level_debug,
            R.string.logs_level_information, R.string.logs_level_warning, R.string.logs_level_error)
        labels.forEachIndexed { index, label ->
            val rowTag = "log-entry-${index + 1}"
            list().performScrollToNode(hasTestTag(rowTag))
            val row = compose.onNodeWithTag(rowTag).assertIsDisplayed().captureToImage().toPixelMap()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNode(hasText(text(label)) and hasAnyAncestor(hasTestTag(rowTag)))
                .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val foreground = layouts.single().layoutInput.style.color.luminance()
            val background = row[1, 1].luminance()
            val contrast = (maxOf(foreground, background) + 0.05f) / (minOf(foreground, background) + 0.05f)
            assertTrue("$style dark=$dark ${text(label)} must remain visibly distinct: contrast=$contrast", contrast >= 3f)
        }
    }

    private fun filter() = compose.onNodeWithTag("logs-filter")
    private fun recording() = compose.onNodeWithTag("logs-recording-switch")
    private fun adb() = compose.onNodeWithTag("logs-adb-switch")
    private fun list() = compose.onNodeWithTag("logs-list")
    private fun toolbar(tag: String): SemanticsNodeInteraction {
        if (tag != "logs-search") list().performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }
    private fun selectLevel(index: Int) {
        filter().performClick()
        compose.onNodeWithTag("logs-level-$index").performClick()
    }
    private fun assertFilter(level: NexLog.Level?) {
        val id = when (level) {
            null -> R.string.logs_filter_all
            NexLog.Level.WARN -> R.string.logs_level_warning
            else -> error("Unsupported test level")
        }
        filter().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(id)))
    }
    private fun text(id: Int, vararg arguments: Any) =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *arguments)
    private fun screenshotDirectory() = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "log-screen-verification"
    ).apply { check(isDirectory || mkdirs()) }
    private fun capture(name: String) {
        val bitmap = compose.onNodeWithTag("logs-screen").captureToImage().asAndroidBitmap()
        File(screenshotDirectory(), "$style-$dark-$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Composable private fun Fixture(state: State, compact: Boolean = false) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, if (compact) 1.6f else 1f)) {
            NexBoxTheme(darkTheme = dark, appearance = AppearanceSettings(
                uiStyle = style, themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT
            )) {
                Box(if (compact) Modifier.size(320.dp, 360.dp) else Modifier) {
                    LogScreenContent(
                        entries = state.entries, settings = state.settings,
                        onRecordingChange = { state.settings = state.settings.copy(recordingEnabled = it) },
                        onAdbChange = { state.settings = state.settings.copy(adbEnabled = it) },
                        onClear = { state.clears++; state.entries = emptyList() },
                        onExport = { state.exports += state.entries.toList() },
                        exporting = state.exporting,
                        onExportDiagnostics = if (state.diagnostics) ({ state.diagnosticExports++ }) else null,
                        storageError = state.storageError
                    )
                }
            }
        }
    }

    private class State {
        var entries by mutableStateOf<List<NexLog.Entry>>(emptyList())
        var settings by mutableStateOf(LogSettings())
        var exporting by mutableStateOf(false)
        var diagnostics by mutableStateOf(false)
        var storageError by mutableStateOf<String?>(null)
        var diagnosticExports = 0
        var clears = 0
        val exports = mutableListOf<List<NexLog.Entry>>()
    }
    companion object {
        private val sampleEntries = NexLog.Level.entries.mapIndexed { index, level ->
            NexLog.Entry(1_000L + index, level, "Fixture", "${level.label} diagnostic message", index + 1L)
        }
        @JvmStatic @Parameterized.Parameters(name = "{0}-dark={1}")
        fun configurations() = UiStyle.entries.flatMap { style ->
            listOf(false, true).map { dark -> arrayOf<Any>(style, dark) }
        }
    }
}
