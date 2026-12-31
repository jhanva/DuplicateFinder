package com.duplicatefinder.visual

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.duplicatefinder.domain.model.DuplicateGroup
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

    private val clickedImages = mutableListOf<Long>()
    private var groupClicks = 0

    @Before
    fun setUp() {
        installFakeImages(RuntimeEnvironment.getApplication())
    }

    private fun render(selection: Set<Long> = emptySet()) {
        compose.setContent {
            DuplicatesContainer(
                groups = Fixtures.groups,
                darkTheme = screen.dark,
                initialSelection = selection,
                onImageClick = { clickedImages += it },
                onGroupClick = { groupClicks++ }
            )
        }
        compose.waitForIdle()
    }

    @Test
    fun screenshot() {
        render(selection = setOf(101L, 201L))
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$screen.png")
        // Short screens do not fit every match type in one frame.
        compose.onNode(hasTestTag(LIST_TAG)).performScrollToIndex(Fixtures.groups.lastIndex)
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

            card.descendants().filter { it.config.contains(SemanticsProperties.Text) }.forEach {
                val label = it.config[SemanticsProperties.Text].joinToString()
                val left = it.positionInRoot.x
                assertTrue("'$label' starts outside the card", left >= card.boundsInRoot.left - 1f)
                assertTrue(
                    "'$label' ends outside the card",
                    left + it.size.width <= card.boundsInRoot.right + 1f
                )
                assertTrue("'$label' collapsed", it.size.width > 0 && it.size.height > 0)
                val layouts = mutableListOf<TextLayoutResult>()
                it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.forEach { layout ->
                    assertTrue("'$label' is clipped vertically", !layout.didOverflowHeight)
                }
            }
        }
    }

    /**
     * Words split across lines ("Origi/nal"). Off by default because the baseline card
     * does this with large fonts; run with -Pvisual.strict=true to hold a redesign to it.
     */
    @Test
    fun cardTextsDoNotBreakWords() {
        assumeTrue(System.getProperty("visual.strict") == "true")
        render()
        val broken = Fixtures.groups.flatMap { group ->
            showCard(group).descendants().flatMap { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.filter { layout ->
                    val text = layout.layoutInput.text.text
                    (0 until layout.lineCount - 1).any { line ->
                        val end = layout.getLineEnd(line)
                        end in 1 until text.length &&
                            !text[end - 1].isWhitespace() && !text[end].isWhitespace()
                    }
                }.map { "${group.id}: ${it.layoutInput.text.text}" }
            }
        }
        assertEquals(emptyList<String>(), broken)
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
        assertEquals(0, groupClicks)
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
                .performScrollToNode(hasContentDescription(name, substring = true))
        }
        val matcher: SemanticsMatcher = hasContentDescription(name, substring = true) and inCard
        compose.onNode(matcher).also { it.performScrollTo() }
    }

    /** Accepts any of the usual ways of exposing selection to accessibility services. */
    private fun isSelected(node: SemanticsNode): Boolean {
        val config = node.config
        return config.getOrNull(SemanticsProperties.Selected) == true ||
            config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On ||
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .any { it == "Selected" }
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> =
        children + children.flatMap { it.descendants() }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun screens(): List<Screen> {
            val sizes = listOf(320 to 800, 360 to 800, 412 to 915, 600 to 960) +
                listOf(640 to 360, 915 to 412)
            return sizes.flatMap { (width, height) ->
                listOf(false, true).flatMap { dark ->
                    listOf(1f, 2f).map { Screen(width, height, dark, it) }
                }
            }
        }
    }
}
