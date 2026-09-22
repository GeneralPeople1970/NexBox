package com.nexbox.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.apps.HomeHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Production home-header fixtures only; no app lists, virtual users, or persisted preferences. */
@RunWith(AndroidJUnit4::class)
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class HomeHeaderUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun eachSkinUsesItsOwnNativeHeadingScaleAndInset() {
        val state = HeaderState()
        composeRule.setContent { HeaderFixture(state) }

        configurations.forEach { configuration ->
            composeRule.runOnIdle { state.configuration = configuration }
            val context = configuration.toString()
            val headerBounds = header().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val title = title().assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val titleBounds = title.fetchSemanticsNode().boundsInRoot
            val actionBounds = action(false).assertIsDisplayed().assertHasClickAction()
                .fetchSemanticsNode().boundsInRoot
            val miuix = configuration.style == UiStyle.MIUIX
            val expectedInset = with(composeRule.density) { (if (miuix) 28.dp else 16.dp).toPx() }
            if (configuration.direction == LayoutDirection.Ltr) {
                assertEquals("$context left-aligned title", headerBounds.left + expectedInset, titleBounds.left, tolerance)
                assertTrue("$context title must stay clear of search",
                    titleBounds.right <= actionBounds.left || titleBounds.top >= actionBounds.bottom)
            } else {
                assertEquals("$context logical-start title", headerBounds.right - expectedInset, titleBounds.right, tolerance)
                assertTrue("$context title must stay clear of search",
                    titleBounds.left >= actionBounds.right || titleBounds.top >= actionBounds.bottom)
            }

            val layouts = mutableListOf<TextLayoutResult>()
            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                assertTrue(getLayout(layouts))
            }
            val layout = layouts.single()
            assertEquals(resource(R.string.app_name), layout.layoutInput.text.text)
            assertEquals(if (miuix) 36.sp else 28.sp, layout.layoutInput.style.fontSize)
            assertEquals(if (miuix) FontWeight.Medium else FontWeight.Normal, layout.layoutInput.style.fontWeight)
            assertEquals(1, layout.lineCount)
            assertFalse("$context must show the full brand name", layout.isLineEllipsized(0))
            assertFalse("$context title must not clip vertically", layout.didOverflowHeight)
            listOf("Apps", "应用列表", "應用程式").forEach { oldTitle ->
                composeRule.onNodeWithText(oldTitle).assertDoesNotExist()
            }
            composeRule.onNodeWithContentDescription(resource(R.string.navigate_back)).assertDoesNotExist()
        }
    }

    @Test
    fun closingSearchClearsTheQueryAndRestoresTheBrandWithoutMovingTheAction() {
        val state = HeaderState()
        composeRule.setContent { HeaderFixture(state) }

        configurations.forEach { configuration ->
            composeRule.runOnIdle { state.configuration = configuration }
            val before = action(false).fetchSemanticsNode().boundsInRoot
            action(false).performClick()
            title().assertDoesNotExist()
            editor().assertIsDisplayed().performTextReplacement("hook")
            composeRule.runOnIdle { assertEquals("hook", state.query) }
            val during = action(true).assertHasClickAction().fetchSemanticsNode().boundsInRoot
            assertEquals("$configuration action left edge", before.left, during.left, tolerance)
            assertEquals("$configuration action right edge", before.right, during.right, tolerance)

            action(true).performClick()
            editor().assertDoesNotExist()
            title().assertIsDisplayed()
            composeRule.runOnIdle {
                assertFalse(state.searchActive)
                assertEquals("", state.query)
            }
            val after = action(false).fetchSemanticsNode().boundsInRoot
            assertEquals(before.left, after.left, tolerance)
            assertEquals(before.right, after.right, tolerance)
        }
    }

    @Test
    fun changingSkinOrColorModePreservesAnActiveSearch() {
        val state = HeaderState().apply {
            searchActive = true
            query = "keep this filter"
        }
        composeRule.setContent { HeaderFixture(state) }

        configurations.forEach { configuration ->
            composeRule.runOnIdle { state.configuration = configuration }
            editor().assertIsDisplayed().assertTextEquals("keep this filter")
            action(true).assertIsDisplayed().assertHasClickAction()
            title().assertDoesNotExist()
            composeRule.runOnIdle { assertTrue(state.searchActive) }
        }
        action(true).performClick()
        title().assertIsDisplayed()
        composeRule.runOnIdle { assertEquals("", state.query) }
    }

    private val tolerance: Float get() = with(composeRule.density) { 1.dp.toPx() }
    private val configurations: List<HeaderConfiguration>
        get() = UiStyle.entries.flatMap { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { mode ->
                listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).flatMap { direction ->
                    listOf(320.dp, 360.dp).map { width -> HeaderConfiguration(style, mode, direction, width) }
                }
            }
        }

    private fun header() = composeRule.onNodeWithTag(HEADER_TAG, useUnmergedTree = true)
    // LargeTopAppBar composes expanded and collapsed titles, clearing semantics on the
    // hidden one. Query the public tree, just as accessibility does, not both internals.
    private fun title() = composeRule.onNodeWithText(resource(R.string.app_name))
    private fun action(active: Boolean) = composeRule.onNodeWithContentDescription(
        resource(if (active) R.string.app_search_close else R.string.app_search_open)
    )
    private fun editor() = composeRule.onNode(hasSetTextAction(), useUnmergedTree = true)
    private fun resource(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Composable
    private fun HeaderFixture(state: HeaderState) {
        val configuration = state.configuration
        NexBoxTheme(
            appearance = AppearanceSettings(configuration.style, configuration.mode),
            darkTheme = configuration.mode == ThemeMode.DARK
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides configuration.direction) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    HomeHeader(
                        searchQuery = state.query,
                        isSearchActive = state.searchActive,
                        onQueryChange = { state.query = it },
                        onSearchActiveChange = { state.searchActive = it },
                        modifier = Modifier.width(configuration.width).testTag(HEADER_TAG)
                    )
                }
            }
        }
    }

    private companion object {
        const val HEADER_TAG = "home-header-fixture"
    }
}

private class HeaderState {
    var configuration by mutableStateOf(HeaderConfiguration(UiStyle.MATERIAL3, ThemeMode.LIGHT, LayoutDirection.Ltr, 360.dp))
    var query by mutableStateOf("")
    var searchActive by mutableStateOf(false)
}

private data class HeaderConfiguration(val style: UiStyle, val mode: ThemeMode, val direction: LayoutDirection, val width: Dp)
