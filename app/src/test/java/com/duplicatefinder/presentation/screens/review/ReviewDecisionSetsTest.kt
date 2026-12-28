package com.duplicatefinder.presentation.screens.review

import com.duplicatefinder.domain.model.ImageQualityItem
import com.duplicatefinder.domain.model.OverlayReviewItem
import com.duplicatefinder.domain.model.ResolutionReviewItem
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.testOverlayDetection
import com.duplicatefinder.presentation.screens.overlay.OverlayReviewUiState
import com.duplicatefinder.presentation.screens.quality.QualityReviewUiState
import com.duplicatefinder.presentation.screens.resolution.ResolutionReviewUiState
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions share structure with earlier snapshots instead of copying or mutating them. */
class ReviewDecisionSetsTest {

    private val manyIds = persistentHashSetOf<Long>() + (1_000L until 1_000L + MANY)

    @Test
    fun `quality snapshots keep their decisions`() {
        val start = QualityReviewUiState(qualityItems = List(3) { quality(it + 1L) }).atFirstPending()
        val kept = start.keepCurrent()
        val marked = kept.markCurrentForTrash()
        marked.keepCurrent()

        assertTrue(start.keptImageIds.isEmpty())
        assertEquals(setOf(1L), kept.keptImageIds)
        assertTrue(kept.markedForTrashIds.isEmpty())
        assertEquals(setOf(1L), marked.keptImageIds)
        assertEquals(setOf(2L), marked.markedForTrashIds)
        assertEquals(1, kept.reviewedCount)
        assertEquals(2L, kept.currentItem?.image?.id)
    }

    @Test
    fun `resolution snapshots keep their decisions`() {
        val start = ResolutionReviewUiState(resolutionItems = List(3) { resolution(it + 1L) })
            .atFirstPending()
        val kept = start.keepCurrent()
        val marked = kept.markCurrentForTrash()

        assertTrue(start.keptImageIds.isEmpty())
        assertTrue(kept.markedForTrashIds.isEmpty())
        assertEquals(setOf(2L), marked.markedForTrashIds)
        assertEquals(2L, kept.currentItem?.image?.id)
    }

    @Test
    fun `overlay snapshots keep their decisions`() {
        val start = OverlayReviewUiState(overlayItems = List(3) { overlay(it + 1L) }).atFirstPending()
        val kept = start.keepCurrent()
        val marked = kept.markCurrentForTrash()

        assertTrue(start.keptImageIds.isEmpty())
        assertTrue(kept.markedForTrashIds.isEmpty())
        assertEquals(setOf(2L), marked.markedForTrashIds)
        assertEquals(2L, kept.currentItem?.image?.id)
    }

    @Test
    fun `quality decisions do not copy the decided ids`() {
        var state = QualityReviewUiState(
            qualityItems = List(DECISIONS) { quality(it + 1L) },
            keptImageIds = manyIds,
            markedForTrashIds = manyIds
        ).atFirstPending()

        assertAllocationBounded {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
        }
        assertEquals(DECISIONS, state.reviewedCount)
        assertEquals(MANY, manyIds.size)
    }

    @Test
    fun `resolution decisions do not copy the decided ids`() {
        var state = ResolutionReviewUiState(
            resolutionItems = List(DECISIONS) { resolution(it + 1L) },
            keptImageIds = manyIds,
            markedForTrashIds = manyIds
        ).atFirstPending()

        assertAllocationBounded {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
        }
        assertEquals(DECISIONS, state.reviewedCount)
    }

    @Test
    fun `overlay decisions do not copy the decided ids`() {
        var state = OverlayReviewUiState(
            overlayItems = List(DECISIONS) { overlay(it + 1L) },
            keptImageIds = manyIds,
            markedForTrashIds = manyIds
        ).atFirstPending()

        assertAllocationBounded {
            state = if (it % 2 == 0) state.keepCurrent() else state.markCurrentForTrash()
        }
        assertEquals(DECISIONS, state.reviewedCount)
    }

    @Test
    fun `slider maximum is read once per list and ignores order`() {
        var reads = 0
        fun counting(vararg megapixels: Float) = object : AbstractList<ResolutionReviewItem>() {
            override val size = megapixels.size
            override fun get(index: Int): ResolutionReviewItem {
                reads++
                return resolution(index + 1L, megapixels[index])
            }
        }
        val start = ResolutionReviewUiState(resolutionItems = counting(2f, 50f, 8f))
        val afterFirstRead = reads

        val copies = List(100) { start.copy(currentIndex = it) }

        assertTrue(copies.all { it.sliderMegapixelMax == 50f })
        assertEquals(afterFirstRead, reads)
        assertEquals(108f, start.copy(resolutionItems = counting(108f, 3f)).sliderMegapixelMax, 0f)
        assertEquals(12f, start.copy(resolutionItems = emptyList()).sliderMegapixelMax, 0f)
        assertEquals(50f, start.sliderMegapixelMax, 0f)
    }

    /** Copying one of the large sets would allocate megabytes per decision. */
    private fun assertAllocationBounded(decide: (Int) -> Unit) {
        val before = allocatedBytes()
        repeat(DECISIONS, decide)
        val perDecision = (allocatedBytes() - before) / DECISIONS
        assertTrue("$perDecision bytes per decision", perDecision < MAX_BYTES_PER_DECISION)
    }

    // java.lang.management is missing from the Android compile classpath.
    private fun allocatedBytes(): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean")
            .invoke(null)
        return Class.forName("com.sun.management.ThreadMXBean")
            .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
            .invoke(bean, Thread.currentThread().id) as Long
    }

    private fun quality(id: Long) = ImageQualityItem(testImage(id, 100), 50f, 0.5f, 0.5f, 0.1f)

    private fun resolution(id: Long, megapixels: Float = 1f) =
        ResolutionReviewItem(testImage(id, 100), 1_000_000L, megapixels)

    private fun overlay(id: Long): OverlayReviewItem {
        val image = testImage(id, 100)
        return OverlayReviewItem(image, testOverlayDetection(image, score = 0.9f), 0.9f)
    }

    private companion object {
        const val MANY = 100_000
        const val DECISIONS = 200
        const val MAX_BYTES_PER_DECISION = 16_384L
    }
}
