package com.nexbox.app.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import com.nexbox.app.view.spoof.DeviceCatalogDialog
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchInteractionUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun blankTapKeepsResultsAndBackHasExactlyTwoSearchStages() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        val search = NexBoxSearchState()
        var navigated = 0
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                BackHandler { navigated++ }
                Column(Modifier.fillMaxSize().dismissSearchFocusOnBlankTap(search)) {
                    Text("Title")
                    NexBoxSearchField(search, "Search apps", Modifier.padding(16.dp))
                    listOf("微信", "Mail").filter { it.contains(search.query, true) }.forEach { Text(it) }
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("search-blank"))
                }
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            rule.runOnIdle { style = skin }
            val before = field().fetchSemanticsNode().boundsInRoot
            field().performClick().performTextInput("微信")
            field().assertIsFocused()
            rule.onNodeWithText("Mail").assertDoesNotExist()
            rule.onNodeWithTag("search-blank").performTouchInput { click() }
            field().assertIsNotFocused()
            rule.runOnIdle { assertEquals("微信", search.query); assertTrue(search.active) }
            assertEquals(before, field().fetchSemanticsNode().boundsInRoot)
            // Already blurred: the next back exits search, not the page.
            Espresso.pressBack()
            rule.waitUntil { !search.active }
            rule.onNodeWithText("Mail").assertExists()
            rule.runOnIdle { assertEquals(index, navigated) }

            field().performClick().performTextInput("Mail")
            field().assertIsFocused()
            rule.runOnIdle { assertEquals("$skin query before first back", "Mail", search.query) }
            Espresso.pressBack()
            rule.waitUntil(5_000) { !search.focused }
            rule.runOnIdle { assertEquals("$skin query after first back", "Mail", search.query); assertTrue(search.active) }
            Espresso.pressBack()
            rule.waitUntil { !search.active }
            rule.runOnIdle { assertEquals("", search.query); assertEquals(index, navigated) }
            Espresso.pressBack()
            rule.runOnIdle { assertEquals(index + 1, navigated) }
        }
    }

    @Test fun miuixFocusKeepsTheContainerColourAndEmptyQueriesHaveNoClearAction() {
        val search = NexBoxSearchState()
        var dark by mutableStateOf(false)
        rule.setContent {
            NexBoxTheme(darkTheme = dark, appearance = AppearanceSettings(uiStyle = UiStyle.MIUIX)) {
                NexBoxSearchField(search, "Search", Modifier.padding(16.dp))
            }
        }
        val close = rule.activity.getString(R.string.app_search_close)
        listOf(false, true).forEach { useDark ->
            rule.runOnIdle { search.close(); dark = useDark }
            val image = field().captureToImage().toPixelMap()
            val before = image[image.width - 20, image.height / 2]
            field().performClick().assertIsFocused()
            rule.onNodeWithContentDescription(close).assertDoesNotExist()
            rule.mainClock.advanceTimeBy(300)
            val focused = field().captureToImage().toPixelMap()
            assertEquals(before, focused[focused.width - 20, focused.height / 2])
            field().performTextInput("query")
            rule.onNodeWithContentDescription(close).assertExists()
            field().performTextClearance()
            rule.onNodeWithContentDescription(close).assertDoesNotExist()
            field().assertIsFocused()
        }
    }

    @Test fun dialogSearchConsumesBackBeforeTheWindowDismissesInBothSkins() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var show by mutableStateOf(false)
        val search = NexBoxSearchState()
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Text("Page")
                if (show) AlertDialog(onDismissRequest = { show = false }, searchState = search,
                    title = { Text("Picker title") }, text = {
                        Column(Modifier.dismissSearchFocusOnBlankTap(search)) {
                            NexBoxSearchField(search, "Dialog search")
                            Box(Modifier.fillMaxWidth().height(80.dp).testTag("dialog-blank"))
                        }
                    }, confirmButton = { TextButton(onClick = { show = false }) { Text("Done") } })
            }
        }
        UiStyle.entries.forEach { skin ->
            rule.runOnIdle { style = skin; show = true }
            field().performClick().performTextInput("keep")
            Espresso.pressBack()
            rule.waitUntil(5_000) { !search.focused }
            rule.runOnIdle { assertTrue(show); assertEquals("keep", search.query) }
            Espresso.pressBack()
            rule.waitUntil { !search.active }
            rule.runOnIdle { assertTrue(show); assertEquals("", search.query) }
            Espresso.pressBack()
            rule.waitUntil { !show }
        }
    }

    @Test fun recreationRestoresOnlyQueryAndSessionAndLargeTextDoesNotResizeOnActivation() {
        val restoration = StateRestorationTester(rule)
        var style by mutableStateOf(UiStyle.MATERIAL3)
        lateinit var search: NexBoxSearchState
        restoration.setContent {
            NexBoxTheme(darkTheme = true, appearance = AppearanceSettings(uiStyle = style)) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                    search = rememberNexBoxSearchState()
                    NexBoxSearchField(search, "Search")
                }
            }
        }
        field().performClick().performTextInput("retained")
        rule.runOnIdle { search.clearFocus() }
        val before = field().fetchSemanticsNode().boundsInRoot
        restoration.emulateSavedInstanceStateRestore()
        field().assertIsNotFocused().assertTextEquals("retained")
        rule.runOnIdle { assertTrue(search.active); style = UiStyle.MIUIX }
        field().assertIsNotFocused().assertTextEquals("retained")
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.app_search_close)).performClick()
        assertEquals(before, field().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun actualDeviceCatalogKeepsItsFiltersWhenSearchIsClearedWithoutSelectingADevice() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var show by mutableStateOf(false)
        var selected = 0
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                if (show) DeviceCatalogDialog(onDismiss = { show = false }, onSelected = { selected++ })
            }
        }
        UiStyle.entries.forEach { skin ->
            rule.runOnIdle { style = skin; show = true }
            field().performClick().performTextInput("__no_such_device__")
            rule.onNodeWithTag("device-catalog-templates").assertIsOff().performClick().assertIsOn()
            rule.onNodeWithTag("device-catalog-compatible").assertIsOn()
            rule.onNodeWithText(rule.activity.getString(R.string.device_catalog_use)).assertIsNotEnabled()
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.app_search_close)).performClick()
            field().assertIsNotFocused().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
            rule.onNodeWithTag("device-catalog-templates").assertIsOn()
            rule.onNodeWithTag("device-catalog-compatible").assertIsOn()
            rule.runOnIdle { assertEquals(0, selected) }
            rule.onNodeWithText(rule.activity.getString(R.string.cancel)).performClick()
            rule.waitUntil { !show }
        }
    }

    private fun field() = rule.onNodeWithTag("nexbox-search")
}
