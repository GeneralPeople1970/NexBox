package com.nexbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults as MaterialButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.Button
import com.nexbox.app.ui.components.FilledTonalButton
import com.nexbox.app.ui.components.LocalGlassAllowed
import com.nexbox.app.ui.components.LocalNexBoxBackdrop
import com.nexbox.app.ui.components.NexBoxGlassRoot
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Switch
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.isNexBoxGlassActive
import com.nexbox.app.ui.theme.LocalAppearance
import com.nexbox.app.ui.theme.LocalNexBoxDarkTheme
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.theme.LocalContentColor as MiuixLocalContentColor

/** Host-only regression fixtures. No sandbox users, repositories, or BlackBox services are needed. */
@RunWith(AndroidJUnit4::class)
class AppearanceUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun everyStyleColorAndGlassCombinationRemainsInteractive() {
        val appearance = mutableStateOf(AppearanceSettings())
        val probe = AppearanceProbe()
        composeRule.setContent { AppearanceFixture(appearance.value, probe) }
        var expectedClicks = 0

        UiStyle.entries.forEach { style ->
            var lightSurfaceLuminance = 0f
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                listOf(false, true).forEach { glass ->
                    val requested = AppearanceSettings(style, mode, glass)
                    composeRule.runOnIdle { appearance.value = requested }

                    composeRule.onNodeWithTag(SWITCH).performScrollTo().assertIsOff().performClick().assertIsOn()
                    composeRule.onNodeWithTag(SWITCH).performClick().assertIsOff()
                    composeRule.onNodeWithTag(BUTTON).performScrollTo().performClick()
                    expectedClicks++
                    val text = "${style.storedValue}-${mode.storedValue}-$glass"
                    inputNode().performScrollTo().performTextReplacement(text)
                    inputNode().performImeAction()

                    composeRule.runOnIdle {
                        val snapshot = probe.snapshot
                        assertEquals(requested, snapshot.appearance)
                        assertEquals(mode == ThemeMode.DARK, snapshot.darkTheme)
                        assertEquals(glass, snapshot.glassActive)
                        assertEquals(glass, snapshot.sourceAvailable)
                        assertEquals(expectedClicks, snapshot.clicks)
                        assertEquals(text, snapshot.input)
                        if (mode == ThemeMode.LIGHT) lightSurfaceLuminance = snapshot.surfaceLuminance
                        else assertTrue(snapshot.surfaceLuminance < lightSurfaceLuminance)
                    }
                }
            }
        }
    }

    @Test
    fun bodyAndButtonContentColorsMatchTheirRolesAndTonalTextHasSufficientContrast() {
        val appearance = mutableStateOf(AppearanceSettings())
        val probe = AppearanceProbe()
        composeRule.setContent { AppearanceFixture(appearance.value, probe) }

        UiStyle.entries.forEach { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                composeRule.runOnIdle { appearance.value = AppearanceSettings(style, mode) }
                composeRule.runOnIdle {
                    val context = "$style / $mode"
                    // The body is outside any Card/Surface. This catches black inherited Miuix
                    // text in dark mode, including the default color inherited by its TextField.
                    assertRoleColors("$context body", probe.bodyColors, bridgeMiuix = true)
                    // Material buttons provide only their own local; Miuix adapters must bridge
                    // both locals *inside* the button Surface, not around the button itself.
                    assertRoleColors("$context primary", probe.primaryColors, bridgeMiuix = style == UiStyle.MIUIX)
                    assertRoleColors("$context tonal", probe.tonalColors, bridgeMiuix = style == UiStyle.MIUIX)

                    val foreground = if (style == UiStyle.MIUIX) probe.tonalColors.miuix else probe.tonalColors.material
                    val background = probe.tonalColors.background.compositeOver(probe.bodyColors.background)
                    val contrast = contrastRatio(foreground.compositeOver(background), background)
                    assertTrue("$context tonal text contrast must be >= 4.5:1, was $contrast", contrast >= 4.5)
                }
            }
        }
    }

    @Test
    fun changingAppearancePreservesInputCounterToggleAndScroll() {
        val appearance = mutableStateOf(AppearanceSettings(themeMode = ThemeMode.LIGHT))
        val probe = AppearanceProbe()
        composeRule.setContent { AppearanceFixture(appearance.value, probe) }

        inputNode().performScrollTo().performTextReplacement("Keep this input")
        inputNode().performImeAction()
        repeat(3) { composeRule.onNodeWithTag(BUTTON).performScrollTo().performClick() }
        composeRule.onNodeWithTag(SWITCH).performScrollTo().performClick()
        composeRule.onNodeWithTag("row-25").performScrollTo()
        val savedScroll = composeRule.runOnIdle { probe.snapshot.scrollOffset }
        assertTrue(savedScroll > 0)

        listOf(
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true),
            AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.LIGHT, true),
            AppearanceSettings(UiStyle.MIUIX, ThemeMode.LIGHT, false)
        ).forEach { requested ->
            composeRule.runOnIdle { appearance.value = requested }
            composeRule.runOnIdle {
                assertEquals(requested, probe.snapshot.appearance)
                assertEquals("Keep this input", probe.snapshot.input)
                assertEquals(3, probe.snapshot.clicks)
                assertTrue(probe.snapshot.checked)
                assertEquals(savedScroll, probe.snapshot.scrollOffset)
            }
        }
    }

    @Test
    fun aLocalGlassOptOutKeepsTheSavedGlassAndThemeChoices() {
        val appearance = mutableStateOf(AppearanceSettings(UiStyle.MATERIAL3, ThemeMode.DARK, true))
        val glassAllowed = mutableStateOf(false)
        val probe = AppearanceProbe()
        composeRule.setContent { AppearanceFixture(appearance.value, probe, glassAllowed.value) }

        UiStyle.entries.forEach { style ->
            composeRule.runOnIdle { appearance.value = appearance.value.copy(uiStyle = style) }
            composeRule.runOnIdle {
                assertFalse(probe.snapshot.glassActive)
                assertFalse(probe.snapshot.sourceAvailable)
                assertTrue(probe.snapshot.appearance.liquidGlassEnabled)
                assertEquals(ThemeMode.DARK, probe.snapshot.appearance.themeMode)
                assertTrue(probe.snapshot.darkTheme)
            }
        }
        composeRule.runOnIdle { glassAllowed.value = true }
        composeRule.runOnIdle {
            assertTrue(probe.snapshot.glassActive)
            assertTrue(probe.snapshot.sourceAvailable)
        }
        composeRule.runOnIdle { glassAllowed.value = false }
        composeRule.runOnIdle {
            assertFalse(probe.snapshot.glassActive)
            assertFalse(probe.snapshot.sourceAvailable)
            assertEquals(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true), appearance.value)
        }
    }

    @Test
    fun savedPageStateRestoresInsideEitherThemeProvider() {
        val appearance = mutableStateOf(AppearanceSettings(UiStyle.MIUIX, ThemeMode.DARK, true))
        val probe = AppearanceProbe()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { AppearanceFixture(appearance.value, probe) }
        inputNode().performScrollTo().performTextReplacement("Restore me")
        inputNode().performImeAction()
        composeRule.onNodeWithTag(BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(SWITCH).performScrollTo().performClick()
        composeRule.onNodeWithTag("row-20").performScrollTo()
        val savedScroll = composeRule.runOnIdle { probe.snapshot.scrollOffset }

        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            assertEquals("Restore me", probe.snapshot.input)
            assertEquals(1, probe.snapshot.clicks)
            assertTrue(probe.snapshot.checked)
            assertEquals(savedScroll, probe.snapshot.scrollOffset)
        }

        composeRule.runOnIdle { appearance.value = appearance.value.copy(uiStyle = UiStyle.MATERIAL3) }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            assertEquals(UiStyle.MATERIAL3, probe.snapshot.appearance.uiStyle)
            assertEquals("Restore me", probe.snapshot.input)
            assertEquals(1, probe.snapshot.clicks)
            assertTrue(probe.snapshot.checked)
            assertEquals(savedScroll, probe.snapshot.scrollOffset)
        }
    }

    // Miuix's adapter puts the tag on a containing Column; Material puts it on the field itself.
    // Target the editable semantics node rather than depending on either implementation's tree.
    private fun inputNode() = composeRule.onNode(
        hasSetTextAction() and (hasTestTag(INPUT) or hasAnyAncestor(hasTestTag(INPUT)))
    )

    private companion object {
        const val SWITCH = "fixture-switch"
        const val BUTTON = "fixture-button"
        const val INPUT = "fixture-input"
    }

    @Composable
    private fun AppearanceFixture(
        appearance: AppearanceSettings,
        probe: AppearanceProbe,
        glassAllowed: Boolean = true
    ) {
        NexBoxTheme(darkTheme = appearance.themeMode == ThemeMode.DARK, appearance = appearance) {
            NexBoxGlassRoot(enabled = appearance.liquidGlassEnabled) {
                CompositionLocalProvider(LocalGlassAllowed provides glassAllowed) {
                    Scaffold(topBar = { NexBoxTopAppBar(title = "Appearance fixture") }) { padding ->
                        // State intentionally lives under the theme/glass/scaffold providers so a
                        // destructive branch switch in any of them will be caught by these tests.
                        var input by rememberSaveable { mutableStateOf("") }
                        var clicks by rememberSaveable { mutableIntStateOf(0) }
                        var checked by rememberSaveable { mutableStateOf(false) }
                        val scroll = rememberScrollState()
                        val focusManager = LocalFocusManager.current
                        val keyboard = LocalSoftwareKeyboardController.current
                        val snapshot = AppearanceSnapshot(
                            appearance = LocalAppearance.current,
                            darkTheme = LocalNexBoxDarkTheme.current,
                            glassActive = isNexBoxGlassActive(),
                            sourceAvailable = LocalNexBoxBackdrop.current != null,
                            surfaceLuminance = MaterialTheme.colorScheme.surface.luminance(),
                            input = input,
                            clicks = clicks,
                            checked = checked,
                            scrollOffset = scroll.value
                        )
                        SideEffect { probe.snapshot = snapshot }
                        CaptureContentColors(
                            expected = MaterialTheme.colorScheme.onBackground,
                            background = MaterialTheme.colorScheme.background
                        ) { probe.bodyColors = it }
                        Column(
                            Modifier.fillMaxSize().verticalScroll(scroll).padding(padding).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Switch(checked, { checked = it }, Modifier.testTag(SWITCH))
                            Button(onClick = { clicks++ }, modifier = Modifier.testTag(BUTTON)) {
                                CaptureContentColors(
                                    expected = MaterialTheme.colorScheme.onPrimary,
                                    background = MaterialTheme.colorScheme.primary
                                ) { probe.primaryColors = it }
                                Text("Count $clicks")
                            }
                            FilledTonalButton(onClick = {}) {
                                CaptureContentColors(
                                    expected = MaterialTheme.colorScheme.onSecondaryContainer,
                                    // Use the active component's actual default background. In
                                    // Miuix 0.8.6 this is secondaryVariant, not secondaryContainer.
                                    background = if (appearance.uiStyle == UiStyle.MIUIX) {
                                        MiuixButtonDefaults.buttonColors().color
                                    } else MaterialButtonDefaults.filledTonalButtonColors().containerColor
                                ) { probe.tonalColors = it }
                                Text("Tonal action")
                            }
                            OutlinedTextField(
                                value = input,
                                onValueChange = { input = it },
                                modifier = Modifier.fillMaxWidth().testTag(INPUT),
                                label = { Text("Test input") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                })
                            )
                            repeat(40) { row ->
                                Text("Row $row", Modifier.fillMaxWidth().height(40.dp).testTag("row-$row"))
                            }
                        }
                    }
                }
            }
        }
    }
}

private class AppearanceProbe {
    lateinit var snapshot: AppearanceSnapshot
    lateinit var bodyColors: ContentColorSnapshot
    lateinit var primaryColors: ContentColorSnapshot
    lateinit var tonalColors: ContentColorSnapshot
}

@Composable
private fun CaptureContentColors(
    expected: Color,
    background: Color,
    capture: (ContentColorSnapshot) -> Unit
) {
    val colors = ContentColorSnapshot(
        material = LocalContentColor.current,
        miuix = MiuixLocalContentColor.current,
        expected = expected,
        background = background
    )
    SideEffect { capture(colors) }
}

private fun assertRoleColors(label: String, colors: ContentColorSnapshot, bridgeMiuix: Boolean) {
    assertEquals("$label Material content color", colors.expected, colors.material)
    if (bridgeMiuix) {
        assertEquals("$label Miuix content color", colors.expected, colors.miuix)
        assertEquals("$label content-color locals must agree", colors.material, colors.miuix)
    }
}

private fun contrastRatio(foreground: Color, background: Color): Double {
    val foregroundLuminance = foreground.luminance().toDouble()
    val backgroundLuminance = background.luminance().toDouble()
    return (maxOf(foregroundLuminance, backgroundLuminance) + 0.05) /
        (minOf(foregroundLuminance, backgroundLuminance) + 0.05)
}

private data class ContentColorSnapshot(
    val material: Color,
    val miuix: Color,
    val expected: Color,
    val background: Color
)

private data class AppearanceSnapshot(
    val appearance: AppearanceSettings,
    val darkTheme: Boolean,
    val glassActive: Boolean,
    val sourceAvailable: Boolean,
    val surfaceLuminance: Float,
    val input: String,
    val clicks: Int,
    val checked: Boolean,
    val scrollOffset: Int
)
