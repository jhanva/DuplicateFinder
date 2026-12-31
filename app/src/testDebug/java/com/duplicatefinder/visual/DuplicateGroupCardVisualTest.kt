package com.duplicatefinder.visual

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.duplicatefinder.R
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

data class Screen(
    val width: Int,
    val height: Int,
    val dark: Boolean,
    val fontScale: Float
) {
    override fun toString(): String {
        val theme = if (dark) "dark" else "light"
        return "w${width}xh${height}-$theme-font${(fontScale * 100).toInt()}"
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class DuplicateGroupCardVisualTest(private val screen: Screen) {

    // Must run before the activity is launched by the compose rule.
    @get:Rule(order = 0)
    val device = object : ExternalResource() {
        override fun before() {
            val orientation = if (screen.width > screen.height) "land" else "port"
            val night = if (screen.dark) "night" else "notnight"
            RuntimeEnvironment.setQualifiers(
                "w${screen.width}dp-h${screen.height}dp-$orientation-$night-xhdpi"
            )
            RuntimeEnvironment.setFontScale(screen.fontScale)
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val events = ScreenEvents()
    private val clickedImages get() = events.toggled

    @Before
    fun setUp() {
        installFakeImages(RuntimeEnvironment.getApplication())
    }

    private fun render(selection: Set<Long> = emptySet()) {
        compose.setContent {
            DuplicatesHarness(
                groups = Fixtures.groups,
                darkTheme = screen.dark,
                events = events,
                initialSelection = selection
            )
        }
        compose.waitForIdle()
    }

    @Test
    fun screenshot() {
        // One selected image per match type, next to unselected ones.
        render(selection = setOf(101L, 201L, 301L))
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$screen.png")
        // Short screens do not fit every match type in one frame.
        // Index 0 is the savings header.
        compose.onNode(hasTestTag(LIST_TAG)).performScrollToIndex(2)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$screen-similar.png")
        compose.onNode(hasTestTag(LIST_TAG)).performScrollToIndex(Fixtures.groups.size)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$screen-end.png")
    }

    @Test
    fun cardAndTextsFitTheContainer() {
        render()
        val density = compose.activity.resources.displayMetrics.density
        val screenWidthPx = screen.width * density
        val padding = 16 * density

        Fixtures.groups.forEach { group ->
            val card = showCard(group)
            assertEquals("card left", padding, card.boundsInRoot.left, 1f)
            assertEquals("card right", screenWidthPx - padding, card.boundsInRoot.right, 1f)
            // Header texts; the ones inside the thumbnail row are checked tile by tile.
            assertTextsInside(card, card.textNodes(intoScrollers = false))

            group.images.forEach { image ->
                showImage(group, image.name)
                val current = showImageCard(group)
                listOf(tile(group, image.name), expandButton(group, image.name)).forEach {
                    val node = it.fetchSemanticsNode()
                    val left = node.positionInRoot.x
                    assertTrue("${image.name}: cut on the left", left >= current.left - 1f)
                    assertTrue(
                        "${image.name}: cut on the right",
                        left + node.size.width <= current.right + 1f
                    )
                }
                assertTextsInside(current, tileTexts(group, image.name))
            }
        }
    }

    /** Words split across lines ("Origi/nal"), in every tile and in the header. */
    @Test
    fun cardTextsDoNotBreakWords() {
        render()
        val broken = Fixtures.groups.flatMap { group ->
            val header = showCard(group).textNodes(intoScrollers = false)
            brokenWords(header) + group.images.flatMap { image ->
                showImage(group, image.name)
                brokenWords(tileTexts(group, image.name))
            }
        }
        assertEquals(emptyList<String>(), broken.distinct())
    }

    @Test
    fun sizesKeepFigureAndUnitOnOneLine() {
        render()
        val header = compose.onNode(hasText("Potential savings", substring = true), useUnmergedTree = true)
            .fetchSemanticsNode()
        val cards = Fixtures.groups.flatMap { showCard(it).textNodes(intoScrollers = false) }
        (cards + header).flatMap { it.layouts() }.forEach { layout ->
            val text = layout.layoutInput.text.text
            Regex("\\d[\\s\u00A0](KB|MB|GB)").findAll(text).forEach {
                assertEquals(
                    "'$text' splits its size",
                    layout.getLineForOffset(it.range.first),
                    layout.getLineForOffset(it.range.last)
                )
            }
        }
    }

    @Test
    fun qualityHintsShowOnlyOutsideExactGroups() {
        render()
        Fixtures.groups.forEach { group ->
            group.images.forEach { image ->
                val texts = showImage(group, image.name).fetchSemanticsNode().texts()
                assertEquals(
                    "${image.name}: quality labels",
                    listOfNotNull(expectedQualityLabel(group, image.id)),
                    texts.filter { it in qualityLabels() }
                )
            }
        }
    }

    @Test
    fun longFolderIsEllipsizedOnTwoLinesAndCompleteInThePreview() {
        render()
        val group = Fixtures.groups[1]
        val image = group.images.first()
        showImage(group, image.name)
        val layout = tileTexts(group, image.name)
            .flatMap { it.layouts() }
            .single { it.layoutInput.text.text == Fixtures.LONG_FOLDER }
        assertEquals(2, layout.lineCount)
        assertTrue("folder not ellipsized", layout.isLineEllipsized(1))

        openPreview(group, image.name)
        compose.onNode(hasText(image.path) and hasAnyAncestor(isDialog()))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun previewOpensAndClosesWithoutChangingSelection() {
        val selection = Fixtures.groups.map { it.images.first().id }.toSet()
        render(selection)
        Fixtures.groups.forEach { group ->
            listOf(group.images.first(), group.images[1]).forEach { image ->
                openPreview(group, image.name)
                val inDialog = hasAnyAncestor(isDialog())
                listOf(image.name, image.path, "${image.width} x ${image.height} (12.0 MP)", image.mimeType).forEach {
                    compose.onNode(hasText(it) and inDialog).performScrollTo().assertIsDisplayed()
                }
                val expected = expectedQualityLabel(group, image.id)
                qualityLabels().forEach { label ->
                    compose.onAllNodes(hasText(label) and inDialog)
                        .assertCountEquals(if (label == expected) 1 else 0)
                }
                closePreview()

                assertEquals(
                    "${image.name}: selection changed",
                    image.id in selection,
                    isSelected(showImage(group, image.name).fetchSemanticsNode())
                )
            }
        }
        assertEquals(emptyList<Long>(), clickedImages)
    }

    @Test
    fun previewScreenshots() {
        render(selection = setOf(201L))
        val group = Fixtures.groups[1]
        openPreview(group, group.images[1].name)
        compose.onNode(isDialog())
            .captureRoboImage("build/outputs/roborazzi/$screen-preview.png")
        compose.onNode(hasText(text(R.string.duplicates_quality_lower)) and hasAnyAncestor(isDialog()))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNode(isDialog())
            .captureRoboImage("build/outputs/roborazzi/$screen-preview-end.png")
    }

    @Test
    fun previewTextsDoNotBreakWords() {
        render()
        val group = Fixtures.groups[1]
        val image = group.images[1]
        openPreview(group, image.name)
        val dialog = compose.onNode(isDialog(), useUnmergedTree = true).fetchSemanticsNode()
        // Name and path are single unbroken tokens wider than the screen.
        val labels = dialog.textNodes().filterNot {
            val value = it.texts().joinToString()
            value == image.name || value == image.path
        }
        assertEquals(emptyList<String>(), brokenWords(labels))
    }

    @Test
    fun selectedStateIsExposedPerImage() {
        val selection = Fixtures.groups.map { it.images.last().id }.toSet()
        render(selection)
        Fixtures.groups.forEach { group ->
            group.images.forEach { image ->
                assertEquals(
                    "${image.name}: selected state",
                    image.id in selection,
                    isSelected(showImage(group, image.name).fetchSemanticsNode())
                )
            }
        }
    }

    @Test
    fun imagesAreLabelledAndLargeEnoughToTouch() {
        render()
        Fixtures.groups.forEach { group ->
            group.images.forEach { image ->
                val node = showImage(group, image.name)
                node.assertHasClickAction()
                val size = node.fetchSemanticsNode().touchBoundsInRoot
                val minimum = with(compose.density) { 48.dp.toPx() }
                assertTrue("${image.name}: width ${size.width}", size.width >= minimum - 1f)
                assertTrue("${image.name}: height ${size.height}", size.height >= minimum - 1f)

                val view = revealExpandButton(group, image.name)
                view.assertHasClickAction()
                val viewSize = view.fetchSemanticsNode().touchBoundsInRoot
                assertTrue("${image.name}: view width", viewSize.width >= minimum - 1f)
                assertTrue("${image.name}: view height", viewSize.height >= minimum - 1f)
            }
        }
    }

    @Test
    fun selectingAnImageTogglesOnlyThatImage() {
        render()
        Fixtures.groups.forEach { group ->
            val (first, last) = group.images.first() to group.images.last()

            showImage(group, last.name).performClick()
            assertTrue("not shown as selected", isSelected(showImage(group, last.name)
                .fetchSemanticsNode()))
            assertTrue("other image selected", !isSelected(showImage(group, first.name)
                .fetchSemanticsNode()))

            showImage(group, last.name).performClick()
            assertTrue("still selected", !isSelected(showImage(group, last.name)
                .fetchSemanticsNode()))
        }
        assertEquals(Fixtures.groups.flatMap { g -> List(2) { g.images.last().id } }, clickedImages)
    }

    @Test
    fun titleIsCompleteAndEveryActionIsReachableThroughTheRealMenu() {
        render(selection = setOf(101L))
        val title = hasText(text(R.string.duplicates_title))
        val node = compose.onNode(title, useUnmergedTree = true).assertIsDisplayed()
            .fetchSemanticsNode()
        val layout = node.layouts().single()
        assertEquals(1, layout.lineCount)
        assertTrue("title is cut", !layout.hasVisualOverflow)
        assertFullyVisible("title", node)

        val more = hasContentDescription(text(R.string.duplicates_more_actions))
        val hasMenu = compose.onAllNodes(more).fetchSemanticsNodes().isNotEmpty()
        val labels = listOf(
            R.string.duplicates_deselect_all to "deselectAll",
            R.string.duplicates_select_all to "selectAll",
            R.string.filter_title to "filter",
            R.string.duplicates_refresh to "refresh"
        )
        // Right edge of the title against the first button of the bar.
        val buttons = labels.map { hasContentDescription(text(it.first)) } + more
        buttons.flatMap { compose.onAllNodes(it).fetchSemanticsNodes() }.forEach {
            assertTouchTarget("bar button", it)
            assertTrue("title overlaps actions", node.boundsInRoot.right <= it.boundsInRoot.left + 1f)
        }
        if (hasMenu) {
            compose.onNode(more).performClick()
            captureMenu("build/outputs/roborazzi/$screen-menu.png")
            compose.onNode(more).performClick()
        }

        // Deselect goes last: it removes its own button.
        labels.reversed().forEach { (label, action) ->
            val icon = hasContentDescription(text(label))
            if (compose.onAllNodes(icon).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNode(icon).performClick()
            } else {
                compose.onNode(more).performClick()
                compose.onNode(hasText(text(label))).assertIsDisplayed().performClick()
            }
            assertEquals(action, events.actions.last())
        }
    }

    @Test
    fun everyThumbnailCanBeSeenWholeWhileSelecting() {
        render(selection = setOf(101L))
        val delete = compose.onNode(hasText(text(R.string.duplicates_delete_selected)))
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTouchTarget("delete", delete)
        assertFullyVisible("delete", delete)

        Fixtures.groups.forEach { group ->
            group.images.forEach { image ->
                showImage(group, image.name)
                val thumbnail = revealThumbnail(image.name)
                assertFullyVisible(image.name, thumbnail)
                val list = compose.onNode(hasTestTag(LIST_TAG)).fetchSemanticsNode().boundsInRoot
                assertTrue("${image.name}: above the list", thumbnail.boundsInRoot.top >= list.top)
                assertTrue("${image.name}: below the list", thumbnail.boundsInRoot.bottom <= list.bottom)
            }
        }
        val group = Fixtures.groups[1]
        showImage(group, group.images[1].name)
        revealThumbnail(group.images[1].name)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$screen-thumbnail.png")
    }

    @Test
    fun smallExamples() {
        render(selection = setOf(201L))
        val group = Fixtures.groups[1]
        showImage(group, group.images[1].name)
        tile(group, group.images[1].name)
            .captureRoboImage("build/outputs/roborazzi/$screen-tile-selected.png")
        compose.onNode(hasTestTag(cardTag(Fixtures.groups[0])))
            .let { showCard(Fixtures.groups[0]) }
        compose.onNode(hasTestTag(cardTag(Fixtures.groups[0])))
            .captureRoboImage("build/outputs/roborazzi/$screen-card-exact.png")
    }

    @Test
    fun previewImageTakesTheShapeOfTheDecodedPhoto() {
        render()
        val group = Fixtures.groups[2]
        group.images.forEach { image ->
            openPreview(group, image.name)
            val inDialog = hasAnyAncestor(isDialog())
            val node = compose.onNode(
                hasContentDescription(image.name) and inDialog,
                useUnmergedTree = true
            ).fetchSemanticsNode()
            val (width, height) = Fixtures.decodedSize(image.id)
            val viewport = compose.onNode(hasScrollAction() and inDialog, useUnmergedTree = true)
                .fetchSemanticsNode().size.height
            val expected = minOf(node.size.width * height.toFloat() / width, viewport * 0.8f)
            assertEquals("${image.name}: preview height", expected, node.size.height.toFloat(), 2f)
            val close = compose.onNode(
                hasContentDescription(text(R.string.duplicates_preview_close))
            ).fetchSemanticsNode()
            assertTouchTarget("close", close)
            if (image.id != Fixtures.groups[2].images[1].id) {
                compose.onNode(isDialog())
                    .captureRoboImage("build/outputs/roborazzi/$screen-preview-${image.id}.png")
            }
            closePreview()
        }
    }

    @Test
    fun qualityLabelsOnlyInform() {
        render()
        Fixtures.groups.forEach { group ->
            group.images.forEach { showImage(group, it.name) }
        }
        qualityLabels().forEach { label ->
            compose.onAllNodes(hasText(label), useUnmergedTree = true).fetchSemanticsNodes()
                .forEach {
                    assertTrue("$label is clickable", !it.config.contains(SemanticsActions.OnClick))
                }
        }
        assertEquals(emptyList<Long>(), clickedImages)
        assertEquals(emptyList<String>(), events.actions)
    }

    /**
     * The screen with the menu window on top, drawn view by view: a pixel copy of a popup only
     * reads the activity surface, which leaves the menu out of the capture.
     */
    private fun captureMenu(path: String) {
        val popupRoot = compose.onNode(isPopup()).fetchSemanticsNode().root as ViewRootForTest
        // Same opt-in as captureRoboImage, which does nothing unless recording.
        if (!System.getProperty("roborazzi.test.record").toBoolean()) return
        compose.runOnUiThread {
            val screenView = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(screenView.width, screenView.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            listOf(screenView, popupRoot.view.rootView).forEach { view ->
                val location = IntArray(2).also(view::getLocationOnScreen)
                canvas.save()
                canvas.translate(location[0].toFloat(), location[1].toFloat())
                view.draw(canvas)
                canvas.restore()
            }
            val file = File(path).apply { parentFile?.mkdirs() }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun revealThumbnail(name: String): SemanticsNode {
        val image = compose.onNode(hasContentDescription(name), useUnmergedTree = true)
        val list = compose.onNode(hasTestTag(LIST_TAG))
        val delta = image.fetchSemanticsNode().positionInRoot.y -
            list.fetchSemanticsNode().boundsInRoot.top - 4 * compose.density.density
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
        compose.waitForIdle()
        return image.fetchSemanticsNode()
    }

    /** Not clipped by any scroller or by the screen. */
    private fun assertFullyVisible(label: String, node: SemanticsNode) {
        assertEquals("$label: width", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("$label: height", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    private fun assertTouchTarget(label: String, node: SemanticsNode) {
        val minimum = with(compose.density) { 48.dp.toPx() } - 1f
        val size = node.touchBoundsInRoot
        assertTrue("$label: ${size.width}x${size.height}", size.width >= minimum && size.height >= minimum)
    }

    private fun showCard(group: DuplicateGroup): SemanticsNode {
        compose.onNode(hasTestTag(LIST_TAG)).performScrollToNode(hasTestTag(cardTag(group)))
        return compose.onNode(hasTestTag(cardTag(group)), useUnmergedTree = true)
            .fetchSemanticsNode()
    }

    /** Scrolls whatever the card uses (lazy row, grid or nothing) until the image exists. */
    private fun showImage(group: DuplicateGroup, name: String) = run {
        showCard(group)
        val inCard = hasAnyAncestor(hasTestTag(cardTag(group)))
        val scroller = hasScrollToNodeAction() and inCard
        // The card merges its descendants, which hides the scroll container from the merged tree.
        if (compose.onAllNodes(scroller, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(scroller, useUnmergedTree = true)
                .performScrollToNode(hasContentDescription(name))
        }
        val matcher: SemanticsMatcher = hasContentDescription(name) and inCard
        compose.onNode(matcher).also { it.performScrollTo() }
    }

    private fun showImageCard(group: DuplicateGroup) =
        compose.onNode(hasTestTag(cardTag(group)), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

    private fun tile(group: DuplicateGroup, name: String) = compose.onNode(
        isToggleable() and hasAnyDescendant(hasContentDescription(name)) and
            hasAnyAncestor(hasTestTag(cardTag(group))),
        useUnmergedTree = true
    )

    private fun expandButton(group: DuplicateGroup, name: String) = compose.onNode(
        hasContentDescription(text(R.string.duplicates_view_image, name)) and
            hasAnyAncestor(hasTestTag(cardTag(group))),
        useUnmergedTree = true
    )

    /**
     * Brings the whole button on screen. performScrollTo only moves the thumbnail row,
     * so on short screens the list has to be scrolled as well.
     */
    private fun revealExpandButton(
        group: DuplicateGroup,
        name: String
    ): SemanticsNodeInteraction {
        val button = expandButton(group, name).performScrollTo()
        val node = button.fetchSemanticsNode()
        val list = compose.onNode(hasTestTag(LIST_TAG)).fetchSemanticsNode().boundsInRoot
        val top = node.positionInRoot.y
        val below = top + node.size.height - list.bottom
        val delta = if (below > 0) below else minOf(top - list.top, 0f)
        if (delta != 0f) {
            compose.onNode(hasTestTag(LIST_TAG))
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
            compose.waitForIdle()
        }
        return button.assertIsDisplayed()
    }

    private fun tileTexts(group: DuplicateGroup, name: String): List<SemanticsNode> =
        tile(group, name).fetchSemanticsNode().textNodes() +
            expandButton(group, name).fetchSemanticsNode().textNodes()

    private fun openPreview(group: DuplicateGroup, name: String) {
        showImage(group, name)
        revealExpandButton(group, name).performClick()
        compose.onNode(isDialog()).assertExists()
    }

    private fun closePreview() {
        compose.onNode(hasContentDescription(text(R.string.duplicates_preview_close)))
            .assertIsDisplayed()
            .performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private fun text(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    private fun qualityLabels() = listOf(
        text(R.string.duplicates_quality_higher),
        text(R.string.duplicates_quality_lower)
    )

    private fun expectedQualityLabel(group: DuplicateGroup, id: Long): String? {
        if (group.matchType == MatchType.EXACT) return null
        return when (Fixtures.qualityHints[id]) {
            QualityHint.HIGHER -> text(R.string.duplicates_quality_higher)
            QualityHint.LOWER -> text(R.string.duplicates_quality_lower)
            null -> null
        }
    }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.layouts(): List<TextLayoutResult> {
        val layouts = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts
    }

    private fun SemanticsNode.textNodes(intoScrollers: Boolean = true): List<SemanticsNode> =
        children
            .filter { intoScrollers || !it.config.contains(SemanticsActions.ScrollBy) }
            .flatMap { child ->
                val own = if (child.config.contains(SemanticsProperties.Text)) {
                    listOf(child)
                } else {
                    emptyList()
                }
                own + child.textNodes(intoScrollers)
            }

    private fun assertTextsInside(card: Rect, nodes: List<SemanticsNode>) {
        assertTrue("no texts to check", nodes.isNotEmpty())
        nodes.forEach {
            val label = it.texts().joinToString()
            val left = it.positionInRoot.x
            assertTrue("'$label' starts outside the card", left >= card.left - 1f)
            assertTrue("'$label' ends outside the card", left + it.size.width <= card.right + 1f)
            // Blank lines are placeholders that keep tiles aligned: no width, but a height.
            assertTrue("'$label' collapsed", it.size.height > 0 && (label.isEmpty() || it.size.width > 0))
            it.layouts().forEach { layout ->
                assertTrue(
                    "'$label' is clipped vertically",
                    layout.size.height >= layout.multiParagraph.height - 1f
                )
                // Only the oversized folder fixture may lose lines, and it must say so.
                val ellipsized = label == Fixtures.LONG_FOLDER &&
                    layout.isLineEllipsized(layout.lineCount - 1)
                assertTrue("'$label' is truncated", ellipsized || !layout.didOverflowHeight)
            }
        }
    }

    private fun assertTextsInside(card: SemanticsNode, nodes: List<SemanticsNode>) =
        assertTextsInside(card.boundsInRoot, nodes)

    private fun brokenWords(nodes: List<SemanticsNode>): List<String> =
        nodes.flatMap { it.layouts() }.filter { layout ->
            val text = layout.layoutInput.text.text
            (0 until layout.lineCount - 1).any { line ->
                val end = layout.getLineEnd(line)
                end in 1 until text.length &&
                    !text[end - 1].isWhitespace() && !text[end].isWhitespace()
            }
        }.map { it.layoutInput.text.text }

    /** Accepts any of the usual ways of exposing selection to accessibility services. */
    private fun isSelected(node: SemanticsNode): Boolean {
        val config = node.config
        return config.getOrNull(SemanticsProperties.Selected) == true ||
            config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On ||
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .any { it == "Selected" }
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun screens(): List<Screen> {
            val sizes = listOf(320 to 800, 360 to 800, 412 to 915, 600 to 960) +
                listOf(640 to 320, 640 to 360, 800 to 320, 800 to 360, 915 to 412, 960 to 600)
            return sizes.flatMap { (width, height) ->
                listOf(false, true).flatMap { dark ->
                    listOf(1f, 2f).map { Screen(width, height, dark, it) }
                }
            }
        }
    }
}
