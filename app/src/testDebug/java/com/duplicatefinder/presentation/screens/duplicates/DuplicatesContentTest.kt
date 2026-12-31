package com.duplicatefinder.presentation.screens.duplicates

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.Lifecycle
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.domain.testImage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class DuplicatesContentTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val started = mutableListOf<String>()
    private var active = 0
    private var hinted = setOf("similar-0")
    private var uiState by mutableStateOf(DuplicatesUiState(isLoading = false))

    private fun hintsFor(group: DuplicateGroup): Flow<Map<Long, QualityHint>> = flow {
        started += group.id
        active++
        try {
            if (group.id in hinted) emit(mapOf(group.images.first().id to QualityHint.HIGHER))
            awaitCancellation()
        } finally {
            active--
        }
    }

    private fun group(id: String, type: MatchType, firstImage: Long): DuplicateGroup {
        val images = listOf(testImage(firstImage, 100L), testImage(firstImage + 1, 100L))
        return DuplicateGroup(id, images, type, 0.95f, 200L, 100L)
    }

    private fun show(groups: List<DuplicateGroup>) {
        uiState = DuplicatesUiState(
            isLoading = false,
            duplicateGroups = groups,
            filteredGroups = groups
        )
        compose.setContent {
            MaterialTheme {
                DuplicatesContent(
                    uiState = uiState,
                    qualityHintsFor = ::hintsFor,
                    onToggleImage = {},
                    onSelectAll = {},
                    onDeselectAll = {},
                    onFilter = {},
                    onRefresh = {},
                    onDeleteClick = {}
                )
            }
        }
        compose.waitForIdle()
    }

    private fun similarGroups(count: Int) =
        List(count) { group("similar-$it", MatchType.SIMILAR, it * 10L + 1) }

    private fun higherLabels() =
        compose.onAllNodesWithText("Higher quality").fetchSemanticsNodes().size

    @Test
    fun `exact groups are never analysed`() {
        show(listOf(group("exact", MatchType.EXACT, 1), group("mixed", MatchType.BOTH, 11)))

        assertEquals(listOf("mixed"), started)
    }

    @Test
    fun `only visible groups are analysed and hidden ones are cancelled`() {
        show(similarGroups(20))
        assertTrue("similar-19" !in started)
        assertTrue(started.size < 5)

        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Similar")))
            .performScrollToIndex(19)
        compose.waitForIdle()

        assertTrue("similar-19" in started)
        assertTrue(active < 5)
    }

    @Test
    fun `selection does not restart the analysis`() {
        show(similarGroups(1))
        val visibleWithHint = higherLabels()

        uiState = uiState.copy(selectedImages = setOf(1L))
        compose.waitForIdle()

        assertEquals(listOf("similar-0"), started)
        assertEquals(visibleWithHint, higherLabels())
    }

    @Test
    fun `a changed group does not show the previous recommendation`() {
        show(similarGroups(1))
        compose.onAllNodesWithText("Higher quality").onFirst().assertExists()
        val before = higherLabels()

        hinted = emptySet()
        val changed = listOf(group("similar-0", MatchType.SIMILAR, 101))
        uiState = uiState.copy(duplicateGroups = changed, filteredGroups = changed)
        compose.waitForIdle()

        assertEquals(before - 1, higherLabels())
        assertEquals(1, active)
    }

    @Test
    fun `analysis stops below started and resumes afterwards`() {
        show(similarGroups(1))

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        assertEquals(0, active)

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals(1, active)
    }

    @Test
    fun `compact landscape with large font still shows a group below the header`() {
        RuntimeEnvironment.setQualifiers("w640dp-h320dp-land")
        RuntimeEnvironment.setFontScale(2f)
        show(similarGroups(3))

        compose.onNodeWithText("Potential savings", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Similar").onFirst().assertIsDisplayed()
    }
}
