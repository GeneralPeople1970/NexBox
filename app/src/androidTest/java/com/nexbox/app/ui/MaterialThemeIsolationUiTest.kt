package com.nexbox.app.ui

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.MiuixTypography
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import com.nexbox.app.ui.theme.Typography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.utils.MiuixIndication

/** Catches theme-local leaks which ordinary button and palette tests cannot detect. */
@RunWith(AndroidJUnit4::class)
class MaterialThemeIsolationUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val composeRule = createComposeRule()

    @Test
    fun materialKeepsItsRippleAndTypeWhileMiuixKeepsItsOwnFeedbackWithoutRemountingContent() {
        val appearance = mutableStateOf(AppearanceSettings())
        var nativeRipple: Indication? = null
        var activeIndication: Indication? = null
        var activeTypography: androidx.compose.material3.Typography? = null
        var contentIdentity: Any? = null
        composeRule.setContent {
            Column {
                MaterialTheme {
                    val indication = LocalIndication.current
                    SideEffect { nativeRipple = indication }
                }
                NexBoxTheme(appearance = appearance.value, darkTheme = appearance.value.themeMode == ThemeMode.DARK) {
                    val identity = remember { Any() }
                    val indication = LocalIndication.current
                    val typography = MaterialTheme.typography
                    SideEffect {
                        activeIndication = indication
                        activeTypography = typography
                        contentIdentity = identity
                    }
                    Text("Theme isolation")
                }
            }
        }
        val originalIdentity = composeRule.runOnIdle { contentIdentity }
        // Switch both ways, including a dark-to-light return to Material.
        listOf(UiStyle.MATERIAL3, UiStyle.MIUIX, UiStyle.MATERIAL3).forEach { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                listOf(false, true).forEach { glass ->
                    composeRule.runOnIdle { appearance.value = AppearanceSettings(style, mode, glass) }
                    composeRule.runOnIdle {
                        assertSame("theme changes must not recreate the page", originalIdentity, contentIdentity)
                        if (style == UiStyle.MATERIAL3) {
                            assertSame("Miuix must not override Foundation clickable/combinedClickable", nativeRipple, activeIndication)
                            assertEquals(Typography, activeTypography)
                            assertEquals(22.sp, activeTypography!!.titleLarge.fontSize)
                        } else {
                            assertTrue(activeIndication is MiuixIndication)
                            assertEquals(MiuixTypography, activeTypography)
                        }
                    }
                }
            }
        }
    }
}
