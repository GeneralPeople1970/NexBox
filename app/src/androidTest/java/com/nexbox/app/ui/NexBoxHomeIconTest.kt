package com.nexbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.ui.components.rememberNexBoxHomeIcon
import java.security.MessageDigest
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/** Brand-only fixtures; no host activity, repositories, or sandbox state are needed. */
@RunWith(AndroidJUnit4::class)
class NexBoxHomeIconTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeIconReusesSharedLynxPathWithoutChangingItsEyeCutouts() {
        lateinit var source: ImageVector
        lateinit var home: ImageVector
        composeRule.setContent {
            val sharedIcon = ImageVector.vectorResource(R.drawable.ic_launcher_monochrome)
            val homeIcon = rememberNexBoxHomeIcon()
            SideEffect {
                source = sharedIcon
                home = homeIcon
            }
        }
        composeRule.runOnIdle {
            assertEquals(24.dp, home.defaultWidth)
            assertEquals(24.dp, home.defaultHeight)
            assertFalse("The brand must not mirror with the reading direction", home.autoMirror)
            assertEquals(1, home.root.size)
            val crop = home.root[0] as VectorGroup
            val originalPaths = source.root.toList().map { it as VectorPath }
            val navigationPaths = crop.toList().map { it as VectorPath }
            assertEquals(1, originalPaths.size)
            assertEquals(androidx.compose.ui.graphics.PathFillType.EvenOdd, originalPaths.single().pathFillType)
            assertEquals(originalPaths.size, navigationPaths.size)
            originalPaths.zip(navigationPaths).forEach { (original, navigation) ->
                assertEquals(original.pathData, navigation.pathData)
                assertEquals(original.pathFillType, navigation.pathFillType)
                assertEquals(original.fill, navigation.fill)
                assertEquals(original.fillAlpha, navigation.fillAlpha, 0f)
            }
            assertEquals(Color.Unspecified, home.tintColor)
        }
    }

    @Test
    fun twentyFourPixelIconKeepsTheLynxBodyVisibleAndPadded() {
        composeRule.setContent {
            // Deliberately verify the small 24 px raster even on a high-density emulator.
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Icon(
                    imageVector = rememberNexBoxHomeIcon(),
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(24.dp).background(Color.White).testTag("home-brand")
                )
            }
        }
        val raster = composeRule.onNodeWithTag("home-brand").captureToImage().toPixelMap()
        assertEquals(24, raster.width)
        assertEquals(24, raster.height)
        val solid = BooleanArray(raster.width * raster.height) { index ->
            raster[index % raster.width, index / raster.width].red < 0.5f
        }
        val indices = solid.indices.filter { solid[it] }
        assertTrue("The monochrome mark must remain visible", indices.isNotEmpty())
        val minX = indices.minOf { it % raster.width }
        val maxX = indices.maxOf { it % raster.width }
        val minY = indices.minOf { it / raster.width }
        val maxY = indices.maxOf { it / raster.width }
        assertTrue("The optical crop must keep padding around the mask",
            minX >= 2 && minY >= 2 && maxX <= 21 && maxY <= 21)
        // Sharp ear and cheek tips may cover less than half a pixel at this size.
        assertTrue("The lynx must occupy the intended navigation size",
            maxX - minX + 1 in 16..20 && maxY - minY + 1 in 17..20)

        val visited = BooleanArray(solid.size)
        val components = mutableListOf<Int>()
        solid.indices.forEach { start ->
            if (!solid[start] || visited[start]) return@forEach
            val queue = ArrayDeque<Int>()
            queue.add(start)
            visited[start] = true
            var area = 0
            while (queue.isNotEmpty()) {
                val index = queue.removeFirst()
                area++
                val x = index % raster.width
                val y = index / raster.width
                listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1).forEach { (nx, ny) ->
                    if (nx in 0 until raster.width && ny in 0 until raster.height) {
                        val next = ny * raster.width + nx
                        if (solid[next] && !visited[next]) {
                            visited[next] = true
                            queue.add(next)
                        }
                    }
                }
            }
            components.add(area)
        }
        assertEquals("The mask must retain one substantial body", 1, components.count { it >= 4 })
        assertTrue("The lynx must not collapse into thin details", components.max() >= 100)
    }

    @Test
    fun sourceGeometryChangesRequireRecalibratingTheNavigationCrop() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val paths = mutableListOf<String>()
        context.resources.getXml(R.drawable.ic_launcher_monochrome).use { parser ->
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "path") {
                    paths += requireNotNull(parser.getAttributeValue(ANDROID_NAMESPACE, "pathData"))
                        .replace(Regex("\\s"), "")
                }
                parser.next()
            }
        }
        val signature = MessageDigest.getInstance("SHA-256")
            .digest(paths.joinToString("|").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(
            "Brand paths changed: remeasure the 20 dp crop in NexBoxIcons.kt before updating this signature",
            CALIBRATED_PATH_SIGNATURE,
            signature
        )
    }

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
        const val CALIBRATED_PATH_SIGNATURE =
            "036f59fbf0edbbd6deec059a340602f636cfdffc47197896ff22671690f5aac9"
    }
}
