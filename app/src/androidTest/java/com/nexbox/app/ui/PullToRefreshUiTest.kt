package com.nexbox.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.NexBoxPullToRefresh
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PullToRefreshUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun aFastRefreshCanBeRepeatedWithoutRemountingTheListInEitherSkin() {
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var enabled by mutableStateOf(true)
        var refreshes = 0
        var mounts = 0
        rule.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                NexBoxPullToRefresh(refreshing = false, onRefresh = { refreshes++ },
                    enabled = enabled, modifier = Modifier.fillMaxSize()) {
                    DisposableEffect(Unit) { mounts++; onDispose {} }
                    LazyColumn(Modifier.fillMaxSize().testTag("refresh-list")) {
                        item { Text("Refresh fixture") }
                    }
                }
            }
        }
        UiStyle.entries.forEachIndexed { index, skin ->
            rule.runOnIdle { style = skin }
            repeat(2) { gesture ->
                rule.onNodeWithTag("refresh-list").performTouchInput { swipeDown() }
                rule.waitUntil(5_000) { refreshes == index * 2 + gesture + 1 }
                rule.waitForIdle()
            }
            rule.runOnIdle { enabled = false }
            rule.onNodeWithTag("refresh-list").performTouchInput { swipeDown() }
            rule.runOnIdle {
                assertEquals((index + 1) * 2, refreshes)
                assertEquals(1, mounts)
                enabled = true
            }
        }
    }
}
