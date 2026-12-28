package com.duplicatefinder.presentation.screens.quality

import android.content.IntentSender
import com.duplicatefinder.domain.model.ImageQualityItem
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.presentation.screens.review.FilteredQueue
import com.duplicatefinder.presentation.screens.review.ReviewProgress
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.plus

data class QualityReviewUiState(
    val isScanning: Boolean = false,
    val isApplyingBatch: Boolean = false,
    val isPaused: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress.initial(),
    val qualityItems: List<ImageQualityItem> = emptyList(),
    val reviewScoreMin: Int = DEFAULT_REVIEW_SCORE_MIN,
    val reviewScoreMax: Int = DEFAULT_REVIEW_SCORE_MAX,
    val currentIndex: Int = -1,
    val keptImageIds: PersistentSet<Long> = persistentHashSetOf(),
    val markedForTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val movedToTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val pendingBatchIds: Set<Long> = emptySet(),
    val pendingDeleteIntentSender: IntentSender? = null,
    val requiresFolderSelection: Boolean = false,
    val error: String? = null,
    private val filteredQueue: FilteredQueue<ImageQualityItem> = FilteredQueue(),
    private val carriedProgress: ReviewProgress<ImageQualityItem> = ReviewProgress.none()
) {
    val filteredQualityItems: List<ImageQualityItem> =
        filteredQueue.get(qualityItems, reviewScoreMin to reviewScoreMax) { all ->
            all.filter { it.qualityScore in reviewScoreMin.toFloat()..reviewScoreMax.toFloat() }
        }

    private fun isPending(item: ImageQualityItem): Boolean {
        val id = item.image.id
        return id !in keptImageIds &&
            id !in markedForTrashIds &&
            id !in movedToTrashIds
    }

    private val decisions: List<Set<Long>>
        get() = listOf(keptImageIds, markedForTrashIds, movedToTrashIds)

    private val progress: ReviewProgress<ImageQualityItem> by lazy {
        carriedProgress.takeIf { it.isFor(filteredQualityItems, decisions) }
            ?: ReviewProgress.of(filteredQualityItems, decisions, ::isPending)
    }

    val firstPendingIndex: Int
        get() = progress.firstPendingIndex

    fun atFirstPending() = copy(currentIndex = firstPendingIndex, carriedProgress = progress)

    /** Stays on [imageId] while it is pending, otherwise goes to the first pending item. */
    fun keeping(imageId: Long?): QualityReviewUiState {
        val index = filteredQualityItems.indexOfFirst { it.image.id == imageId }
        val stays = index >= 0 && isPending(filteredQualityItems[index])
        return copy(
            currentIndex = if (stays) index else firstPendingIndex,
            carriedProgress = progress
        )
    }

    fun keepCurrent() = decideCurrent { copy(keptImageIds = keptImageIds + it) }

    fun markCurrentForTrash() = decideCurrent { copy(markedForTrashIds = markedForTrashIds + it) }

    private inline fun decideCurrent(decide: (Long) -> QualityReviewUiState): QualityReviewUiState {
        val item = currentItem?.takeIf(::isPending) ?: return this
        val next = decide(item.image.id)
        val advanced = progress.afterDecision(next.decisions, next::isPending)
        return next.copy(currentIndex = advanced.firstPendingIndex, carriedProgress = advanced)
    }

    val totalCount: Int
        get() = filteredQualityItems.size

    val hasItems: Boolean
        get() = qualityItems.isNotEmpty()

    val hasFilterMatches: Boolean
        get() = filteredQualityItems.isNotEmpty()

    val isFilterActive: Boolean
        get() = reviewScoreMin > DEFAULT_REVIEW_SCORE_MIN || reviewScoreMax < DEFAULT_REVIEW_SCORE_MAX

    val currentItem: ImageQualityItem?
        get() = filteredQualityItems.getOrNull(currentIndex)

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
        get() = !isScanning && !requiresFolderSelection && qualityItems.isEmpty() && error == null

    val hasNoFilterMatches: Boolean
        get() = !isScanning && hasItems && !hasFilterMatches

    val showFullScanProgress: Boolean
        get() = isScanning && !hasFilterMatches

    val showInlineScanProgress: Boolean
        get() = isScanning && hasFilterMatches

    val filteredOutCount: Int
        get() = qualityItems.size - filteredQualityItems.size

    companion object {
        const val DEFAULT_REVIEW_SCORE_MIN = 0
        const val DEFAULT_REVIEW_SCORE_MAX = 100
    }
}

