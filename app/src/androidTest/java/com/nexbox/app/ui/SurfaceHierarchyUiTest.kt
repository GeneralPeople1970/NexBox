package com.nexbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxGlassRoot
import com.nexbox.app.ui.components.NexBoxNavRow
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.LocalContentColor as MiuixLocalContentColor

/** Host-only paint/role regressions; samples are relative to tagged fixture nodes, not the screen. */
@RunWith(AndroidJUnit4::class)
class SurfaceHierarchyUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun defaultPageAndCardSurfacesKeepTheirSkinRolesAndFullStrengthBodyColor() {
        val appearance = mutableStateOf(AppearanceSettings())
        val probe = SurfaceHierarchyProbe()
        composeRule.setContent { SurfaceFixture(appearance.value, probe) }

        appearances().forEach { requested ->
            composeRule.runOnIdle { appearance.value = requested }
            val colors = composeRule.runOnIdle { probe.colors }
            val context = "${requested.uiStyle} / ${requested.themeMode}"
            val expectedCard = if (requested.uiStyle == UiStyle.MIUIX) {
                val dark = requested.themeMode == ThemeMode.DARK
                val lockedPage = if (dark) Color.Black else Color(0xFFF7F7F7)
                val lockedCard = if (dark) Color(0xFF242424) else Color.White
                assertEquals("$context locked Miuix page palette", lockedPage, colors.miuixSurface)
                assertEquals("$context page uses Miuix surface, not its card-like background", colors.miuixSurface, colors.background)
                assertEquals("$context locked Miuix card palette", lockedCard, colors.surfaceContainer)
                assertEquals("$context card role comes from Miuix", colors.miuixContainer, colors.surfaceContainer)
                // Both locked palettes have this ARGB collision. Inferring foreground from
                // the container's color value incorrectly selects the dim summary role.
                assertEquals("$context must exercise the same-ARGB role collision", colors.surfaceVariant.toArgb(), colors.surfaceContainer.toArgb())
                assertEquals("$context Miuix body local must be onSurface", colors.onSurface, colors.miuixBody)
                colors.surfaceContainer
            } else {
                colors.surfaceContainerHigh
            }

            assertEquals("$context Material body local must be onSurface", colors.onSurface, colors.materialBody)
            assertTrue("$context body must not inherit the summary color", colors.materialBody != colors.onSurfaceVariant)
            assertTrue("$context page and card must remain separate paint layers", colors.background != expectedCard)
            assertPatch(PAGE_PAINT, colors.background, context)
            assertPatch(CARD_PAINT, expectedCard, context)
            assertPatch(DEFAULT_ROW, expectedCard, context, xFraction = 0.80f)
        }
    }

    @Test
    fun navigationRowsAreTransparentOverAnExplicitCardContainer() {
        val appearance = mutableStateOf(AppearanceSettings())
        val probe = SurfaceHierarchyProbe()
        composeRule.setContent { SurfaceFixture(appearance.value, probe) }

        appearances().forEach { requested ->
            composeRule.runOnIdle { appearance.value = requested }
            val context = "${requested.uiStyle} / ${requested.themeMode}"
            // A deliberately non-theme container distinguishes genuine transparency from
            // hard-coding either surface or the default card role in Material ListItem.
            assertPatch(CUSTOM_CARD_PAINT, customCardColor, context)
            assertPatch(CUSTOM_ROW, customCardColor, context, xFraction = 0.80f)
        }
    }

    private fun appearances() = UiStyle.entries.flatMap { style ->
        listOf(ThemeMode.LIGHT, ThemeMode.DARK).map { mode -> AppearanceSettings(style, mode) }
    }

    private fun assertPatch(tag: String, expected: Color, context: String, xFraction: Float = 0.50f) {
        val pixels = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            .assertIsDisplayed().captureToImage().toPixelMap()
        assertTrue("$context $tag must have an interior sample area", pixels.width >= 3 && pixels.height >= 3)
        val centerX = (pixels.width * xFraction).toInt().coerceIn(1, pixels.width - 2)
        val centerY = (pixels.height / 2).coerceIn(1, pixels.height - 2)
        // Blank center patches avoid text, icons, corner antialiasing and any divider.
        for (y in centerY - 1..centerY + 1) {
            for (x in centerX - 1..centerX + 1) {
                val actual = pixels[x, y]
                val label = "$context $tag pixel ($x, $y)"
                assertEquals("$label red", expected.red, actual.red, CHANNEL_TOLERANCE)
                assertEquals("$label green", expected.green, actual.green, CHANNEL_TOLERANCE)
                assertEquals("$label blue", expected.blue, actual.blue, CHANNEL_TOLERANCE)
                assertEquals("$label alpha", expected.alpha, actual.alpha, CHANNEL_TOLERANCE)
            }
        }
    }

    @Composable
    private fun SurfaceFixture(appearance: AppearanceSettings, probe: SurfaceHierarchyProbe) {
        NexBoxTheme(appearance = appearance, darkTheme = appearance.themeMode == ThemeMode.DARK) {
            NexBoxGlassRoot(enabled = false) {
                Scaffold { padding ->
                    Column(
                        Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // These boxes draw nothing: screenshot pixels must come from their
                        // actual enclosing Scaffold/Card, not from a test-painted surface.
                        BlankPaintProbe(PAGE_PAINT)
                        NexBoxCard {
                            CaptureBodyRoles(probe)
                            BlankPaintProbe(CARD_PAINT)
                            Text("Card body", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            NavigationRowProbe(DEFAULT_ROW)
                        }
                        NexBoxCard(containerColor = customCardColor) {
                            BlankPaintProbe(CUSTOM_CARD_PAINT)
                            NavigationRowProbe(CUSTOM_ROW)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun BlankPaintProbe(tag: String) {
        Box(Modifier.fillMaxWidth().height(32.dp).testTag(tag))
    }

    @Composable
    private fun NavigationRowProbe(tag: String) {
        Box(Modifier.fillMaxWidth().testTag(tag)) {
            NexBoxNavRow(
                icon = Icons.Filled.Home,
                title = "Row",
                trailing = { Spacer(Modifier.width(1.dp)) },
                showDivider = false
            )
        }
    }

    @Composable
    private fun CaptureBodyRoles(probe: SurfaceHierarchyProbe) {
        val scheme = MaterialTheme.colorScheme
        val miuix = MiuixTheme.colorScheme
        val snapshot = SurfaceRoleSnapshot(
            background = scheme.background,
            surfaceContainer = scheme.surfaceContainer,
            surfaceContainerHigh = scheme.surfaceContainerHigh,
            surfaceVariant = scheme.surfaceVariant,
            onSurface = scheme.onSurface,
            onSurfaceVariant = scheme.onSurfaceVariant,
            miuixSurface = miuix.surface,
            miuixContainer = miuix.surfaceContainer,
            materialBody = LocalContentColor.current,
            miuixBody = MiuixLocalContentColor.current
        )
        SideEffect { probe.colors = snapshot }
    }

    private companion object {
        const val PAGE_PAINT = "surface-fixture-page-paint"
        const val CARD_PAINT = "surface-fixture-card-paint"
        const val DEFAULT_ROW = "surface-fixture-default-row"
        const val CUSTOM_CARD_PAINT = "surface-fixture-custom-card-paint"
        const val CUSTOM_ROW = "surface-fixture-custom-row"
        const val CHANNEL_TOLERANCE = 2f / 255f
        val customCardColor = Color(0xFF6B4D8D)
    }
}

private class SurfaceHierarchyProbe {
    lateinit var colors: SurfaceRoleSnapshot
}

private data class SurfaceRoleSnapshot(
    val background: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceVariant: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val miuixSurface: Color,
    val miuixContainer: Color,
    val materialBody: Color,
    val miuixBody: Color
)
