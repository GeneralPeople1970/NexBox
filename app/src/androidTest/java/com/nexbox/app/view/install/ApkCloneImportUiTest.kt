package com.nexbox.app.view.install

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.CloneTarget
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Static host UI fixtures, without APKs, repositories, Binder calls, or real user mutations. */
@RunWith(AndroidJUnit4::class)
class ApkCloneImportUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun partialResultsRemainVisibleUntilTheUserClosesThemInBothStyles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var closed = 0
        val state = ApkCloneImportState(
            total = 3, processed = 3, successful = 1, skipped = 1,
            failures = listOf(ApkCloneImportFailure(3, R.string.install_fail)),
            target = CloneTarget(7, 107L), completed = true
        )
        compose.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                ApkCloneImportScreen(state, {}, {}, { closed++ })
            }
        }
        UiStyle.entries.forEachIndexed { index, nextStyle ->
            compose.runOnIdle { style = nextStyle }
            compose.onNodeWithText(context.getString(R.string.apk_clone_import_complete)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.apk_clone_import_summary, 1, 1, 1)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.apk_clone_import_failure, 3, context.getString(R.string.install_fail)))
                .assertIsDisplayed()
            compose.runOnIdle { assertEquals(index, closed) }
            compose.onNodeWithText(context.getString(R.string.done)).performClick()
            compose.runOnIdle { assertEquals(index + 1, closed) }
        }
    }

    @Test fun duplicateConfirmationNamesThePackageAndOffersIndependentCancelAndCreateActions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var style by mutableStateOf(UiStyle.MATERIAL3)
        var pending by mutableStateOf(true)
        var confirmed = 0
        var skipped = 0
        compose.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = style)) {
                ApkCloneImportScreen(
                    state = ApkCloneImportState(total = 1, target = CloneTarget(7, 107L),
                        pendingPackageName = if (pending) "fixture.duplicate" else null),
                    onConfirmNewUser = { confirmed++; pending = false },
                    onSkipDuplicate = { skipped++; pending = false },
                    onClose = {}
                )
            }
        }
        UiStyle.entries.forEachIndexed { index, nextStyle ->
            compose.runOnIdle { style = nextStyle; pending = true }
            val message = context.getString(R.string.apk_clone_import_duplicate_message, "fixture.duplicate",
                context.getString(R.string.user_prefix, 7))
            compose.onNodeWithText(message).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
            compose.runOnIdle { assertEquals(index + 1, skipped); assertEquals(index, confirmed); pending = true }
            compose.onNodeWithText(context.getString(R.string.clone_create)).performClick()
            compose.runOnIdle { assertEquals(index + 1, confirmed); assertEquals(index + 1, skipped) }
        }
    }
}
