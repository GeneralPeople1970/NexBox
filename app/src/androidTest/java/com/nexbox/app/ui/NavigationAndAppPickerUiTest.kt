package com.nexbox.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.*
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.apps.AppGridItem
import com.nexbox.app.view.apps.AppPickerMoreMenu
import com.nexbox.app.view.apps.AppPickerRow
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationAndAppPickerUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun hidingPrimaryNavigationRemovesBothKindsOfInsetsWithoutRemountingContent() {
        var show by mutableStateOf(true)
        var wide by mutableStateOf(false)
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var glass by mutableStateOf(false)
        var mounted = 0
        var bottom = 0.dp
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                NexBoxTheme(appearance = AppearanceSettings(uiStyle = style, liquidGlassEnabled = glass)) {
                    NexBoxGlassRoot(glass) {
                        Box(Modifier.requiredWidth(if (wide) 700.dp else 360.dp).fillMaxHeight().testTag("nav-viewport")) {
                            NexBoxNavigationScaffold(NavDestination.APPS, {}, showNavigation = show) {
                                DisposableEffect(Unit) { mounted++; onDispose {} }
                                val padding = LocalNavigationPadding.current
                                SideEffect { bottom = padding.calculateBottomPadding() }
                                Box(Modifier.fillMaxSize().testTag("nav-content")) { Text("Persistent page") }
                            }
                        }
                    }
                }
            }
        }
        UiStyle.entries.forEach { skin ->
            listOf(false, true).forEach { useGlass ->
                listOf(false, true).forEach { useRail ->
                    rule.runOnIdle { style = skin; glass = useGlass; wide = useRail; show = true }
                    rule.onNodeWithTag(if (useRail) "nexbox-navigation-rail" else "nexbox-navigation-bar").assertExists()
                    rule.runOnIdle { assertEquals(1, mounted); if (!useRail) assertTrue(bottom > 0.dp) }
                    rule.runOnIdle { show = false }
                    rule.onNodeWithTag("nexbox-navigation-rail").assertDoesNotExist()
                    rule.onNodeWithTag("nexbox-navigation-bar").assertDoesNotExist()
                    val content = rule.onNodeWithTag("nav-content").fetchSemanticsNode().boundsInRoot
                    val viewport = rule.onNodeWithTag("nav-viewport").fetchSemanticsNode().boundsInRoot
                    assertEquals(viewport.left, content.left, 1f)
                    rule.runOnIdle { assertEquals(0.dp, bottom); assertEquals(1, mounted) }
                }
            }
        }
    }

    @Test fun overflowDefaultsTogglesAndAllSortChoicesWorkInBothSkins() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var options by mutableStateOf(AppPickerOptions())
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Box(Modifier.padding(16.dp)) { AppPickerMoreMenu(options, { options = it(options) }) }
            }
        }
        UiStyle.entries.forEach { skin ->
            rule.runOnIdle { style = skin; options = AppPickerOptions() }
            rule.onNodeWithTag("app-picker-more").performClick()
            rule.onNodeWithTag("app-picker-show-package").assertIsOn().performClick()
            rule.onNodeWithTag("app-picker-show-system").assertIsOff().performClick()
            rule.onNodeWithTag("app-picker-reverse").assertIsOff().performClick()
            rule.runOnIdle { assertFalse(options.showPackageName); assertTrue(options.showSystemApps); assertTrue(options.reverse) }
            rule.onNodeWithTag("app-picker-sort").performClick()
            rule.onNodeWithTag("app-picker-sort-${AppPickerSort.LAST_UPDATE_TIME.name}").performClick()
            rule.runOnIdle { assertEquals(AppPickerSort.LAST_UPDATE_TIME, options.sort) }
            rule.onNodeWithTag("app-picker-show-system").assertDoesNotExist()
        }
    }

    @Test fun homeNeverShowsPackagesAndPickerVisibilityDoesNotChangeItsActions() {
        var showPackage by mutableStateOf(true)
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var picked = 0
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Column {
                    AppGridItem(AppInfo("Home name", null, "home.hidden.package"), {}, {})
                    AppPickerRow(InstalledAppBean("Picker name", null, "picker.package"), showPackage, { picked++ }, {})
                }
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            rule.runOnIdle { style = skin; showPackage = true }
            rule.onNodeWithText("home.hidden.package").assertDoesNotExist()
            rule.onNodeWithText("Home name").assertExists()
            rule.onNodeWithText("picker.package").assertExists()
            rule.runOnIdle { showPackage = false }
            rule.onNodeWithText("picker.package").assertDoesNotExist()
            rule.onNodeWithText("Picker name").performClick()
            rule.runOnIdle { assertEquals(index + 1, picked) }
        }
    }
}
