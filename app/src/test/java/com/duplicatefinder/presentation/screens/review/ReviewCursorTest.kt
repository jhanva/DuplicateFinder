package com.duplicatefinder.presentation.screens.review

import com.duplicatefinder.domain.model.ImageQualityItem
import com.duplicatefinder.domain.model.OverlayReviewItem
import com.duplicatefinder.domain.model.ResolutionReviewItem
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.testOverlayDetection
import com.duplicatefinder.presentation.screens.overlay.OverlayReviewUiState
import com.duplicatefinder.presentation.screens.quality.QualityReviewUiState
import com.duplicatefinder.presentation.screens.resolution.ResolutionReviewUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The queue work of a whole review grows with its size, not with its square. */
class ReviewCursorTest {

    private var reads = 0

    @Test
    fun `quality decisions read the queue a bounded number of times`() {
        var state = QualityReviewUiState(
            qualityItems = List(SIZE) { quality(it + 1L) },
            filteredQueue = countingQueue()
        ).atFirstPending()

        repeat(SIZE) {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
            assertEquals(it + 1, state.reviewedCount)
        }

        assertEquals(-1, state.currentIndex)
        assertBounded()
    }

    @Test
    fun `resolution decisions read the queue a bounded number of times`() {
        var state = ResolutionReviewUiState(
            resolutionItems = List(SIZE) { ResolutionReviewItem(testImage(it + 1L, 100), 1_000_000L, 1f) },
            filteredQueue = countingQueue()
        ).atFirstPending()

        repeat(SIZE) {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
            assertEquals(it + 1, state.reviewedCount)
        }

        assertEquals(-1, state.currentIndex)
        assertBounded()
    }

    @Test
    fun `overlay decisions read the queue a bounded number of times`() {
        var state = OverlayReviewUiState(
            overlayItems = List(SIZE) { overlay(it + 1L) },
            filteredQueue = countingQueue()
        ).atFirstPending()

        repeat(SIZE) {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
            assertEquals(it + 1, state.reviewedCount)
        }

        assertEquals(-1, state.currentIndex)
        assertBounded()
    }

    @Test
    fun `a new batch or range finds pending items before the current one`() {
        val state = QualityReviewUiState(qualityItems = listOf(quality(1, 50f), quality(2, 60f)))
            .atFirstPending()
            .keepCurrent()

        val batch = state
            .copy(qualityItems = listOf(quality(3, 10f)) + state.qualityItems)
            .keeping(state.currentItem?.image?.id)
        assertEquals(2L, batch.currentItem?.image?.id)
        assertEquals(1, batch.reviewedCount)

        val decided = batch.keepCurrent()
        assertEquals(3L, decided.currentItem?.image?.id)
        assertEquals(2, decided.reviewedCount)

        val narrowed = decided.copy(reviewScoreMin = 40).atFirstPending()
        assertEquals(-1, narrowed.currentIndex)
        assertEquals(2, narrowed.reviewedCount)

        val widened = narrowed.copy(reviewScoreMin = 0).atFirstPending()
        assertEquals(3L, widened.currentItem?.image?.id)
    }

    private fun assertBounded() = assertTrue("$reads reads for $SIZE items", reads <= 5 * SIZE)

    private fun <T> countingQueue() = FilteredQueue<T> { items ->
        object : AbstractList<T>() {
            override val size = items.size
            override fun get(index: Int): T {
                reads++
                return items[index]
            }
        }
    }

    private fun quality(id: Long, score: Float = 50f) =
        ImageQualityItem(testImage(id, 100), score, 0.5f, 0.5f, 0.1f)

    private fun overlay(id: Long): OverlayReviewItem {
        val image = testImage(id, 100)
        return OverlayReviewItem(image, testOverlayDetection(image, score = 0.9f), 0.9f)
    }

    private companion object {
        const val SIZE = 2_000
    }
}
