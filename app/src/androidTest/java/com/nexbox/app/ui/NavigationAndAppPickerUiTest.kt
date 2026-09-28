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
import androidx.navigation.NavHostController
import com.nexbox.app.ui.navigation.nexBoxComposable as composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.data.*
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.navigation.primaryNavigationVisible
import com.nexbox.app.ui.navigation.selectedDestination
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
            rule.onNodeWithTag("app-picker-import").assertExists()
            rule.onNodeWithTag("app-picker-refresh").assertExists()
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

    @Test fun importAndRefreshAreOverflowActionsInBothNativeMenus() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var imports = 0
        var refreshes = 0
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Box(Modifier.padding(16.dp)) {
                    AppPickerMoreMenu(AppPickerOptions(), {}, onImport = { imports++ }, onRefresh = { refreshes++ })
                }
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            rule.runOnIdle { style = skin }
            rule.onNodeWithTag("app-picker-import").assertDoesNotExist()
            rule.onNodeWithTag("app-picker-more").performClick()
            rule.onNodeWithTag("app-picker-import").performClick()
            rule.onNodeWithTag("app-picker-refresh").assertDoesNotExist()
            rule.onNodeWithTag("app-picker-more").performClick()
            rule.onNodeWithTag("app-picker-refresh").performClick()
            rule.onNodeWithTag("app-picker-import").assertDoesNotExist()
            rule.runOnIdle { assertEquals(index + 1, imports); assertEquals(index + 1, refreshes) }
        }
    }

    @Test fun committedNavigationDoesNotKeepOldSettingsTargetsOrDelayPrimaryChrome() {
        lateinit var navigation: NavHostController
        var staleSettingsAction: () -> Unit = {}
        rule.setContent {
            NexBoxTheme {
                navigation = rememberNavController()
                val entry by navigation.currentBackStackEntryAsState()
                val route = entry?.destination?.route
                Box(Modifier.requiredWidth(360.dp).fillMaxHeight()) {
                    NexBoxNavigationScaffold(selectedDestination(route), {}, primaryNavigationVisible(route)) {
                        NexBoxNavHost(navigation) {
                            composable("apps") { Text("Home body", Modifier.testTag("nav-home-body")) }
                            composable("settings") { source ->
                                SideEffect { staleSettingsAction = { navigation.navigateFrom(source, "settings/detail") } }
                                Text("Settings body", Modifier.testTag("nav-settings-body"))
                            }
                            composable("settings/detail") { Text("Detail", Modifier.testTag("nav-detail-body")) }
                        }
                    }
                }
            }
        }
        rule.runOnIdle { navigation.navigate("settings") }
        rule.onNodeWithTag("nav-settings-body").assertExists()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { navigation.navigate("apps") }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("nav-home-body").assertExists()
        rule.onNodeWithTag("nav-settings-body").assertDoesNotExist()
        rule.runOnUiThread { staleSettingsAction() }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("nav-detail-body").assertDoesNotExist()
        rule.runOnUiThread { navigation.navigate("settings/detail") }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("nexbox-navigation-bar").assertDoesNotExist()
        rule.runOnUiThread { navigation.popBackStack() }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("nav-detail-body").assertDoesNotExist()
        rule.onNodeWithTag("nexbox-navigation-bar").assertExists()
        rule.mainClock.autoAdvance = true
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun showingTheSearchKeyboardKeepsBottomNavigationAndItsReservedSpace() {
        val search = NexBoxSearchState()
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var bottomPadding = 0.dp
        var imeVisible = false
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Box(Modifier.requiredWidth(360.dp).fillMaxHeight()) {
                    NexBoxNavigationScaffold(NavDestination.APPS, {}) {
                        val padding = LocalNavigationPadding.current
                        val keyboardVisible = WindowInsets.isImeVisible
                        SideEffect { bottomPadding = padding.calculateBottomPadding(); imeVisible = keyboardVisible }
                        NexBoxSearchField(search, "Search")
                    }
                }
            }
        }
        UiStyle.entries.forEach { skin ->
            rule.runOnIdle { style = skin }
            val before = rule.onNodeWithTag("nexbox-navigation-bar").fetchSemanticsNode().boundsInRoot
            val beforePadding = bottomPadding
            rule.onNodeWithTag("nexbox-search").performClick()
            rule.waitUntil(5_000) { imeVisible }
            rule.onNodeWithTag("nexbox-navigation-bar").assertExists()
            val withKeyboard = rule.onNodeWithTag("nexbox-navigation-bar").fetchSemanticsNode().boundsInRoot
            // Test activities may resize their entire window for the IME. The bar itself
            // and the content's reserved space must remain unchanged in either window mode.
            assertEquals(before.width, withKeyboard.width, 1f)
            assertEquals(before.height, withKeyboard.height, 1f)
            rule.runOnIdle { assertEquals(beforePadding, bottomPadding); search.clearFocus() }
            rule.waitUntil(5_000) { !imeVisible }
            rule.onNodeWithTag("nexbox-navigation-bar").assertExists()
            rule.runOnIdle { assertEquals(beforePadding, bottomPadding) }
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
