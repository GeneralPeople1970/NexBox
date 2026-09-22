package com.nexbox.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.NexBoxGlassRoot
import com.nexbox.app.ui.components.NexBoxNavigationScaffold
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.setting.SettingScreen
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual settings screen; callbacks are intercepted, preferences are never written. */
@RunWith(AndroidJUnit4::class)
class MaterialSettingsUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun settingsKeepNativeRowsInBothSkinsAcrossColorAndGlassChanges() {
        val appearance = mutableStateOf(AppearanceSettings())
        composeRule.setContent { SettingsFixture(appearance.value) }
        UiStyle.entries.forEach { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                listOf(false, true).forEach { glass ->
                    composeRule.runOnIdle { appearance.value = AppearanceSettings(style, mode, glass) }
                    val row = composeRule.onNodeWithText(resource(R.string.appearance_ui_style), useUnmergedTree = true)
                        .assertIsDisplayed()
                    // Material's leading icon reserves 24dp + 16dp gap. Miuix settings intentionally omit it.
                    val expectedStart = with(composeRule.density) { (if (style == UiStyle.MATERIAL3) 72.dp else 28.dp).toPx() }
                    assertEquals("$style settings row start", expectedStart, row.fetchSemanticsNode().boundsInRoot.left, 2f)
                    saveScreenshot("settings-${style.storedValue}-${mode.storedValue}-glass-$glass")
                }
            }
        }
    }

    @Test
    fun changingSkinKeepsTheActualSettingsScrollOffset() {
        val appearance = mutableStateOf(AppearanceSettings())
        composeRule.setContent { SettingsFixture(appearance.value) }
        val scroller = composeRule.onNode(hasScrollAction())
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 360f) }
        val offset = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue(offset > 0f)
        listOf(UiStyle.MIUIX, UiStyle.MATERIAL3).forEach { style ->
            composeRule.runOnIdle { appearance.value = AppearanceSettings(style, ThemeMode.DARK, true) }
            assertEquals(offset, scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value(), 0f)
        }
    }

    @Test
    fun materialTitleCollapsesWithScrollingAndAllDestinationsRemainReachable() {
        val visits = mutableListOf<String>()
        composeRule.setContent {
            NexBoxTheme {
                SettingScreen(
                    onNavigateToDeviceSpoofing = { visits += "device" },
                    onNavigateToFakeLocation = { visits += "location" },
                    onNavigateToGms = { visits += "gms" },
                    onNavigateToXpModules = { visits += "modules" },
                    onNavigateToGallery = { visits += "gallery" },
                    onNavigateToRuntime = { visits += "runtime" },
                    onNavigateToAbout = { visits += "about" }
                )
            }
        }
        val titleMatcher = hasText(resource(R.string.settings_title)) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        fun titleLayout(): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNode(titleMatcher).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            return layouts.single()
        }
        assertEquals(28.sp, titleLayout().layoutInput.style.fontSize)
        composeRule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        assertEquals(22.sp, titleLayout().layoutInput.style.fontSize)
        saveScreenshot("settings-material3-collapsed")
        listOf(
            R.string.nav_device_spoofing, R.string.nav_fake_location, R.string.nav_gms,
            R.string.module_setting, R.string.nav_gallery, R.string.settings_category_permission, R.string.about_title
        ).forEach { id ->
            composeRule.onNodeWithText(resource(id)).performScrollTo().assertIsDisplayed().performClick()
        }
        composeRule.runOnIdle { assertEquals(listOf("device", "location", "gms", "modules", "gallery", "runtime", "about"), visits) }
    }

    @Composable
    private fun SettingsFixture(appearance: AppearanceSettings) {
        NexBoxTheme(appearance = appearance, darkTheme = appearance.themeMode == ThemeMode.DARK) {
            NexBoxGlassRoot(enabled = appearance.liquidGlassEnabled) {
                Box(Modifier.fillMaxSize()) {
                    NexBoxNavigationScaffold(selectedDestination = NavDestination.SETTINGS, onNavigate = {}) {
                        SettingScreen()
                    }
                }
            }
        }
    }

    private fun resource(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun saveScreenshot(name: String) {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "md3-verification")
        check(directory.isDirectory || directory.mkdirs())
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
