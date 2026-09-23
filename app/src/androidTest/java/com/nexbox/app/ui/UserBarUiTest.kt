package com.nexbox.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.UserTab
import com.nexbox.app.ui.components.NexBoxUserBar
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise overflow with sparse IDs without creating or modifying real sandbox users. */
@RunWith(AndroidJUnit4::class)
class UserBarUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test
    fun fixedWidthUsersScrollAndLongPressTargetsCorrectUserInBothStyles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ids = listOf(0, 3, 7, 12, 25, 40, 99)
        var selected by mutableIntStateOf(0)
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var managed = -1
        compose.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                Box(Modifier.width(320.dp)) {
                    NexBoxUserBar(ids.map { UserTab(it, null) }, selected, { selected = it }, { managed = it })
                }
            }
        }
        UiStyle.entries.forEachIndexed { index, nextStyle ->
            compose.runOnIdle { style = nextStyle; selected = 0 }
            // The former add_user resource is gone; keep its known labels out of this bar.
            listOf("多开", "多開", "添加多开分身", "Add User Profile").forEach { oldLabel ->
                compose.onNodeWithText(oldLabel).assertDoesNotExist()
            }
            compose.onNodeWithText(context.getString(R.string.user_prefix, 0))
                .assertWidthIsEqualTo(NexBoxSpacing.userTabWidth).assertIsSelected()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(ids.lastIndex)
            compose.onNodeWithText(context.getString(R.string.user_prefix, 99))
                .assertIsDisplayed().performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(99, selected) }
            compose.onNodeWithText(context.getString(R.string.user_prefix, 99))
                .performTouchInput { longClick() }
            compose.runOnIdle { assertEquals(99, managed) }
        }
    }
}
