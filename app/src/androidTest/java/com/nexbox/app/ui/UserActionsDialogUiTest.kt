package com.nexbox.app.ui

import android.os.Parcel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.NexBoxUserBar
import com.nexbox.app.ui.components.UserTab
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.apps.UserActionsDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.core.system.user.BUserInfo

/** In-memory users and callback counters only; no repositories, Binder calls, or real user writes. */
@RunWith(AndroidJUnit4::class)
class UserActionsDialogUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun longPressMenuRenamesOnlyAfterExplicitConfirmationInBothSkins() {
        val state = UserDialogState()
        composeRule.setContent { DialogFixture(state) }

        UiStyle.entries.forEach { style ->
            reset(state, style)
            openMenu(state)
            assertNoWrites(state)
            button(R.string.user_rename).performClick()
            assertName(INITIAL_NAME)
            editor().performTextReplacement("  Updated name  ")
            assertNoWrites(state)

            button(R.string.done).performClick()
            composeRule.runOnIdle {
                assertEquals(listOf("Updated name"), state.renames)
                assertTrue(state.deletions.isEmpty())
                assertEquals(0, state.dismissals)
            }
        }
    }

    @Test
    fun deletingRequiresTheWarningAndASeparateConfirmationInBothSkins() {
        val state = UserDialogState()
        composeRule.setContent { DialogFixture(state) }

        UiStyle.entries.forEach { style ->
            reset(state, style)
            openMenu(state)
            assertNoWrites(state)
            button(R.string.user_delete).performClick()
            warning(INITIAL_NAME).assertIsDisplayed()
            assertNoWrites(state)

            button(R.string.user_delete).performClick()
            composeRule.runOnIdle {
                assertEquals(listOf(USER_ID to INITIAL_GENERATION), state.deletions)
                assertTrue(state.renames.isEmpty())
                assertEquals(0, state.dismissals)
            }
        }
    }

    @Test
    fun cancellingMenuRenameOrDeleteNeverWritesInEitherSkin() {
        val state = UserDialogState()
        composeRule.setContent { DialogFixture(state) }

        UiStyle.entries.forEach { style ->
            listOf("menu", "rename", "delete").forEach { mode ->
                reset(state, style)
                openMenu(state)
                when (mode) {
                    "rename" -> {
                        button(R.string.user_rename).performClick()
                        editor().performTextReplacement("Discard this draft")
                    }
                    "delete" -> {
                        button(R.string.user_delete).performClick()
                        warning(INITIAL_NAME).assertIsDisplayed()
                    }
                }
                button(R.string.cancel).performClick()
                button(R.string.cancel).assertDoesNotExist()
                assertNoWrites(state)
                composeRule.runOnIdle {
                    assertEquals(1, state.dismissals)
                    assertFalse(state.visible)
                }
            }
        }
    }

    @Test
    fun busyBlocksMenuInputDuplicateConfirmationAndCancellation() {
        val state = UserDialogState()
        composeRule.setContent { DialogFixture(state) }

        UiStyle.entries.forEach { style ->
            reset(state, style)
            openMenu(state)
            composeRule.runOnIdle { state.busy = true }
            button(R.string.user_rename).assertIsNotEnabled().performTouchInput { click() }
            button(R.string.user_delete).assertIsNotEnabled().performTouchInput { click() }
            editor().assertDoesNotExist()
            warning(INITIAL_NAME).assertDoesNotExist()
            assertBusyCannotDismiss(state)
            assertNoWrites(state)

            reset(state, style)
            openMenu(state)
            button(R.string.user_rename).performClick()
            editor().performTextReplacement("Rename once")
            button(R.string.done).performClick() // The fixture enters busy synchronously.
            editor().assertIsNotEnabled()
            assertName("Rename once")
            button(R.string.done).assertIsNotEnabled().performTouchInput { click() }
            assertBusyCannotDismiss(state)
            composeRule.runOnIdle {
                assertEquals(listOf("Rename once"), state.renames)
                assertTrue(state.deletions.isEmpty())
            }

            reset(state, style)
            openMenu(state)
            button(R.string.user_delete).performClick()
            button(R.string.user_delete).performClick()
            button(R.string.user_delete).assertIsNotEnabled().performTouchInput { click() }
            assertBusyCannotDismiss(state)
            composeRule.runOnIdle {
                assertEquals(listOf(USER_ID to INITIAL_GENERATION), state.deletions)
                assertTrue(state.renames.isEmpty())
            }
        }
    }

    @Test
    fun reusingAnIdWithANewGenerationResetsModeAndDraftName() {
        val state = UserDialogState()
        composeRule.setContent { DialogFixture(state) }

        UiStyle.entries.forEach { style ->
            listOf("rename", "delete").forEach { oldMode ->
                reset(state, style)
                openMenu(state)
                if (oldMode == "rename") {
                    button(R.string.user_rename).performClick()
                    editor().performTextReplacement("Unsaved old draft")
                } else {
                    button(R.string.user_delete).performClick()
                    warning(INITIAL_NAME).assertIsDisplayed()
                }

                // Keep the same dialog composition alive; only the user's generation changes.
                composeRule.runOnIdle {
                    state.user = fixtureUser(USER_ID, INITIAL_GENERATION + 1L, "Replacement user")
                }
                button(R.string.user_rename).assertIsDisplayed()
                button(R.string.user_delete).assertIsDisplayed()
                editor().assertDoesNotExist()
                warning(INITIAL_NAME).assertDoesNotExist()
                button(R.string.user_rename).performClick()
                assertName("Replacement user")
                assertNoWrites(state)
            }
        }
    }

    private fun reset(state: UserDialogState, style: UiStyle) {
        composeRule.runOnIdle { state.visible = false }
        button(R.string.cancel).assertDoesNotExist()
        composeRule.runOnIdle {
            state.style = style
            state.user = fixtureUser(USER_ID, INITIAL_GENERATION, INITIAL_NAME)
            state.busy = false
            state.renames.clear()
            state.deletions.clear()
            state.dismissals = 0
            state.longPresses = 0
        }
    }

    private fun openMenu(state: UserDialogState) {
        composeRule.onNodeWithText(INITIAL_NAME).assertIsDisplayed().assertHasClickAction()
            .performTouchInput { longClick() }
        button(R.string.user_rename).assertIsDisplayed()
        button(R.string.user_delete).assertIsDisplayed()
        composeRule.runOnIdle {
            assertTrue(state.visible)
            assertEquals(1, state.longPresses)
        }
    }

    private fun assertBusyCannotDismiss(state: UserDialogState) {
        button(R.string.cancel).assertIsNotEnabled().performTouchInput { click() }
        Espresso.pressBack()
        button(R.string.cancel).assertIsDisplayed()
        composeRule.runOnIdle {
            assertTrue(state.busy)
            assertTrue(state.visible)
            assertEquals(0, state.dismissals)
        }
    }

    private fun assertNoWrites(state: UserDialogState) = composeRule.runOnIdle {
        assertTrue(state.renames.isEmpty())
        assertTrue(state.deletions.isEmpty())
    }

    private fun button(id: Int) = composeRule.onNode(hasText(resource(id)) and hasClickAction())
    private fun editor() = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
    private fun assertName(name: String) = editor().assert(
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(name))
    )
    private fun warning(name: String) = composeRule.onNodeWithText(resource(R.string.user_delete_warning, name))
    private fun resource(id: Int, vararg args: Any) =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Composable
    private fun DialogFixture(state: UserDialogState) {
        NexBoxTheme(appearance = AppearanceSettings(uiStyle = state.style)) {
            Box(Modifier.width(320.dp)) {
                NexBoxUserBar(
                    users = listOf(UserTab(state.user.id, state.user.name)),
                    selectedUserId = state.user.id,
                    onSelectUser = {},
                    onManageUser = { id ->
                        check(id == state.user.id)
                        state.longPresses++
                        state.visible = true
                    }
                )
            }
            if (state.visible) UserActionsDialog(
                user = state.user,
                busy = state.busy,
                onDismiss = {
                    state.dismissals++
                    state.visible = false
                },
                onRename = { name ->
                    state.renames += name
                    state.busy = true
                },
                onDelete = {
                    state.deletions += state.user.id to state.user.createTime
                    state.busy = true
                }
            )
        }
    }

    private companion object {
        const val USER_ID = 7
        const val INITIAL_GENERATION = 1_001L
        const val INITIAL_NAME = "Fixture user"
    }
}

private class UserDialogState {
    var style by mutableStateOf(UiStyle.MATERIAL3)
    var user by mutableStateOf(fixtureUser(7, 1_001L, "Fixture user"))
    var visible by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var dismissals = 0
    var longPresses = 0
    val renames = mutableListOf<String>()
    val deletions = mutableListOf<Pair<Int, Long>>()
}

/** BUserInfo's empty constructor is package-private; this Parcel stays entirely in memory. */
private fun fixtureUser(id: Int, generation: Long, name: String): BUserInfo {
    val parcel = Parcel.obtain()
    return try {
        parcel.writeInt(id)
        parcel.writeInt(-1)
        parcel.writeString(name)
        parcel.writeLong(generation)
        parcel.setDataPosition(0)
        BUserInfo.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}
