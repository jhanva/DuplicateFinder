package com.duplicatefinder.presentation.screens.resolution

import android.content.IntentSender
import com.duplicatefinder.domain.model.ResolutionReviewItem
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.presentation.screens.review.FilteredQueue
import com.duplicatefinder.presentation.screens.review.ListMemo
import com.duplicatefinder.presentation.screens.review.ReviewProgress
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.plus

data class ResolutionReviewUiState(
    val isScanning: Boolean = false,
    val isApplyingBatch: Boolean = false,
    val isPaused: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress.initial(),
    val resolutionItems: List<ResolutionReviewItem> = emptyList(),
    val reviewMegapixelMin: Float = DEFAULT_REVIEW_MEGAPIXEL_MIN,
    val reviewMegapixelMax: Float = DEFAULT_REVIEW_MEGAPIXEL_MAX,
    val currentIndex: Int = -1,
    val keptImageIds: PersistentSet<Long> = persistentHashSetOf(),
    val markedForTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val movedToTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val pendingBatchIds: Set<Long> = emptySet(),
    val pendingDeleteIntentSender: IntentSender? = null,
    val requiresFolderSelection: Boolean = false,
    val error: String? = null,
    private val filteredQueue: FilteredQueue<ResolutionReviewItem> = FilteredQueue(),
    private val carriedProgress: ReviewProgress<ResolutionReviewItem> = ReviewProgress.none(),
    private val largestMegapixels: ListMemo<ResolutionReviewItem, Float> = ListMemo()
) {
    val sliderMegapixelMax: Float = largestMegapixels.get(resolutionItems) { all ->
        maxOf(
            DEFAULT_REVIEW_MEGAPIXEL_MAX,
            all.maxOfOrNull { it.megapixels } ?: DEFAULT_REVIEW_MEGAPIXEL_MAX
        )
    }

    val filteredResolutionItems: List<ResolutionReviewItem> =
        filteredQueue.get(resolutionItems, reviewMegapixelMin to reviewMegapixelMax) { all ->
            all.filter { it.megapixels in reviewMegapixelMin..reviewMegapixelMax }
        }

    private fun isPending(item: ResolutionReviewItem): Boolean {
        val id = item.image.id
        return id !in keptImageIds &&
            id !in markedForTrashIds &&
            id !in movedToTrashIds
    }

    private val decisions: List<Set<Long>>
        get() = listOf(keptImageIds, markedForTrashIds, movedToTrashIds)

    private val progress: ReviewProgress<ResolutionReviewItem> by lazy {
        carriedProgress.takeIf { it.isFor(filteredResolutionItems, decisions) }
            ?: ReviewProgress.of(filteredResolutionItems, decisions, ::isPending)
    }

    val firstPendingIndex: Int
        get() = progress.firstPendingIndex

    fun atFirstPending() = copy(currentIndex = firstPendingIndex, carriedProgress = progress)

    /** Stays on [imageId] while it is pending, otherwise goes to the first pending item. */
    fun keeping(imageId: Long?): ResolutionReviewUiState {
        val index = filteredResolutionItems.indexOfFirst { it.image.id == imageId }
        val stays = index >= 0 && isPending(filteredResolutionItems[index])
        return copy(
            currentIndex = if (stays) index else firstPendingIndex,
            carriedProgress = progress
        )
    }

    fun keepCurrent() = decideCurrent { copy(keptImageIds = keptImageIds + it) }

    fun markCurrentForTrash() = decideCurrent { copy(markedForTrashIds = markedForTrashIds + it) }

    private inline fun decideCurrent(decide: (Long) -> ResolutionReviewUiState): ResolutionReviewUiState {
        val item = currentItem?.takeIf(::isPending) ?: return this
        val next = decide(item.image.id)
        val advanced = progress.afterDecision(next.decisions, next::isPending)
        return next.copy(currentIndex = advanced.firstPendingIndex, carriedProgress = advanced)
    }

    val totalCount: Int
        get() = filteredResolutionItems.size

    val hasItems: Boolean
        get() = resolutionItems.isNotEmpty()

    val hasFilterMatches: Boolean
        get() = filteredResolutionItems.isNotEmpty()

    val currentItem: ResolutionReviewItem?
        get() = filteredResolutionItems.getOrNull(currentIndex)

    val reviewedCount: Int
        get() = progress.reviewedCount

    val pendingBatchCount: Int
        get() = markedForTrashIds.size

    val movedToTrashCount: Int
        get() = movedToTrashIds.size

    val keptCount: Int
        get() = keptImageIds.size

    val isReviewComplete: Boolean
        get() = !isScanning && hasFilterMatches && currentItem == null

    val hasNoResults: Boolean
        get() = !isScanning && !requiresFolderSelection && resolutionItems.isEmpty() && error == null

    val hasNoFilterMatches: Boolean
        get() = !isScanning && hasItems && !hasFilterMatches

    val showFullScanProgress: Boolean
        get() = isScanning && !hasFilterMatches

    val showInlineScanProgress: Boolean
        get() = isScanning && hasFilterMatches

    val filteredOutCount: Int
        get() = resolutionItems.size - filteredResolutionItems.size

    companion object {
        const val DEFAULT_REVIEW_MEGAPIXEL_MIN = 0f
        const val DEFAULT_REVIEW_MEGAPIXEL_MAX = 12f
    }
}
