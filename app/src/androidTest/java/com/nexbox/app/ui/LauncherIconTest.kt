package com.nexbox.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Resource-only branding regressions; no activity, Compose fixture, or sandbox calls. */
@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun manifestAndBothLauncherVariantsUseTheSameAdaptiveBrandLayers() {
        val manifestIcon = context.applicationInfo.icon
        assertEquals("The application icon must resolve from mipmap", "mipmap",
            context.resources.getResourceTypeName(manifestIcon))
        // Some launchers/configurations select roundIcon as ApplicationInfo.icon.
        assertTrue("The manifest must select a current launcher icon",
            manifestIcon == R.mipmap.ic_launcher || manifestIcon == R.mipmap.ic_launcher_round)

        SIZES.forEach { size ->
            val normal = adaptiveIcon(R.mipmap.ic_launcher)
            val round = adaptiveIcon(R.mipmap.ic_launcher_round)
            assertArrayEquals("Normal and round launcher artwork must agree at ${size}px",
                render(normal, size).pixels, render(round, size).pixels)

            val foreground = render(drawable(R.drawable.ic_launcher_foreground), size)
            val background = render(drawable(R.drawable.ic_launcher_background), size)
            listOf("normal" to normal, "round" to round).forEach { (name, icon) ->
                assertArrayEquals("$name launcher must use the current foreground at ${size}px",
                    foreground.pixels, render(icon.foreground, size).pixels)
                assertArrayEquals("$name launcher must use the current background at ${size}px",
                    background.pixels, render(icon.background, size).pixels)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val monochrome = icon.monochrome
                    assertNotNull("$name launcher must expose an Android 13+ themed icon", monochrome)
                    assertSameSilhouette("$name themed icon must retain the full silhouette at ${size}px",
                        foreground.alpha(), render(requireNotNull(monochrome), size).alpha())
                }
            }
        }
        exportPreviewIfRequested()
    }

    @Test
    fun foregroundAndMonochromeHaveTheSameTransparentSilhouette() {
        SIZES.forEach { size ->
            val foreground = render(drawable(R.drawable.ic_launcher_foreground), size)
            val monochrome = render(drawable(R.drawable.ic_launcher_monochrome), size)
            assertSameSilhouette("Color and themed layers must have identical alpha at ${size}px",
                foreground.alpha(), monochrome.alpha())
            listOf(0, size - 1, size * (size - 1), size * size - 1).forEach { corner ->
                assertEquals("The foreground must not bake in an icon backdrop at ${size}px",
                    0, Color.alpha(foreground.pixels[corner]))
            }
        }
    }

    @Test
    fun lynxRetainsASubstantialConnectedMaskAndTransparentEyes() {
        SIZES.forEach { size ->
            val foreground = render(drawable(R.drawable.ic_launcher_foreground), size)
            val components = foreground.solidComponents()
            assertEquals("The lynx mask must remain one connected silhouette at ${size}px",
                1, components.size)
            components.forEachIndexed { index, component ->
                assertTrue("Shape $index must retain substantial area at ${size}px, was ${component.area}px",
                    component.area >= size * size * MIN_COMPONENT_AREA_FRACTION)
            }

            // Sample inside each eye, allowing antialiasing at launcher size.
            listOf(45.0, 64.0).forEach { eyeX ->
                val x = (eyeX * size / VIEWPORT_SIZE).toInt()
                val y = (58.5 * size / VIEWPORT_SIZE).toInt()
                assertTrue("Eye cutouts must remain transparent at ${size}px",
                    Color.alpha(foreground.pixels[y * size + x]) < SOLID_ALPHA)
            }
        }
    }

    @Test
    fun foregroundStaysInsideTheAdaptiveIconSafeCircle() {
        SIZES.forEach { size ->
            val foreground = render(drawable(R.drawable.ic_launcher_foreground), size)
            val scale = VIEWPORT_SIZE / size
            foreground.pixels.forEachIndexed { index, pixel ->
                // Ignore subpixel antialias fringes; sample pixel centers in the 108-unit viewport.
                if (Color.alpha(pixel) >= SOLID_ALPHA) {
                    val x = (index % size + 0.5) * scale - VIEWPORT_SIZE / 2
                    val y = (index / size + 0.5) * scale - VIEWPORT_SIZE / 2
                    assertTrue("Foreground escapes the 33-unit safe circle at ${size}px: ($x, $y)",
                        x * x + y * y <= SAFE_RADIUS * SAFE_RADIUS)
                }
            }
        }
    }

    @Test
    fun backgroundIsSolidOpaqueVermilion() {
        val expected = Color.rgb(0xBB, 0x3E, 0x18)
        SIZES.forEach { size ->
            val background = render(drawable(R.drawable.ic_launcher_background), size)
            assertTrue("The background must be uniformly opaque #BB3E18 at ${size}px",
                background.pixels.all { it == expected })
        }
    }

    private fun drawable(resourceId: Int): Drawable = requireNotNull(context.getDrawable(resourceId)).mutate()

    private fun assertSameSilhouette(message: String, expected: IntArray, actual: IntArray) {
        assertEquals(message, expected.size, actual.size)
        expected.indices.forEach { index ->
            // Skia's gradient shader and solid fill round antialias coverage differently
            // by 1/255 at some boundary pixels. The source paths are identical; permit
            // only that quantization, not shifted geometry or a missing component.
            assertTrue("$message: alpha at $index is ${actual[index]}, expected ${expected[index]}",
                abs(expected[index] - actual[index]) <= 1)
        }
    }

    private fun adaptiveIcon(resourceId: Int): AdaptiveIconDrawable {
        val icon = drawable(resourceId)
        assertTrue("${context.resources.getResourceName(resourceId)} must be an adaptive icon",
            icon is AdaptiveIconDrawable)
        return icon as AdaptiveIconDrawable
    }

    private fun render(drawable: Drawable, size: Int): Raster {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            // AdaptiveIconDrawable expands its child bounds. Isolate vector caches so
            // a preceding adaptive render cannot leave a rescaled cached bitmap here.
            val isolated = drawable.constantState?.newDrawable(context.resources)?.mutate() ?: drawable
            isolated.setBounds(0, 0, size, size)
            isolated.draw(Canvas(bitmap))
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            return Raster(size, pixels)
        } finally {
            bitmap.recycle()
        }
    }

    private fun exportPreviewIfRequested() {
        if (InstrumentationRegistry.getArguments().getString("exportIconPreview") != "true") return
        val directory = File(context.cacheDir, "branding-preview").apply { mkdirs() }
        listOf(
            Triple("normal-512.png", R.mipmap.ic_launcher, 512),
            Triple("foreground-432.png", R.drawable.ic_launcher_foreground, 432),
            Triple("monochrome-432.png", R.drawable.ic_launcher_monochrome, 432),
            Triple("foreground-48.png", R.drawable.ic_launcher_foreground, 48)
        ).forEach { (name, resourceId, size) ->
            val raster = render(drawable(resourceId), size)
            val bitmap = Bitmap.createBitmap(raster.pixels, size, size, Bitmap.Config.ARGB_8888)
            try {
                File(directory, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private data class Component(val area: Int, val centerX: Double, val centerY: Double)

    private data class Raster(val size: Int, val pixels: IntArray) {
        fun alpha() = IntArray(pixels.size) { Color.alpha(pixels[it]) }

        fun solidComponents(): List<Component> {
            val visited = BooleanArray(pixels.size)
            val queue = IntArray(pixels.size)
            val components = mutableListOf<Component>()
            pixels.indices.forEach { start ->
                if (visited[start] || Color.alpha(pixels[start]) < SOLID_ALPHA) return@forEach
                var head = 0
                var tail = 0
                var sumX = 0L
                var sumY = 0L
                visited[start] = true
                queue[tail++] = start
                while (head < tail) {
                    val index = queue[head++]
                    val x = index % size
                    val y = index / size
                    sumX += x
                    sumY += y
                    // Eight-neighbor connectivity treats diagonal touching as joined, too.
                    for (neighborY in maxOf(0, y - 1)..minOf(size - 1, y + 1)) {
                        for (neighborX in maxOf(0, x - 1)..minOf(size - 1, x + 1)) {
                            val neighbor = neighborY * size + neighborX
                            if (!visited[neighbor] && Color.alpha(pixels[neighbor]) >= SOLID_ALPHA) {
                                visited[neighbor] = true
                                queue[tail++] = neighbor
                            }
                        }
                    }
                }
                components += Component(tail, sumX.toDouble() / tail, sumY.toDouble() / tail)
            }
            return components
        }

    }

    private companion object {
        val SIZES = intArrayOf(48, 432)
        const val VIEWPORT_SIZE = 108.0
        const val SAFE_RADIUS = 33.0
        const val SOLID_ALPHA = 128
        const val MIN_COMPONENT_AREA_FRACTION = 0.08
    }
}
