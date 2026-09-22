package com.nexbox.app.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.ThemeMode
import com.nexbox.app.data.UiStyle
import com.nexbox.app.ui.components.Icon
import com.nexbox.app.ui.components.IconButton
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Shared top-bar fixtures only: no installed-app queries, repositories, or sandbox services. */
@RunWith(AndroidJUnit4::class)
class TopAppBarAlignmentUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun searchKeepsBackAndAllThreeActionsAtTheirOriginalHorizontalPositions() {
        val state = TopAppBarFixtureState()
        composeRule.setContent { TopAppBarFixture(state) }

        configurations.forEach { configuration ->
            resetFixture(state, configuration)
            title().assertIsDisplayed()
            editor().assertDoesNotExist()
            val beforeSearch = controlBounds()

            action(0).performTouchInput { click() }
            editor().assertIsDisplayed()
            title().assertDoesNotExist()
            assertSameHorizontalPositions(configuration, "enter search", beforeSearch, controlBounds())

            action(0).performTouchInput { click() }
            editor().assertDoesNotExist()
            title().assertIsDisplayed()
            assertSameHorizontalPositions(configuration, "leave search", beforeSearch, controlBounds())
        }
    }

    @Test
    fun applicationPickerTitleHasNoVisualOverflowAndDoesNotOverlapTheActions() {
        val state = TopAppBarFixtureState()
        composeRule.setContent { TopAppBarFixture(state) }

        configurations.forEach { configuration ->
            resetFixture(state, configuration)
            val context = configuration.toString()
            val layouts = mutableListOf<TextLayoutResult>()
            try {
                val title = title().assertIsDisplayed()
                title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                    assertTrue("$context title must expose its real text layout", getLayout(layouts))
                }
                assertEquals("$context must have one title layout", 1, layouts.size)
                val layout = layouts.single()
                assertEquals(TITLE, layout.layoutInput.text.text)
                // The semantics paragraph can retain the available line width (e.g. 456px)
                // after BasicText tightens its measured width to the actual glyphs (240px).
                // didOverflowWidth compares those container widths, not the painted text.
                // Inspect complete lines and actual glyph bounds instead of that proxy.
                assertFalse("$context title must not overflow vertically", layout.didOverflowHeight)
                assertFalse("$context title must not exceed its line limit", layout.multiParagraph.didExceedMaxLines)
                assertEquals("$context title must occupy one line", 1, layout.lineCount)
                assertFalse("$context title must not be ellipsized", layout.isLineEllipsized(0))
                assertEquals("$context must paint every title character", TITLE.length,
                    layout.getLineEnd(0, visibleEnd = true))

                val titleNode = title.fetchSemanticsNode()
                val titleBounds = titleNode.boundsInRoot
                assertEquals("$context semantics must describe the measured title", titleNode.size, layout.size)
                val paragraphIsRtl = layout.getParagraphDirection(0) == ResolvedTextDirection.Rtl
                val alignmentBias = when (layout.layoutInput.style.textAlign) {
                    TextAlign.Left -> 0f
                    TextAlign.Right -> 1f
                    TextAlign.Center -> 0.5f
                    TextAlign.End -> if (paragraphIsRtl) 0f else 1f
                    else -> if (paragraphIsRtl) 1f else 0f
                }
                // Mirror the paragraph's actual Start/End alignment, not the minimum glyph X:
                // normalizing to a glyph edge would conceal a genuine misplaced paragraph.
                val semanticToDraw = Offset(
                    (layout.size.width - layout.multiParagraph.width) * alignmentBias, 0f
                ) + titleNode.positionInRoot
                TITLE.indices.forEach { index ->
                    val glyph = layout.getBoundingBox(index).translate(semanticToDraw)
                    assertTrue("$context glyph $index must fit the unclipped title: $glyph / $titleBounds",
                        glyph.left >= titleBounds.left - 1f && glyph.right <= titleBounds.right + 1f &&
                            glyph.top >= titleBounds.top - 1f && glyph.bottom <= titleBounds.bottom + 1f)
                }
                // A parent's clip can hide text even when its own text layout reports no overflow.
                assertEquals("$context title must not be horizontally clipped by its parent",
                    titleNode.size.width.toFloat(), titleBounds.width, tolerancePx)
                assertEquals("$context title must not be vertically clipped by its parent",
                    titleNode.size.height.toFloat(), titleBounds.height, tolerancePx)
                val actions = (0 until ACTION_COUNT).map { action(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
                assertTrue(
                    "$context title must not overlap the trailing action region: $titleBounds / $actions",
                    if (configuration.direction == LayoutDirection.Ltr) {
                        titleBounds.right <= actions.minOf { it.left } + tolerancePx
                    } else {
                        titleBounds.left >= actions.maxOf { it.right } - tolerancePx
                    }
                )
            } catch (failure: AssertionError) {
                // Preserve the original assertion and its strict condition. Diagnostics must
                // neither turn an overflow into a pass nor replace it with a screenshot error.
                val diagnostic = runCatching { recordTitleFailure(configuration, layouts) }
                    .getOrElse { "Title diagnostic collection failed: $it" }
                throw AssertionError("${failure.message}\n$diagnostic", failure)
            }
        }
    }

    private val tolerancePx: Float get() = with(composeRule.density) { 1.dp.toPx() }

    private val configurations: List<TopAppBarConfiguration>
        get() = UiStyle.entries.flatMap { style ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { mode ->
                listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).flatMap { direction ->
                    listOf(360.dp, 320.dp).map { width -> TopAppBarConfiguration(style, mode, direction, width) }
                }
            }
        }

    private val backDescription: String
        get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.navigate_back)

    private fun title() = composeRule.onNodeWithText(TITLE, useUnmergedTree = true)
    private fun action(index: Int) = composeRule.onNodeWithTag(actionTag(index))
    private fun actionTag(index: Int) = "top-app-bar-action-$index"
    private fun actionIconTag(index: Int) = "top-app-bar-action-icon-$index"

    private fun editor() = composeRule.onNode(
        hasSetTextAction() and (hasTestTag(SEARCH_INPUT) or hasAnyAncestor(hasTestTag(SEARCH_INPUT))),
        useUnmergedTree = true
    )

    private fun resetFixture(state: TopAppBarFixtureState, configuration: TopAppBarConfiguration) {
        composeRule.runOnIdle {
            state.configuration = configuration
            state.searchActive = false
            state.query = ""
        }
        val fixture = composeRule.onNodeWithTag(APP_BAR).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals("$configuration must exercise the requested fixture width",
            with(composeRule.density) { configuration.width.toPx() }, fixture.width, tolerancePx)
    }

    private fun controlBounds(): List<Rect> {
        val back = composeRule.onNodeWithContentDescription(backDescription)
            .assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot
        val backIcon = composeRule.onNodeWithContentDescription(backDescription, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        return listOf(back, backIcon) + (0 until ACTION_COUNT).flatMap { index ->
            listOf(
                action(index).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot,
                composeRule.onNodeWithTag(actionIconTag(index), useUnmergedTree = true)
                    .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            )
        }
    }

    private fun assertSameHorizontalPositions(
        configuration: TopAppBarConfiguration,
        transition: String,
        before: List<Rect>,
        after: List<Rect>
    ) {
        val names = listOf("back button", "back icon") + (0 until ACTION_COUNT).flatMap {
            listOf("action $it button", "action $it icon")
        }
        assertEquals(names.size, before.size)
        assertEquals(names.size, after.size)
        names.forEachIndexed { index, name ->
            val context = "$configuration $transition $name"
            assertEquals("$context left edge must stay fixed", before[index].left, after[index].left, tolerancePx)
            assertEquals("$context right edge must stay fixed", before[index].right, after[index].right, tolerancePx)
        }
    }

    private fun recordTitleFailure(
        configuration: TopAppBarConfiguration,
        layouts: List<TextLayoutResult>
    ): String {
        val report = buildString {
            appendLine("TopAppBarTitleLayout $configuration")
            appendLine("fixtureTitle=\"$TITLE\" utf16=${TITLE.map { it.code.toString(16).uppercase() }}")
            appendLine("ruleDensity=${composeRule.density.density} ruleFontScale=${composeRule.density.fontScale}")
            appendLine("layoutCount=${layouts.size}")
            layouts.forEachIndexed { index, layout ->
                val input = layout.layoutInput
                appendLine("layout[$index].text=\"${input.text.text}\" length=${input.text.length}")
                appendLine("layout[$index].utf16=${input.text.text.map { it.code.toString(16).uppercase() }}")
                appendLine("layout[$index].size=${layout.size} hasVisualOverflow=${layout.hasVisualOverflow} " +
                    "didOverflowWidth=${layout.didOverflowWidth} didOverflowHeight=${layout.didOverflowHeight}")
                appendLine("layout[$index].constraints=${input.constraints} maxLines=${input.maxLines} " +
                    "softWrap=${input.softWrap} overflow=${input.overflow} lineCount=${layout.lineCount}")
                appendLine("layout[$index].density=${input.density.density} fontScale=${input.density.fontScale} " +
                    "layoutDirection=${input.layoutDirection}")
                appendLine("layout[$index].style=${input.style}")
                appendLine("layout[$index].paragraph width=${layout.multiParagraph.width} " +
                    "height=${layout.multiParagraph.height} didExceedMaxLines=${layout.multiParagraph.didExceedMaxLines}")
                repeat(layout.lineCount) { line ->
                    val bounds = Rect(layout.getLineLeft(line), layout.getLineTop(line),
                        layout.getLineRight(line), layout.getLineBottom(line))
                    appendLine("layout[$index].line[$line] bounds=$bounds baseline=${layout.getLineBaseline(line)} " +
                        "start=${layout.getLineStart(line)} end=${layout.getLineEnd(line)} " +
                        "visibleEnd=${layout.getLineEnd(line, visibleEnd = true)} ellipsized=${layout.isLineEllipsized(line)}")
                }
                input.text.text.forEachIndexed { offset, character ->
                    appendLine("layout[$index].character[$offset] U+${character.code.toString(16).uppercase()} " +
                        "bounds=${layout.getBoundingBox(offset)}")
                }
            }
            fun appendNode(label: String, fetch: () -> SemanticsNode) {
                appendLine(runCatching { "$label ${describeNode(fetch())}" }.getOrElse { "$label unavailable: $it" })
            }
            appendNode("title") { title().fetchSemanticsNode() }
            runCatching {
                generateSequence(title().fetchSemanticsNode().parent) { it.parent }.take(8)
                    .forEachIndexed { index, node -> appendLine("title.semanticParent[$index] ${describeNode(node)}") }
            }.onFailure { appendLine("title semantic parents unavailable: $it") }
            appendNode("fixture") { composeRule.onNodeWithTag(APP_BAR).fetchSemanticsNode() }
            appendNode("root") { composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode() }
            appendNode("backButton") { composeRule.onNodeWithContentDescription(backDescription).fetchSemanticsNode() }
            (0 until ACTION_COUNT).forEach { index ->
                appendNode("action[$index].button") { action(index).fetchSemanticsNode() }
                appendNode("action[$index].icon") {
                    composeRule.onNodeWithTag(actionIconTag(index), useUnmergedTree = true).fetchSemanticsNode()
                }
            }
        }
        val artifacts = StringBuilder()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "top-app-bar-alignment")
        val stem = "${configuration.style}-${configuration.mode}-${configuration.direction}-" +
            "${configuration.width.value.toInt()}dp-${SystemClock.uptimeMillis()}"
        val reportFile = File(directory, "$stem-layout.txt")
        runCatching {
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create ${directory.absolutePath}" }
            listOf(
                "root" to composeRule.onRoot(useUnmergedTree = true),
                "bar" to composeRule.onNodeWithTag(APP_BAR),
                "title" to title()
            ).forEach { (name, node) ->
                val imageFile = File(directory, "$stem-$name.png")
                runCatching {
                    val bitmap = node.captureToImage().asAndroidBitmap()
                    imageFile.outputStream().use { output ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "PNG compression failed" }
                    }
                    artifacts.appendLine("$name image=${imageFile.absolutePath}")
                }.onFailure { artifacts.appendLine("$name screenshot unavailable: $it") }
            }
            artifacts.appendLine("layout report=${reportFile.absolutePath}")
            reportFile.writeText(report + artifacts)
        }.onFailure { artifacts.appendLine("Diagnostic artifacts unavailable: $it") }
        val diagnostic = report + artifacts
        diagnostic.lineSequence().forEach { Log.e(TITLE_DIAGNOSTIC_TAG, it) }
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "\n$diagnostic\n") })
        return diagnostic
    }

    private fun describeNode(node: SemanticsNode): String =
        "id=${node.id} size=${node.size} boundsInRoot=${node.boundsInRoot} boundsInWindow=${node.boundsInWindow}"

    @Composable
    private fun TopAppBarFixture(state: TopAppBarFixtureState) {
        val configuration = state.configuration
        // Use the production theme unchanged, including Miuix's native global typography.
        // Reducing font sizes in the fixture would conceal the narrow-title regression.
        NexBoxTheme(
            darkTheme = configuration.mode == ThemeMode.DARK,
            appearance = AppearanceSettings(configuration.style, configuration.mode)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides configuration.direction) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Box(Modifier.align(Alignment.TopCenter).width(configuration.width).testTag(APP_BAR)) {
                        NexBoxTopAppBar(
                            title = TITLE,
                            onBack = { state.searchActive = false },
                            titleContent = if (state.searchActive) {
                                {
                                    OutlinedTextField(
                                        value = state.query,
                                        onValueChange = { state.query = it },
                                        placeholder = { Text("搜索应用或包名…") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().testTag(SEARCH_INPUT)
                                    )
                                }
                            } else null,
                            actions = {
                                IconButton(
                                    onClick = { state.searchActive = !state.searchActive },
                                    modifier = Modifier.testTag(actionTag(0))
                                ) {
                                    Icon(
                                        imageVector = if (state.searchActive) Icons.Default.Close else Icons.Default.Search,
                                        contentDescription = "Toggle search",
                                        modifier = Modifier.testTag(actionIconTag(0))
                                    )
                                }
                                IconButton(onClick = {}, modifier = Modifier.testTag(actionTag(1))) {
                                    Icon(Icons.Default.FolderOpen, "Install from file", Modifier.testTag(actionIconTag(1)))
                                }
                                IconButton(onClick = {}, modifier = Modifier.testTag(actionTag(2))) {
                                    Icon(Icons.Default.Refresh, "Refresh", Modifier.testTag(actionIconTag(2)))
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val APP_BAR = "top-app-bar-fixture"
        const val SEARCH_INPUT = "top-app-bar-search-input"
        const val TITLE = "选择应用"
        const val ACTION_COUNT = 3
        const val TITLE_DIAGNOSTIC_TAG = "TopAppBarTitleLayout"
    }
}

private class TopAppBarFixtureState {
    var configuration by mutableStateOf(TopAppBarConfiguration(UiStyle.MATERIAL3, ThemeMode.LIGHT, LayoutDirection.Ltr, 360.dp))
    var searchActive by mutableStateOf(false)
    var query by mutableStateOf("")
}

private data class TopAppBarConfiguration(val style: UiStyle, val mode: ThemeMode, val direction: LayoutDirection, val width: Dp)
