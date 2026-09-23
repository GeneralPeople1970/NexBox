package com.nexbox.app.view.apps

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.NexBoxSearchField
import com.nexbox.app.ui.components.NexBoxSearchState
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.util.AppListPermissionState
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppListUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val composeRule = createComposeRule()

    @Test
    fun backNavigationIsAnnouncedAsBackAndInvokesTheCallbackInBothSkins() {
        val style = mutableStateOf(UiStyle.MATERIAL3)
        var backClicks = 0
        composeRule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style.value)) {
                NexBoxTopAppBar(title = "Navigation fixture", onBack = { backClicks++ })
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            composeRule.runOnIdle { style.value = skin }
            composeRule.onNodeWithContentDescription(resource(R.string.cancel)).assertDoesNotExist()
            composeRule.onNodeWithContentDescription(resource(R.string.navigate_back)).performClick()
            composeRule.runOnIdle { assertEquals(index + 1, backClicks) }
        }
    }

    @Test
    fun closingTheRealSearchActionClearsTheFilterFocusAndKeyboardInBothSkins() {
        val style = mutableStateOf(UiStyle.MATERIAL3)
        val search = NexBoxSearchState("hook", true)
        var clearedFocus = 0
        var hiddenKeyboard = 0
        val focus = object : FocusManager {
            override fun clearFocus(force: Boolean) { assertTrue(force); clearedFocus++ }
            override fun moveFocus(focusDirection: FocusDirection): Boolean = false
        }
        val keyboard = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() { hiddenKeyboard++ }
        }
        composeRule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style.value)) {
                CompositionLocalProvider(LocalFocusManager provides focus, LocalSoftwareKeyboardController provides keyboard) {
                    Column {
                        NexBoxSearchField(search, "Search")
                        listOf("hook-visible", "other-visible").filter { it.contains(search.query) }.forEach { Text(it) }
                    }
                }
            }
        }
        val closeSearch = resource(R.string.app_search_close)
        UiStyle.entries.forEachIndexed { index, skin ->
            composeRule.runOnIdle { style.value = skin; search.query = "hook"; search.active = true }
            composeRule.onNodeWithText("other-visible").assertDoesNotExist()
            composeRule.onNodeWithContentDescription(closeSearch).performClick()
            composeRule.runOnIdle {
                assertEquals("", search.query)
                assertFalse(search.active)
                assertEquals(index + 1, clearedFocus)
                assertEquals(index + 1, hiddenKeyboard)
            }
            composeRule.onNodeWithText("other-visible").assertExists()
            composeRule.onNodeWithTag("nexbox-search").assertExists()
        }
    }

    @Test
    fun deniedAccessOffersWorkingSettingsRetryAndApkActionsInBothSkins() {
        val style = mutableStateOf(UiStyle.MATERIAL3)
        var settingsClicks = 0
        var retryClicks = 0
        var apkClicks = 0
        composeRule.setContent {
            NexBoxTheme(darkTheme = true, appearance = AppearanceSettings(uiStyle = style.value)) {
                AppListPermissionEmptyState(
                    AppListPermissionState.DENIED,
                    modifier = Modifier.fillMaxSize(),
                    onOpenSettings = { settingsClicks++ },
                    onRetry = { retryClicks++ },
                    onInstallFile = { apkClicks++ }
                )
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            composeRule.runOnIdle { style.value = skin }
            composeRule.onNodeWithText(resource(R.string.app_list_permission_required_title)).assertExists()
            composeRule.onNodeWithText(resource(R.string.app_list_permission_settings)).performScrollTo().performClick()
            composeRule.onNodeWithText(resource(R.string.xp_refresh)).performScrollTo().performClick()
            composeRule.onNodeWithText(resource(R.string.install_from_file)).performScrollTo().performClick()
            composeRule.runOnIdle {
                assertEquals(index + 1, settingsClicks)
                assertEquals(index + 1, retryClicks)
                assertEquals(index + 1, apkClicks)
            }
        }
    }

    private fun resource(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
}
