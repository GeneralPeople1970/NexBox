package com.nexbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.LocalSettingsLayout
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.theme.NexBoxTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pure Compose fixtures: no host navigation, repositories, or persistent preference writes. */
@RunWith(AndroidJUnit4::class)
class SettingsCardUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsScopeChangesOnlyMiuixCornersAndLeavesMaterialAtItsNativeTwelveDp() {
        val appearance = mutableStateOf(AppearanceSettings(themeMode = ThemeMode.LIGHT))
        val settingsLayout = mutableStateOf(false)
        composeRule.setContent { CardFixture(appearance.value, settingsLayout.value) }

        UiStyle.entries.forEach { style ->
            composeRule.runOnIdle {
                appearance.value = AppearanceSettings(uiStyle = style, themeMode = ThemeMode.LIGHT)
                settingsLayout.value = false
            }
            val ordinaryRadius = if (style == UiStyle.MATERIAL3) 12f else ORDINARY_RADIUS_DP
            val settingsRadius = if (style == UiStyle.MATERIAL3) 12f else SETTINGS_RADIUS_DP
            val ordinary = captureFixture()
            assertRoundedClip(ordinary, ordinaryRadius, "$style ordinary")
            assertRadiusWitness(ordinary, CARD_PAINT, "$style ordinary")

            composeRule.runOnIdle { settingsLayout.value = true }
            val settings = captureFixture()
            assertRoundedClip(settings, settingsRadius, "$style settings")
            assertRadiusWitness(settings, if (style == UiStyle.MATERIAL3) CARD_PAINT else BACKGROUND_PAINT, "$style settings")

            // Keep the same composition alive: Miuix returns to 16 dp; Material stays 12 dp.
            composeRule.runOnIdle { settingsLayout.value = false }
            val restored = captureFixture()
            assertRoundedClip(restored, ordinaryRadius, "$style restored ordinary")
            assertRadiusWitness(restored, CARD_PAINT, "$style restored ordinary")
        }
    }

    @Composable
    private fun CardFixture(appearance: AppearanceSettings, settingsLayout: Boolean) {
        // Fixed density makes the 4 dp radius difference several physical pixels,
        // independent of the emulator density or user font size.
        CompositionLocalProvider(LocalDensity provides Density(FIXTURE_DENSITY)) {
            NexBoxTheme(appearance = appearance, darkTheme = false) {
                Box(
                    Modifier.size(FIXTURE_WIDTH_DP.dp, FIXTURE_HEIGHT_DP.dp)
                        .background(BACKGROUND_PAINT)
                        .testTag(FIXTURE_TAG)
                ) {
                    Box(Modifier.fillMaxSize().padding(INSET_DP.dp)) {
                        CompositionLocalProvider(LocalSettingsLayout provides settingsLayout) {
                            NexBoxCard(modifier = Modifier.fillMaxSize(), containerColor = CARD_PAINT) {
                                // Paint the full rectangular child too. Checking just the
                                // card background would miss content leaking past its clip.
                                Box(Modifier.fillMaxSize().background(CARD_PAINT))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun captureFixture(): PixelMap = composeRule.onNodeWithTag(FIXTURE_TAG)
        .assertIsDisplayed().captureToImage().toPixelMap()

    private fun assertRoundedClip(pixels: PixelMap, radiusDp: Float, context: String) {
        assertEquals("$context fixture width", (FIXTURE_WIDTH_DP * FIXTURE_DENSITY).roundToInt(), pixels.width)
        assertEquals("$context fixture height", (FIXTURE_HEIGHT_DP * FIXTURE_DENSITY).roundToInt(), pixels.height)
        assertPixel(pixels, 0, 0, BACKGROUND_PAINT, context)
        assertPixel(pixels, pixels.width / 2, pixels.height / 2, CARD_PAINT, context)

        val radius = radiusDp * FIXTURE_DENSITY
        val cornerSize = (SETTINGS_RADIUS_DP * FIXTURE_DENSITY).roundToInt()
        for (dy in 0 until cornerSize) {
            for (dx in 0 until cornerSize) {
                val x = dx + 0.5f
                val y = dy + 0.5f
                val signedDistance = if (x < radius && y < radius) {
                    radius - sqrt((radius - x) * (radius - x) + (radius - y) * (radius - y))
                } else Float.POSITIVE_INFINITY
                // Ignore the antialiased contour instead of comparing golden images.
                // All remaining samples are unambiguously card paint or page paint.
                if (abs(signedDistance) <= ANTIALIAS_MARGIN_PX) continue
                val expected = if (signedDistance > 0f) CARD_PAINT else BACKGROUND_PAINT
                cornerCoordinates(pixels, dx, dy).forEach { (px, py) ->
                    assertPixel(pixels, px, py, expected, "$context radius=$radiusDp dp")
                }
            }
        }
    }

    private fun assertRadiusWitness(pixels: PixelMap, expected: Color, context: String) {
        // On the corner diagonal, 16 dp starts painting at 4.69 dp, 20 dp at 5.86 dp.
        // At 2x density this sample center is 5.25 dp: safely inside one and outside
        // the other. It must visibly change when only LocalSettingsLayout changes.
        val offset = (5.25f * FIXTURE_DENSITY).toInt()
        cornerCoordinates(pixels, offset, offset).forEach { (x, y) ->
            assertPixel(pixels, x, y, expected, "$context 16/20 dp distinguishing pixel")
        }
    }

    private fun cornerCoordinates(pixels: PixelMap, dx: Int, dy: Int): List<Pair<Int, Int>> {
        val inset = (INSET_DP * FIXTURE_DENSITY).roundToInt()
        val left = inset + dx
        val top = inset + dy
        val right = pixels.width - inset - 1 - dx
        val bottom = pixels.height - inset - 1 - dy
        return listOf(left to top, right to top, left to bottom, right to bottom)
    }

    private fun assertPixel(pixels: PixelMap, x: Int, y: Int, expected: Color, context: String) {
        val actual = pixels[x, y]
        assertTrue(
            "$context pixel ($x, $y): expected $expected, actual $actual",
            abs(expected.red - actual.red) <= CHANNEL_TOLERANCE &&
                abs(expected.green - actual.green) <= CHANNEL_TOLERANCE &&
                abs(expected.blue - actual.blue) <= CHANNEL_TOLERANCE &&
                abs(expected.alpha - actual.alpha) <= CHANNEL_TOLERANCE
        )
    }

    private companion object {
        const val FIXTURE_TAG = "settings-card-clipping-fixture"
        const val FIXTURE_DENSITY = 2f
        const val FIXTURE_WIDTH_DP = 160
        const val FIXTURE_HEIGHT_DP = 120
        const val INSET_DP = 16
        // Independent references lock the visual contract; deriving these from the
        // production shape tokens would let the implementation and test drift together.
        const val ORDINARY_RADIUS_DP = 16f
        const val SETTINGS_RADIUS_DP = 20f
        const val ANTIALIAS_MARGIN_PX = 1.25f
        const val CHANNEL_TOLERANCE = 2f / 255f
        val BACKGROUND_PAINT = Color.Black
        val CARD_PAINT = Color.White
    }
}
