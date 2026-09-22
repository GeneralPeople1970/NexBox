package com.nexbox.app.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.NexBoxGlassRoot
import com.nexbox.app.ui.components.NexBoxNavigationScaffold
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Switch
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.theme.NexBoxTheme
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Tests only the host chrome; no NavController, sandbox users, or BlackBox services are needed. */
@RunWith(AndroidJUnit4::class)
class LiquidNavigationUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    // Only the real-pixel regression accesses this lazy directory; other tests emit nothing.
    private val pixelDiagnosticsDirectory by lazy {
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "liquid-navigation-pixels-${System.currentTimeMillis()}").apply {
            check(isDirectory || mkdirs()) { "Cannot create pixel diagnostic directory: $absolutePath" }
        }
    }

    @Test
    fun draggingMovesTheIndicatorContinuouslyAndNavigatesOnlyOnceOnRelease() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            val points = navigationPoints()
            val initialX = indicatorCenterX()
            val targetX = tab(SETTINGS).fetchSemanticsNode().boundsInRoot.center.x

            // Separate injection calls deliberately leave the pointer down so we can inspect
            // an actual intermediate frame, not merely the final selected destination.
            glassBar().performTouchInput {
                down(points.apps)
                moveTo(between(points.apps, points.settings, 0.38f), delayMillis = 120)
            }
            val firstX = indicatorCenterX()
            assertTrue("$style indicator must follow the first drag movement", firstX > initialX + tolerancePx)
            assertTrue("$style indicator must not jump straight to the next tab", firstX < targetX - tolerancePx)
            assertNavigation(state, NavDestination.APPS)

            glassBar().performTouchInput {
                moveTo(between(points.apps, points.settings, 0.74f), delayMillis = 120)
            }
            val secondX = indicatorCenterX()
            assertTrue("$style indicator must keep following the pointer", secondX > firstX + tolerancePx)
            assertTrue("$style intermediate indicator position must remain between tabs", secondX < targetX - tolerancePx)
            // Crossing the midpoint must not repeatedly change routes while the finger is down.
            assertNavigation(state, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            tab(SETTINGS).assertIsNotSelected()

            // Release between tabs, not at Settings' exact center: the nearest tab must win
            // and the indicator must finish the remaining distance by snapping into place.
            glassBar().performTouchInput { up() }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)
        }
    }

    @Test
    fun cancellingADragRestoresTheCurrentSelectionWithoutNavigating() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            val points = navigationPoints()
            val initialX = indicatorCenterX()

            glassBar().performTouchInput {
                down(points.apps)
                moveTo(between(points.apps, points.settings, 0.85f), delayMillis = 240)
            }
            assertTrue("$style cancellation must be tested after a real drag", indicatorCenterX() > initialX + tolerancePx)
            assertNavigation(state, NavDestination.APPS)
            glassBar().performTouchInput { cancel() }

            assertNavigation(state, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            tab(SETTINGS).assertIsNotSelected()
            assertIndicatorAlignedWith(APPS)
        }
    }

    @Test
    fun anExternalSelectionChangeCancelsTheActiveGestureWithoutStaleNavigation() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            val points = navigationPoints()
            val initialX = indicatorCenterX()
            glassBar().performTouchInput {
                down(points.apps)
                moveTo(between(points.apps, points.settings, 0.30f), delayMillis = 180)
            }
            assertTrue("$style must claim the drag before the external update", indicatorCenterX() > initialX + tolerancePx)
            assertNavigation(state, NavDestination.APPS)

            // Simulate a NavController/back-stack update while the same pointer is still
            // down. This update is authoritative and must invalidate the old drag handler.
            composeRule.runOnIdle { state.selected = NavDestination.SETTINGS }
            assertNavigation(state, NavDestination.SETTINGS)
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)

            glassBar().performTouchInput {
                moveTo(between(points.apps, points.settings, 0.10f), delayMillis = 120)
            }
            assertNavigation(state, NavDestination.SETTINGS)
            assertIndicatorAlignedWith(SETTINGS)
            glassBar().performTouchInput {
                moveTo(points.apps, delayMillis = 120)
                up()
            }

            // Neither a stale drag-end callback nor a revived child tap may select Apps.
            assertNavigation(state, NavDestination.SETTINGS)
            tab(APPS).assertIsNotSelected()
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)
        }
    }

    @Test
    fun boundaryDragsReselectsAndShortDragsDoNotNavigateOrBlockLaterSwitches() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            val points = navigationPoints()
            val barWidth = glassBar().fetchSemanticsNode().boundsInRoot.width

            // Drag toward the outer edge of the first tab while remaining inside the app
            // window. Clamping must not dispatch a redundant navigation to the same route.
            glassBar().performTouchInput {
                swipe(start = points.apps, end = Offset(1f, points.apps.y), durationMillis = 360)
            }
            assertNavigation(state, NavDestination.APPS)
            assertIndicatorAlignedWith(APPS)
            tab(APPS).performTouchInput { click() }
            tab(APPS).performClick()
            assertNavigation(state, NavDestination.APPS)

            glassBar().performTouchInput {
                swipe(
                    start = points.apps,
                    end = between(points.apps, points.settings, 0.30f),
                    durationMillis = 360
                )
            }
            assertNavigation(state, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            assertIndicatorAlignedWith(APPS)

            // An ignored drag or reselect must not leave the gesture detector stuck.
            glassBar().performTouchInput {
                swipe(start = points.apps, end = points.settings, durationMillis = 360)
            }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            assertIndicatorAlignedWith(SETTINGS)

            // Check the symmetric last-tab edge and short return drag as well.
            glassBar().performTouchInput {
                swipe(start = points.settings, end = Offset(barWidth - 1f, points.settings.y), durationMillis = 360)
            }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            assertIndicatorAlignedWith(SETTINGS)
            tab(SETTINGS).performTouchInput { click() }
            tab(SETTINGS).performClick()
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            glassBar().performTouchInput {
                swipe(
                    start = points.settings,
                    end = between(points.settings, points.apps, 0.30f),
                    durationMillis = 360
                )
            }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)

            glassBar().performTouchInput {
                swipe(start = points.settings, end = points.apps, durationMillis = 360)
            }
            assertNavigation(state, NavDestination.APPS, NavDestination.SETTINGS, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            assertIndicatorAlignedWith(APPS)
        }
    }

    @Test
    fun touchTapsAndAccessibilityClicksStillSelectTabs() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            // Physical taps catch a parent drag handler accidentally swallowing child clicks.
            tab(SETTINGS).assertHasClickAction().performTouchInput { click() }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)

            tab(APPS).assertHasClickAction().performTouchInput { click() }
            assertNavigation(state, NavDestination.APPS, NavDestination.SETTINGS, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            assertIndicatorAlignedWith(APPS)

            // Semantics clicks remain available to TalkBack and other accessibility services.
            tab(SETTINGS).performClick()
            assertNavigation(
                state,
                NavDestination.SETTINGS,
                NavDestination.SETTINGS,
                NavDestination.APPS,
                NavDestination.SETTINGS
            )
            tab(SETTINGS).assertIsSelected()
        }
    }

    @Test
    fun rtlDraggingUsesVisualTabOrderInBothDirections() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style, LayoutDirection.Rtl)
            val points = navigationPoints()
            assertTrue("$style RTL must place Apps to the right of Settings", points.apps.x > points.settings.x)
            assertIndicatorAlignedWith(APPS)
            val initialX = indicatorCenterX()

            glassBar().performTouchInput {
                down(points.apps)
                moveTo(between(points.apps, points.settings, 0.70f), delayMillis = 180)
            }
            assertTrue("$style RTL indicator must follow a leftward drag", indicatorCenterX() < initialX - tolerancePx)
            assertNavigation(state, NavDestination.APPS)
            glassBar().performTouchInput {
                moveTo(points.settings, delayMillis = 120)
                up()
            }
            assertNavigation(state, NavDestination.SETTINGS, NavDestination.SETTINGS)
            tab(SETTINGS).assertIsSelected()
            assertIndicatorAlignedWith(SETTINGS)

            glassBar().performTouchInput {
                swipe(start = points.settings, end = points.apps, durationMillis = 360)
            }
            assertNavigation(state, NavDestination.APPS, NavDestination.SETTINGS, NavDestination.APPS)
            tab(APPS).assertIsSelected()
            assertIndicatorAlignedWith(APPS)
        }
    }

    @Test
    fun glassUsesACompact64DpBarAndDisablingItRestoresNativeTabs() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state) }

        UiStyle.entries.forEach { style ->
            resetNavigation(state, style)
            glassBar().assertIsDisplayed().assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(64.dp)
            indicator().assertIsDisplayed()
            assertCompactFloatingGeometry(state, "$style before disabling glass")
            assertRestingIndicatorBoundsAlignedWith(APPS)

            composeRule.runOnIdle { state.appearance = state.appearance.copy(liquidGlassEnabled = false) }
            glassBar().assertDoesNotExist()
            indicator().assertDoesNotExist()
            composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assertCountEquals(2)
            assertNavigation(state, NavDestination.APPS)

            composeRule.runOnIdle { state.appearance = state.appearance.copy(liquidGlassEnabled = true) }
            glassBar().assertIsDisplayed().assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(64.dp)
            tab(APPS).assertIsSelected()
            assertCompactFloatingGeometry(state, "$style after enabling glass")
            assertRestingIndicatorBoundsAlignedWith(APPS)
            assertNavigation(state, NavDestination.APPS)
        }
    }

    @Test
    fun compactGeometryAndCapturedSelectionStayAlignedAcrossSkinsThemesAndRtl() {
        val state = LiquidNavigationState()
        composeRule.setContent {
            // The viewport and bar both have non-zero origins. A screenshot of a detached
            // zero-origin component would miss double-applied backdrop translations.
            NavigationFixture(state, viewportPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp))
        }
        composeRule.onNodeWithTag("liquid-page-row-24").performScrollTo()

        listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).forEach { direction ->
            UiStyle.entries.forEach { style ->
                listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                    resetNavigation(state, style, direction, mode)
                    val context = "$style / $mode / $direction"
                    val viewport = viewport().fetchSemanticsNode().boundsInRoot
                    assertTrue("$context must exercise a non-zero viewport origin", viewport.left > 0f && viewport.top > 0f)
                    assertCompactFloatingGeometry(state, context)

                    listOf(APPS, SETTINGS).forEach { selectedTag ->
                        tab(selectedTag).performClick().assertIsSelected()
                        assertRestingIndicatorBoundsAlignedWith(selectedTag)
                        assertPrimaryContentPaintedInSelectedTab(state, selectedTag, context)
                    }
                }
            }
        }
    }

    @Test
    fun aNarrowPhoneViewportStillCentersTheCompactFloatingBar() {
        val state = LiquidNavigationState()
        composeRule.setContent { NavigationFixture(state, viewportWidth = 220.dp) }

        UiStyle.entries.forEach { style ->
            listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).forEach { direction ->
                resetNavigation(state, style, direction)
                viewport().assertWidthIsEqualTo(220.dp)
                assertCompactFloatingGeometry(state, "$style / narrow / $direction")
                assertRestingIndicatorBoundsAlignedWith(APPS)
                tab(SETTINGS).performClick().assertIsSelected()
                assertRestingIndicatorBoundsAlignedWith(SETTINGS)
            }
        }
    }

    @Test
    fun appearanceChangesPreservePageStateAndContentCanStillScrollBehindGlass() {
        val state = LiquidNavigationState().apply {
            appearance = appearance.copy(liquidGlassEnabled = false)
            selected = NavDestination.SETTINGS
        }
        composeRule.setContent { NavigationFixture(state) }
        repeat(2) { composeRule.onNodeWithTag(PAGE_ACTION).performScrollTo().performClick() }
        composeRule.onNodeWithTag(PAGE_SWITCH).performScrollTo().performClick()
        composeRule.onNodeWithTag("liquid-page-row-24").performScrollTo()
        val savedScroll = composeRule.runOnIdle { state.page.scrollOffset }
        assertTrue("The fixture must be scrolled before changing its appearance", savedScroll > 0)

        listOf(
            AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.LIGHT, true),
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.LIGHT, true),
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true),
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, false),
            AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.DARK, false),
            AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.LIGHT, true)
        ).forEach { appearance ->
            composeRule.runOnIdle { state.appearance = appearance }
            composeRule.runOnIdle {
                assertEquals("$appearance must retain the page counter", 2, state.page.clicks)
                assertTrue("$appearance must retain the page switch", state.page.checked)
                assertEquals("$appearance must retain the content scroll offset", savedScroll, state.page.scrollOffset)
            }
            assertNavigation(state, NavDestination.SETTINGS)
            if (appearance.liquidGlassEnabled) {
                glassBar().assertIsDisplayed()
                tab(SETTINGS).assertIsSelected()
                assertIndicatorAlignedWith(SETTINGS)
            } else {
                glassBar().assertDoesNotExist()
                indicator().assertDoesNotExist()
            }
        }

        // Start in the content, safely above the overlaid bottom bar. A glass/background
        // layer must never intercept this gesture or disable the scrollable page below it.
        composeRule.onNodeWithTag(PAGE_CONTENT).performTouchInput {
            swipe(
                start = Offset(width * 0.5f, height * 0.65f),
                end = Offset(width * 0.5f, height * 0.25f),
                durationMillis = 360
            )
        }
        composeRule.runOnIdle {
            assertTrue("Content must remain touch-scrollable with glass enabled", state.page.scrollOffset > savedScroll)
            assertEquals(2, state.page.clicks)
            assertTrue(state.page.checked)
        }
        assertNavigation(state, NavDestination.SETTINGS)
    }

    private val tolerancePx: Float get() = with(composeRule.density) { 3.dp.toPx() }
    private val geometryTolerancePx: Float get() = with(composeRule.density) { 1.dp.toPx() }

    private fun glassBar() = composeRule.onNodeWithTag(GLASS_BAR, useUnmergedTree = true)
    private fun indicator() = composeRule.onNodeWithTag(INDICATOR, useUnmergedTree = true)
    private fun tab(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
    private fun viewport() = composeRule.onNodeWithTag(VIEWPORT, useUnmergedTree = true)
    private fun indicatorCenterX() = indicator().fetchSemanticsNode().boundsInRoot.center.x

    private fun assertIndicatorAlignedWith(tag: String) {
        val expected = tab(tag).fetchSemanticsNode().boundsInRoot.center
        val actual = indicator().fetchSemanticsNode().boundsInRoot.center
        assertEquals("Indicator must settle horizontally at $tag", expected.x, actual.x, tolerancePx)
        assertEquals("Indicator must settle vertically at $tag", expected.y, actual.y, tolerancePx)
    }

    private fun assertRestingIndicatorBoundsAlignedWith(tag: String) {
        val expected = tab(tag).fetchSemanticsNode().boundsInRoot
        val actual = indicator().fetchSemanticsNode().boundsInRoot
        assertEquals("Resting indicator left must match $tag", expected.left, actual.left, geometryTolerancePx)
        assertEquals("Resting indicator top must match $tag", expected.top, actual.top, geometryTolerancePx)
        assertEquals("Resting indicator right must match $tag", expected.right, actual.right, geometryTolerancePx)
        assertEquals("Resting indicator bottom must match $tag", expected.bottom, actual.bottom, geometryTolerancePx)
        indicator().assertWidthIsEqualTo(76.dp).assertHeightIsEqualTo(56.dp)
    }

    private fun assertCompactFloatingGeometry(state: LiquidNavigationState, context: String) {
        glassBar().assertIsDisplayed().assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(64.dp)
        val frame = viewport().fetchSemanticsNode().boundsInRoot
        val bar = glassBar().fetchSemanticsNode().boundsInRoot
        val expectedBottomGap = composeRule.runOnIdle { state.navigationBarInsetPx } + with(composeRule.density) { 12.dp.toPx() }
        assertEquals("$context bar must be horizontally centered", frame.center.x, bar.center.x, geometryTolerancePx)
        assertEquals("$context bar must float 12dp above the navigation inset", expectedBottomGap, frame.bottom - bar.bottom, geometryTolerancePx)
        val inset = with(composeRule.density) { 4.dp.toPx() }
        val items = listOf(APPS, SETTINGS).map { tab(it).fetchSemanticsNode().boundsInRoot }.sortedBy { it.left }
        items.forEachIndexed { index, bounds ->
            assertEquals("$context tab $index top inset", bar.top + inset, bounds.top, geometryTolerancePx)
            assertEquals("$context tab $index bottom inset", bar.bottom - inset, bounds.bottom, geometryTolerancePx)
        }
        assertEquals("$context first tab left inset", bar.left + inset, items.first().left, geometryTolerancePx)
        assertEquals("$context tabs must meet without an artificial center gap", items.first().right, items.last().left, geometryTolerancePx)
        assertEquals("$context last tab right inset", bar.right - inset, items.last().right, geometryTolerancePx)
        tab(APPS).assertWidthIsEqualTo(76.dp).assertHeightIsEqualTo(56.dp)
        tab(SETTINGS).assertWidthIsEqualTo(76.dp).assertHeightIsEqualTo(56.dp)
    }

    private fun assertPrimaryContentPaintedInSelectedTab(state: LiquidNavigationState, selectedTag: String, context: String) {
        val frame = viewport().fetchSemanticsNode().boundsInRoot
        val bar = glassBar().fetchSemanticsNode().boundsInRoot
        val selected = tab(selectedTag).fetchSemanticsNode().boundsInRoot
        val otherTag = if (selectedTag == APPS) SETTINGS else APPS
        val other = tab(otherTag).fetchSemanticsNode().boundsInRoot
        val primary = composeRule.runOnIdle { state.primary }
        // Capture the real, inset page including its backdrop and overlaid navigation. A
        // semantics-only bounds test cannot tell whether the lens sampled the wrong pixels.
        val captured = viewport().captureToImage()
        val pixels = captured.toPixelMap()
        val density = composeRule.density.density
        val bandInset = 2f * density
        val splitY = selected.top + selected.height * 0.60f
        val iconBand = Rect(selected.left + bandInset, selected.top + bandInset, selected.right - bandInset, splitY)
        val labelBand = Rect(selected.left + bandInset, splitY, selected.right - bandInset, selected.bottom - bandInset)
        val selectedPixels = pixels.accentPixels(selected.relativeTo(frame.topLeft), primary)
        val otherPixels = pixels.accentPixels(other.relativeTo(frame.topLeft), primary)
        val allPixels = pixels.accentPixels(bar.relativeTo(frame.topLeft), primary)
        val iconPixels = pixels.accentPixels(iconBand.relativeTo(frame.topLeft), primary)
        val labelPixels = pixels.accentPixels(labelBand.relativeTo(frame.topLeft), primary)
        val label = "$context / $selectedTag"

        // Keep the unmodified image and both classifier distributions before asserting, so
        // a failure preserves evidence rather than requiring a second, different UI frame.
        dumpPrimaryPixelDiagnostics(state, selectedTag, label, captured, pixels, frame, bar, selected, other)

        val classifier = PrimaryPixelClassifier(primary)
        assertTrue("$label classifier must recognize solid primary", classifier.matches(primary))
        assertTrue("$label classifier must not confuse onSurface with primary", !classifier.matches(state.onSurface))
        assertTrue("$label classifier must not confuse surfaceContainer with primary", !classifier.matches(state.surfaceContainer))
        assertTrue("$label classifier must retain primary under the resting 10% glass overlay",
            classifier.matches(state.onSurface.copy(alpha = 0.10f).compositeOver(primary)))
        assertTrue("$label must paint a primary-colored icon, found ${iconPixels.count} pixels", iconPixels.count >= 16f * density * density)
        assertTrue("$label must paint a primary-colored label, found ${labelPixels.count} pixels", labelPixels.count >= 6f * density * density)
        assertTrue("$label primary content must stay inside the selected half (${selectedPixels.count}/${allPixels.count})",
            selectedPixels.count >= allPixels.count * 0.90f)
        assertTrue("$label must not paint the other tab in the active color (${otherPixels.count} pixels)",
            otherPixels.count <= selectedPixels.count * 0.05f)
        val expectedCenterX = selected.center.x - frame.left
        val paintTolerance = 6f * density
        // These are glyph-independent centroid checks: APPS may be the project's own
        // monochrome logo. Both its icon and label still need to sit over their hit target.
        assertEquals("$label primary icon must be centered over its tab", expectedCenterX, iconPixels.centerX, paintTolerance)
        assertEquals("$label primary label must be centered over its tab", expectedCenterX, labelPixels.centerX, paintTolerance)
        assertTrue("$label primary icon must remain above its label", iconPixels.centerY < labelPixels.centerY)
    }

    private fun dumpPrimaryPixelDiagnostics(
        state: LiquidNavigationState,
        selectedTag: String,
        label: String,
        captured: ImageBitmap,
        pixels: PixelMap,
        frame: Rect,
        bar: Rect,
        selected: Rect,
        other: Rect
    ) {
        val primary = state.primary
        val stem = "${state.appearance.uiStyle}-${state.appearance.themeMode}-${state.direction}-${selectedTag.removePrefix("nexbox-nav-")}".lowercase(Locale.ROOT)
        val viewportFile = File(pixelDiagnosticsDirectory, "$stem-viewport.png")
        val barFile = File(pixelDiagnosticsDirectory, "$stem-bar.png")
        val maskFile = File(pixelDiagnosticsDirectory, "$stem-classification.png")
        val reportFile = File(pixelDiagnosticsDirectory, "$stem-colors.txt")
        val bitmap = captured.asAndroidBitmap()
        bitmap.saveDiagnosticPng(viewportFile)
        val barInImage = bar.relativeTo(frame.topLeft)
        val left = floor(barInImage.left).toInt().coerceIn(0, pixels.width - 1)
        val top = floor(barInImage.top).toInt().coerceIn(0, pixels.height - 1)
        val right = ceil(barInImage.right).toInt().coerceIn(left + 1, pixels.width)
        val bottom = ceil(barInImage.bottom).toInt().coerceIn(top + 1, pixels.height)
        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top).saveDiagnosticPng(barFile)

        val classifier = PrimaryPixelClassifier(primary)
        val maskWidth = right - left
        val maskHeight = bottom - top
        val mask = IntArray(maskWidth * maskHeight) { index ->
            val pixel = pixels[left + index % maskWidth, top + index / maskWidth]
            when {
                classifier.matches(pixel) -> 0xFF00CC44.toInt() // Strict primary: green.
                classifier.matches(pixel, legacy = true) -> 0xFFFF3030.toInt() // Legacy-only: red.
                else -> pixel.toArgb()
            }
        }
        Bitmap.createBitmap(mask, maskWidth, maskHeight, Bitmap.Config.ARGB_8888).saveDiagnosticPng(maskFile)

        val report = buildString {
            appendLine(label)
            appendLine("primary=${primary.argbLabel()} onSurface=${state.onSurface.argbLabel()} surfaceContainer=${state.surfaceContainer.argbLabel()}")
            appendLine("image=${pixels.width}x${pixels.height}; frameInRoot=$frame; barInRoot=$bar")
            appendLine("selectedInRoot=$selected; unselectedInRoot=$other")
            appendLine("Strict: chroma >= max(0.12, primaryChroma * 0.60), normalized hue distance <= 0.12, RGB channel distance to primary <= 0.20.")
            appendLine("Legacy: chroma >= max(0.12, primaryChroma * 0.25), normalized hue distance <= 0.18, no color-distance check.")
            appendLine("Classification PNG: green=strict primary; red=legacy-only; all other pixels unchanged.")
            listOf("selected" to selected, "unselected" to other, "whole-bar" to bar).forEach { (name, bounds) ->
                val local = bounds.relativeTo(frame.topLeft)
                appendLine("\n$name imageBounds=$local")
                appendLine("strict=${pixels.accentPixels(local, primary)}")
                appendLine("legacy=${pixels.accentPixels(local, primary, legacy = true)}")
                appendLine("Most common raw colors (positions are viewport-image pixels):")
                appendLine(pixels.colorDistribution(local, primary))
                appendLine("Most common legacy-classified colors:")
                appendLine(pixels.colorDistribution(local, primary, legacy = true))
                appendLine("Most common strict-classified colors:")
                appendLine(pixels.colorDistribution(local, primary, legacy = false))
            }
        }
        reportFile.writeText(report)
        val unselectedLocal = other.relativeTo(frame.topLeft)
        val summary = "LiquidNavigationPixels $label\n" +
            "primary=${primary.argbLabel()} onSurface=${state.onSurface.argbLabel()} surfaceContainer=${state.surfaceContainer.argbLabel()}\n" +
            "unselected strict=${pixels.accentPixels(unselectedLocal, primary)} legacy=${pixels.accentPixels(unselectedLocal, primary, legacy = true)}\n" +
            "unselected legacy colors:\n${pixels.colorDistribution(unselectedLocal, primary, legacy = true)}\n" +
            "viewport=${viewportFile.absolutePath}\nbar=${barFile.absolutePath}\nclassification=${maskFile.absolutePath}\nreport=${reportFile.absolutePath}\n"
        Log.i("LiquidNavigationPixels", summary)
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("stream", "\n$summary") })
    }

    private fun navigationPoints(): NavigationPoints {
        val origin = glassBar().fetchSemanticsNode().boundsInRoot.topLeft
        return NavigationPoints(
            apps = tab(APPS).fetchSemanticsNode().boundsInRoot.center - origin,
            settings = tab(SETTINGS).fetchSemanticsNode().boundsInRoot.center - origin
        )
    }

    private fun resetNavigation(
        state: LiquidNavigationState,
        style: UiStyle,
        direction: LayoutDirection = LayoutDirection.Ltr,
        mode: ThemeMode = ThemeMode.LIGHT
    ) {
        composeRule.runOnIdle {
            state.appearance = AppearanceSettings(style, mode, true)
            state.direction = direction
            state.selected = NavDestination.APPS
            state.navigations.clear()
        }
        tab(APPS).assertIsSelected()
        tab(SETTINGS).assertIsNotSelected()
    }

    private fun assertNavigation(
        state: LiquidNavigationState,
        selected: NavDestination,
        vararg navigations: NavDestination
    ) {
        composeRule.runOnIdle {
            assertEquals("Only release/click may change the selected route", selected, state.selected)
            assertEquals("Each completed gesture must dispatch navigation at most once", navigations.toList(), state.navigations)
        }
    }

    @Composable
    private fun NavigationFixture(
        state: LiquidNavigationState,
        viewportWidth: Dp = 360.dp,
        viewportPadding: PaddingValues = PaddingValues(0.dp)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides state.direction) {
            // Always exercise the phone bottom bar, even when run on a tablet test device.
            Box(Modifier.padding(viewportPadding).width(viewportWidth).fillMaxHeight().testTag(VIEWPORT)) {
                NexBoxTheme(
                    appearance = state.appearance,
                    darkTheme = state.appearance.themeMode == ThemeMode.DARK
                ) {
                    val colors = MaterialTheme.colorScheme
                    val navigationBarInset = WindowInsets.navigationBars.getBottom(LocalDensity.current)
                    SideEffect {
                        state.primary = colors.primary
                        state.onSurface = colors.onSurface
                        state.surfaceContainer = colors.surfaceContainer
                        state.navigationBarInsetPx = navigationBarInset.toFloat()
                    }
                    NexBoxGlassRoot(enabled = state.appearance.liquidGlassEnabled) {
                        NexBoxNavigationScaffold(
                            selectedDestination = state.selected,
                            onNavigate = { destination ->
                                state.navigations += destination
                                state.selected = destination
                            }
                        ) {
                            Scaffold { padding ->
                                // These states live below both theme and navigation providers:
                                // replacing their content slot must fail the preservation test.
                                var clicks by rememberSaveable { mutableIntStateOf(0) }
                                var checked by rememberSaveable { mutableStateOf(false) }
                                val scroll = rememberScrollState()
                                val snapshot = LiquidPageSnapshot(clicks, checked, scroll.value)
                                SideEffect { state.page = snapshot }
                                Column(
                                    Modifier.fillMaxSize().testTag(PAGE_CONTENT)
                                        .verticalScroll(scroll).padding(padding).padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(onClick = { clicks++ }, modifier = Modifier.testTag(PAGE_ACTION)) {
                                        Text("Page counter $clicks")
                                    }
                                    Switch(checked, { checked = it }, Modifier.testTag(PAGE_SWITCH))
                                    repeat(60) { row ->
                                        // Neutral alternating rows make the sampled background
                                        // non-uniform without introducing false primary pixels.
                                        val background = if (state.appearance.themeMode == ThemeMode.DARK) {
                                            if (row % 2 == 0) Color(0xFF151515) else Color(0xFF303030)
                                        } else {
                                            if (row % 2 == 0) Color(0xFFE4E4E4) else Color(0xFFF7F7F7)
                                        }
                                        Text(
                                            "Backdrop row $row",
                                            Modifier.fillMaxWidth().height(48.dp).background(background).testTag("liquid-page-row-$row")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val GLASS_BAR = "nexbox-liquid-navigation"
        const val INDICATOR = "nexbox-liquid-indicator"
        const val APPS = "nexbox-nav-apps"
        const val SETTINGS = "nexbox-nav-settings"
        const val VIEWPORT = "liquid-navigation-viewport"
        const val PAGE_CONTENT = "liquid-page-content"
        const val PAGE_ACTION = "liquid-page-action"
        const val PAGE_SWITCH = "liquid-page-switch"
    }
}

private class LiquidNavigationState {
    var appearance by mutableStateOf(AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.LIGHT, true))
    var direction by mutableStateOf(LayoutDirection.Ltr)
    var selected by mutableStateOf(NavDestination.APPS)
    var primary: Color = Color.Unspecified
    var onSurface: Color = Color.Unspecified
    var surfaceContainer: Color = Color.Unspecified
    var navigationBarInsetPx: Float = 0f
    val navigations = mutableListOf<NavDestination>()
    lateinit var page: LiquidPageSnapshot
}

private data class LiquidPageSnapshot(val clicks: Int, val checked: Boolean, val scrollOffset: Int)
private data class NavigationPoints(val apps: Offset, val settings: Offset)

private data class AccentPixels(val count: Int, val sumX: Double, val sumY: Double) {
    val centerX: Float get() = (sumX / count).toFloat()
    val centerY: Float get() = (sumY / count).toFloat()
    override fun toString(): String = if (count == 0) "count=0" else "count=$count center=($centerX,$centerY)"
}

private fun Rect.relativeTo(origin: Offset) = Rect(left - origin.x, top - origin.y, right - origin.x, bottom - origin.y)

private fun PixelMap.accentPixels(bounds: Rect, primary: Color, legacy: Boolean = false): AccentPixels {
    val left = ceil(bounds.left).toInt().coerceIn(0, width)
    val top = ceil(bounds.top).toInt().coerceIn(0, height)
    val right = floor(bounds.right).toInt().coerceIn(left, width)
    val bottom = floor(bounds.bottom).toInt().coerceIn(top, height)
    val classifier = PrimaryPixelClassifier(primary)
    var count = 0
    var sumX = 0.0
    var sumY = 0.0
    for (y in top until bottom) {
        for (x in left until right) {
            if (!classifier.matches(this[x, y], legacy)) continue
            count++
            sumX += x + 0.5
            sumY += y + 0.5
        }
    }
    return AccentPixels(count, sumX, sumY)
}

private class PrimaryPixelClassifier(private val primary: Color) {
    private val primaryMin = minOf(primary.red, primary.green, primary.blue)
    private val primaryChroma = maxOf(primary.red, primary.green, primary.blue) - primaryMin
    private val expectedRed = (primary.red - primaryMin) / primaryChroma
    private val expectedGreen = (primary.green - primaryMin) / primaryChroma
    private val expectedBlue = (primary.blue - primaryMin) / primaryChroma

    init {
        require(primaryChroma > 0.1f) { "The locked theme must expose a chromatic navigation accent" }
    }

    fun matches(pixel: Color, legacy: Boolean = false): Boolean {
        val minimum = minOf(pixel.red, pixel.green, pixel.blue)
        val chroma = maxOf(pixel.red, pixel.green, pixel.blue) - minimum
        // Hue alone wrongly classified MD3's dark-blue onSurface #001F2A as its primary
        // #0061A4. Keep only solid accent cores, allowing the actual 10% glass overlay and
        // some antialiasing, not every vaguely blue pixel on the bar or in the backdrop.
        val chromaFraction = if (legacy) 0.25f else 0.60f
        if (chroma < maxOf(0.12f, primaryChroma * chromaFraction)) return false
        if (!legacy && maxOf(abs(pixel.red - primary.red), abs(pixel.green - primary.green), abs(pixel.blue - primary.blue)) > 0.20f) return false
        val hueTolerance = if (legacy) 0.18f else 0.12f
        return abs((pixel.red - minimum) / chroma - expectedRed) <= hueTolerance &&
            abs((pixel.green - minimum) / chroma - expectedGreen) <= hueTolerance &&
            abs((pixel.blue - minimum) / chroma - expectedBlue) <= hueTolerance
    }
}

private data class ColorOccupancy(var count: Int, var left: Int, var top: Int, var right: Int, var bottom: Int)

private fun PixelMap.colorDistribution(bounds: Rect, primary: Color, legacy: Boolean? = null): String {
    val left = ceil(bounds.left).toInt().coerceIn(0, width)
    val top = ceil(bounds.top).toInt().coerceIn(0, height)
    val right = floor(bounds.right).toInt().coerceIn(left, width)
    val bottom = floor(bounds.bottom).toInt().coerceIn(top, height)
    val classifier = PrimaryPixelClassifier(primary)
    val colors = mutableMapOf<Int, ColorOccupancy>()
    for (y in top until bottom) {
        for (x in left until right) {
            val pixel = this[x, y]
            if (legacy != null && !classifier.matches(pixel, legacy)) continue
            val occupancy = colors.getOrPut(pixel.toArgb()) { ColorOccupancy(0, x, y, x, y) }
            occupancy.count++
            occupancy.left = minOf(occupancy.left, x)
            occupancy.top = minOf(occupancy.top, y)
            occupancy.right = maxOf(occupancy.right, x)
            occupancy.bottom = maxOf(occupancy.bottom, y)
        }
    }
    return colors.entries.sortedByDescending { it.value.count }.take(10).joinToString("\n") { (argb, occupancy) ->
        "${String.format(Locale.ROOT, "#%08X", argb)} count=${occupancy.count} bounds=(${occupancy.left},${occupancy.top})-(${occupancy.right},${occupancy.bottom})"
    }.ifEmpty { "<none>" }
}

private fun Color.argbLabel(): String = String.format(Locale.ROOT, "#%08X", toArgb())

private fun Bitmap.saveDiagnosticPng(file: File) {
    file.outputStream().use { output ->
        check(compress(Bitmap.CompressFormat.PNG, 100, output)) { "Cannot save pixel diagnostics: ${file.absolutePath}" }
    }
}

private fun between(start: Offset, end: Offset, fraction: Float) = start + (end - start) * fraction
