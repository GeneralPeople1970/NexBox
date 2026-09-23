package com.nexbox.app.ui

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.NexBoxPickerRow
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Host-only picker fixtures: no repositories, sandbox users, or BlackBox services are needed. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PickerUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    @Test
    fun rowAndCurrentValueAcceptRealTapsInEveryAppearanceAndDirection() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)

            // Tap the title side, away from the trailing anchor. A trailing-only click
            // handler must not accidentally make the rest of this settings row inert.
            picker().performTouchInput {
                val x = if (configuration.direction == LayoutDirection.Ltr) width * 0.30f else width * 0.70f
                click(Offset(x, centerY))
            }
            assertMenuOpen()
            option(1).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 1)

            // Target the value's actual text, not a semantics click or the arrow beside it.
            currentValue(1).performTouchInput { click() }
            assertMenuOpen()
            option(1).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 1)
        }
    }

    @Test
    fun aNewSelectionWritesOnceAndReselectingTheCurrentOptionDoesNotWrite() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)
            picker().performClick()
            assertMenuOpen()
            option(2).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 2, 2)

            picker().performClick()
            assertMenuOpen()
            option(2).assertIsSelected().performClick()
            assertMenuClosed()
            assertSelection(state, 2, 2)

            currentValue(2).performTouchInput { click() }
            assertMenuOpen()
            option(0).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 0, 2, 0)
        }
    }

    @Test
    fun backAndAnOutsideTapDismissWithoutChangingTheSelection() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)
            picker().performTouchInput { click() }
            assertMenuOpen()
            Espresso.pressBack()
            assertMenuClosed()
            assertSelection(state, 1)

            currentValue(1).performTouchInput { click() }
            assertMenuOpen()
            val geometry = menuGeometry()
            val inset = with(composeRule.density) { 24.dp.toPx() }
            val outside = listOf(
                Offset(geometry.window.center.x, geometry.window.bottom - inset),
                Offset(geometry.window.left + inset, geometry.window.bottom - inset),
                Offset(geometry.window.right - inset, geometry.window.bottom - inset),
                Offset(geometry.window.left + inset, geometry.window.top + inset),
                Offset(geometry.window.right - inset, geometry.window.top + inset)
            ).firstOrNull { point ->
                geometry.window.contains(point) && !geometry.menu.contains(point) && !geometry.row.contains(point)
            } ?: throw AssertionError("The fixture must leave space for an outside dismissal tap")
            assertTrue("The dismissal tap must stay inside the app window", geometry.window.contains(outside))
            assertFalse("The dismissal tap must be outside the actual menu", geometry.menu.contains(outside))
            // Dispatch through Android so the active Popup/Dialog receives the touch.
            // Injecting into the obscured fixture's Compose root would miss that window.
            tapOnScreen(outside + geometry.hostWindowOriginOnScreen)
            assertMenuClosed()
            assertSelection(state, 1)

            // Neither dismissal path may leave a stale popup or block reopening.
            picker().performClick()
            assertMenuOpen()
            option(0).performClick()
            assertMenuClosed()
            assertSelection(state, 0, 0)
        }
    }

    @Test
    fun menusAlignWithTheLogicalTrailingAnchorInTheRealWindow() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)
            currentValue(1).performTouchInput { click() }
            assertMenuOpen()
            assertMenuGeometry(configuration)
            option(1).performClick()
            assertMenuClosed()
            assertSelection(state, 1)
        }
    }

    @Test
    fun aNarrowFixtureKeepsTheMenuAnchoredAndEveryOptionReachable() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration, width = 280.dp)
            picker().performTouchInput { click() }
            assertMenuOpen()
            val geometry = assertMenuGeometry(configuration)
            assertTrue(
                "The narrow fixture must not be mistaken for the entire popup window",
                geometry.row.width <= with(composeRule.density) { 280.dp.toPx() } + tolerancePx
            )
            OPTIONS.indices.forEach { index -> option(index).assertIsDisplayed().assertHasClickAction() }
            option(2).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 2, 2)

            currentValue(2).performTouchInput { click() }
            assertMenuOpen()
            assertMenuGeometry(configuration)
            option(0).performTouchInput { click() }
            assertMenuClosed()
            assertSelection(state, 0, 2, 0)
        }
    }

    @Test
    fun enterAndSpaceCanOpenThePickerAndChooseAnOption() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)
            focusAndPress(picker(), Key.Enter)
            assertMenuOpen()
            focusAndPress(option(2), Key.Enter)
            assertMenuClosed()
            assertSelection(state, 2, 2)

            focusAndPress(picker(), Key.Spacebar)
            assertMenuOpen()
            focusAndPress(option(0), Key.Spacebar)
            assertMenuClosed()
            assertSelection(state, 0, 2, 0)
        }
    }

    @Test
    fun accessibilityExposesTheCurrentValueAndExactlyOneSelectedRadioOption() {
        val state = PickerState()
        composeRule.setContent { PickerFixture(state) }

        configurations.forEach { configuration ->
            resetPicker(state, configuration)
            // Inspect the merged tree used by accessibility, not the native item's
            // decorative text/checkmark or its cleared internal click semantics.
            composeRule.onNodeWithTag(PICKER)
                .assertHasClickAction()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, OPTIONS[1]))
                .performClick()
            assertMenuOpen()
            assertAccessibleOptions(selected = 1)
            composeRule.onNodeWithTag(optionTag(0)).performClick()
            assertMenuClosed()
            assertSelection(state, 0, 0)

            composeRule.onNodeWithTag(PICKER).performClick()
            assertMenuOpen()
            assertAccessibleOptions(selected = 0)
            composeRule.onNodeWithTag(optionTag(0)).performClick()
            assertMenuClosed()
            assertSelection(state, 0, 0)
        }
    }

    private val tolerancePx: Float get() = with(composeRule.density) { 4.dp.toPx() }

    private val configurations: List<PickerConfiguration>
        get() = UiStyle.entries.flatMap { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { mode ->
                listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).map { direction ->
                    PickerConfiguration(style, mode, direction)
                }
            }
        }

    private fun picker() = composeRule.onNodeWithTag(PICKER, useUnmergedTree = true)
    private fun anchor() = composeRule.onNodeWithTag(ANCHOR, useUnmergedTree = true)
    private fun menu() = composeRule.onNodeWithTag(MENU, useUnmergedTree = true)
    private fun option(index: Int) = composeRule.onNodeWithTag(optionTag(index), useUnmergedTree = true)
    private fun optionTag(index: Int) = "nexbox-picker-option-$index"

    private fun currentValue(index: Int) = composeRule.onNode(
        hasText(OPTIONS[index]) and hasAnyAncestor(hasTestTag(ANCHOR)),
        useUnmergedTree = true
    )

    private fun resetPicker(state: PickerState, configuration: PickerConfiguration, width: Dp = 360.dp) {
        assertMenuClosed()
        composeRule.runOnIdle {
            state.appearance = AppearanceSettings(configuration.style, configuration.mode)
            state.direction = configuration.direction
            state.width = width
            state.selected = 1
            state.changes.clear()
        }
        picker().assertIsDisplayed().assertHasClickAction()
        assertSelection(state, 1)
    }

    private fun assertMenuOpen() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(MENU, useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        menu().assertIsDisplayed()
        OPTIONS.indices.forEach { option(it).assertIsDisplayed() }
    }

    private fun assertMenuClosed() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(MENU, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        menu().assertDoesNotExist()
    }

    private fun assertSelection(state: PickerState, selected: Int, vararg changes: Int) {
        composeRule.runOnIdle {
            assertEquals("Only selecting a different option may change the value", selected, state.selected)
            assertEquals("Each different selection must write exactly once", changes.toList(), state.changes)
        }
        picker().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, OPTIONS[selected]))
    }

    private fun assertAccessibleOptions(selected: Int) {
        composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertCountEquals(OPTIONS.size)
        OPTIONS.forEachIndexed { index, label ->
            val node = composeRule.onNodeWithTag(optionTag(index))
                .assertIsEnabled()
                .assertHasClickAction()
                .assertContentDescriptionEquals(label)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            if (index == selected) node.assertIsSelected() else node.assertIsNotSelected()
        }
    }

    private fun focusAndPress(node: SemanticsNodeInteraction, key: Key) {
        val view = (checkNotNull(node.fetchSemanticsNode().root) as ViewRootForTest).view
        // Leave touch mode in the node's own Android window. Miuix uses a Dialog
        // and Material uses a Popup, so requesting focus only on the host is insufficient.
        composeRule.runOnIdle { view.requestFocusFromTouch() }
        node.performSemanticsAction(SemanticsActions.RequestFocus) { requestFocus ->
            assertTrue("The row/option must accept keyboard focus", requestFocus())
        }
        node.assertIsFocused().performKeyInput { pressKey(key) }
    }

    private fun assertMenuGeometry(configuration: PickerConfiguration): PickerGeometry {
        val geometry = menuGeometry()
        val context = configuration.toString()
        assertTrue("$context menu must have a real measured size", geometry.menu.width > 0f && geometry.menu.height > 0f)
        assertContained("$context menu", geometry.menu, geometry.window)
        assertContained("$context anchor", geometry.anchor, geometry.row)
        assertEquals(
            "$context menu must not be horizontally clipped",
            geometry.menuSize.width.toFloat(), geometry.menu.width, tolerancePx
        )
        assertEquals(
            "$context menu must not be vertically clipped",
            geometry.menuSize.height.toFloat(), geometry.menu.height, tolerancePx
        )

        val isLtr = configuration.direction == LayoutDirection.Ltr
        assertTrue(
            "$context anchor must occupy the row's logical trailing side",
            if (isLtr) geometry.anchor.center.x > geometry.row.center.x
            else geometry.anchor.center.x < geometry.row.center.x
        )
        val desiredLeft = if (isLtr) geometry.anchor.right - geometry.menu.width else geometry.anchor.left
        // End alignment is exact unless keeping the menu inside the real window requires
        // clamping. In particular, a 280dp fixture is not a 280dp Android popup window.
        val clampedLeft = desiredLeft.coerceIn(
            geometry.window.left,
            (geometry.window.right - geometry.menu.width).coerceAtLeast(geometry.window.left)
        )
        assertEquals("$context menu must align with the trailing value", clampedLeft, geometry.menu.left, tolerancePx)
        geometry.options.forEachIndexed { index, bounds ->
            assertContained("$context option $index", bounds, geometry.menu)
        }
        return geometry
    }

    private fun assertContained(label: String, inner: Rect, outer: Rect) {
        assertTrue("$label extends past the left edge: $inner / $outer", inner.left >= outer.left - tolerancePx)
        assertTrue("$label extends past the top edge: $inner / $outer", inner.top >= outer.top - tolerancePx)
        assertTrue("$label extends past the right edge: $inner / $outer", inner.right <= outer.right + tolerancePx)
        assertTrue("$label extends past the bottom edge: $inner / $outer", inner.bottom <= outer.bottom + tolerancePx)
    }

    private fun menuGeometry(): PickerGeometry {
        val rowNode = picker().fetchSemanticsNode()
        val anchorNode = anchor().fetchSemanticsNode()
        val menuNode = menu().fetchSemanticsNode()
        val optionNodes = OPTIONS.indices.map { option(it).fetchSemanticsNode() }
        return composeRule.runOnIdle {
            val hostView = (checkNotNull(rowNode.root) as ViewRootForTest).view
            val hostWindowOrigin = hostView.windowOriginOnScreen()
            val visibleFrame = android.graphics.Rect()
            hostView.getWindowVisibleDisplayFrame(visibleFrame)
            PickerGeometry(
                row = rowNode.boundsInHostWindow(hostWindowOrigin),
                anchor = anchorNode.boundsInHostWindow(hostWindowOrigin),
                menu = menuNode.boundsInHostWindow(hostWindowOrigin),
                menuSize = menuNode.size,
                options = optionNodes.map { it.boundsInHostWindow(hostWindowOrigin) },
                window = Rect(
                    visibleFrame.left.toFloat(), visibleFrame.top.toFloat(),
                    visibleFrame.right.toFloat(), visibleFrame.bottom.toFloat()
                ).translate(-hostWindowOrigin),
                hostWindowOriginOnScreen = hostWindowOrigin
            )
        }
    }

    private fun SemanticsNode.boundsInHostWindow(hostWindowOrigin: Offset): Rect {
        val view = (checkNotNull(root) as ViewRootForTest).view
        // boundsInRoot cannot be compared across popup/dialog roots. Even boundsInWindow
        // needs its native window origin normalized when a Popup has a separate window.
        return boundsInWindow.translate(view.windowOriginOnScreen() - hostWindowOrigin)
    }

    private fun View.windowOriginOnScreen(): Offset {
        val onScreen = IntArray(2)
        val inWindow = IntArray(2)
        getLocationOnScreen(onScreen)
        getLocationInWindow(inWindow)
        return Offset((onScreen[0] - inWindow[0]).toFloat(), (onScreen[1] - inWindow[1]).toFloat())
    }

    private fun tapOnScreen(position: Offset) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val downTime = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, position.x, position.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue("Android must receive the outside tap", automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun PickerFixture(state: PickerState) {
        NexBoxTheme(
            darkTheme = state.appearance.themeMode == ThemeMode.DARK,
            appearance = state.appearance
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides state.direction) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 64.dp).width(state.width)) {
                        NexBoxPickerRow(
                            icon = Icons.Default.Palette,
                            title = "Appearance",
                            value = OPTIONS[state.selected],
                            options = OPTIONS,
                            selectedIndex = state.selected,
                            onSelectedIndexChange = { index ->
                                state.changes += index
                                state.selected = index
                            },
                            showDivider = false,
                            modifier = Modifier.testTag(PICKER)
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val PICKER = "fixture-picker"
        const val ANCHOR = "nexbox-picker-anchor"
        const val MENU = "nexbox-picker-menu"
        val OPTIONS = listOf("System", "Light", "Dark")
    }
}

private class PickerState {
    var appearance by mutableStateOf(AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.LIGHT))
    var direction by mutableStateOf(LayoutDirection.Ltr)
    var width by mutableStateOf(360.dp)
    var selected by mutableIntStateOf(1)
    val changes = mutableListOf<Int>()
}

private data class PickerConfiguration(val style: UiStyle, val mode: ThemeMode, val direction: LayoutDirection)

private data class PickerGeometry(
    val row: Rect,
    val anchor: Rect,
    val menu: Rect,
    val menuSize: IntSize,
    val options: List<Rect>,
    val window: Rect,
    val hostWindowOriginOnScreen: Offset
)
