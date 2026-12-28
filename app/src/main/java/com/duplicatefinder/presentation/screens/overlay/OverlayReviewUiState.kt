package com.duplicatefinder.presentation.screens.overlay

import android.content.IntentSender
import com.duplicatefinder.domain.model.OverlayReviewItem
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.presentation.screens.review.FilteredQueue
import com.duplicatefinder.presentation.screens.review.ReviewProgress
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.plus

data class OverlayReviewUiState(
    val isScanning: Boolean = false,
    val isApplyingBatch: Boolean = false,
    val isPaused: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress.initial(),
    val overlayItems: List<OverlayReviewItem> = emptyList(),
    val minOverlayScore: Float = DEFAULT_MIN_OVERLAY_SCORE,
    val maxOverlayScore: Float = DEFAULT_MAX_OVERLAY_SCORE,
    val currentIndex: Int = -1,
    val keptImageIds: PersistentSet<Long> = persistentHashSetOf(),
    val markedForTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val movedToTrashIds: PersistentSet<Long> = persistentHashSetOf(),
    val editedInGalleryIds: PersistentSet<Long> = persistentHashSetOf(),
    val pendingBatchIds: Set<Long> = emptySet(),
    val pendingDeleteIntentSender: IntentSender? = null,
    val externalEditSession: OverlayExternalEditSession? = null,
    val pendingExternalEditRequest: SamsungGalleryLaunchRequest? = null,
    val canOpenInSamsungGallery: Boolean = false,
    val samsungGalleryHelperText: String? = null,
    val requiresFolderSelection: Boolean = false,
    val error: String? = null,
    private val filteredQueue: FilteredQueue<OverlayReviewItem> = FilteredQueue(),
    private val carriedProgress: ReviewProgress<OverlayReviewItem> = ReviewProgress.none()
) {
    val filteredOverlayItems: List<OverlayReviewItem> =
        filteredQueue.get(overlayItems, minOverlayScore to maxOverlayScore) { all ->
            all.filter { it.rankScore in minOverlayScore..maxOverlayScore }
                .sortedByDescending { it.rankScore }
        }

    private fun isPending(item: OverlayReviewItem): Boolean {
        val id = item.image.id
        return id !in keptImageIds &&
            id !in markedForTrashIds &&
            id !in movedToTrashIds &&
            id !in editedInGalleryIds
    }

    private val decisions: List<Set<Long>>
        get() = listOf(keptImageIds, markedForTrashIds, movedToTrashIds, editedInGalleryIds)

    private val progress: ReviewProgress<OverlayReviewItem> by lazy {
        carriedProgress.takeIf { it.isFor(filteredOverlayItems, decisions) }
            ?: ReviewProgress.of(filteredOverlayItems, decisions, ::isPending)
    }

    val firstPendingIndex: Int
        get() = progress.firstPendingIndex

    fun atFirstPending() = copy(currentIndex = firstPendingIndex, carriedProgress = progress)

    /** Stays on [imageId] while it is pending, otherwise goes to the first pending item. */
    fun keeping(imageId: Long?): OverlayReviewUiState {
        val index = filteredOverlayItems.indexOfFirst { it.image.id == imageId }
        val stays = index >= 0 && isPending(filteredOverlayItems[index])
        return copy(
            currentIndex = if (stays) index else firstPendingIndex,
            carriedProgress = progress
        )
    }

    fun keepCurrent() = decideCurrent { copy(keptImageIds = keptImageIds + it) }

    fun markCurrentForTrash() = decideCurrent { copy(markedForTrashIds = markedForTrashIds + it) }

    private inline fun decideCurrent(decide: (Long) -> OverlayReviewUiState): OverlayReviewUiState {
        val item = currentItem?.takeIf(::isPending) ?: return this
        val next = decide(item.image.id)
        val advanced = progress.afterDecision(next.decisions, next::isPending)
        return next.copy(currentIndex = advanced.firstPendingIndex, carriedProgress = advanced)
    }

    val totalCount: Int
        get() = filteredOverlayItems.size

    val hasItems: Boolean
        get() = overlayItems.isNotEmpty()

    val hasFilterMatches: Boolean
        get() = filteredOverlayItems.isNotEmpty()

    val currentItem: OverlayReviewItem?
        get() = filteredOverlayItems.getOrNull(currentIndex)

    val reviewedCount: Int
        get() = progress.reviewedCount

    val pendingBatchCount: Int
        get() = markedForTrashIds.size

    val keptCount: Int
        get() = keptImageIds.size

    val movedToTrashCount: Int
        get() = movedToTrashIds.size

    val editedInGalleryCount: Int
        get() = editedInGalleryIds.size

    val isReviewComplete: Boolean
        get() = !isScanning && hasFilterMatches && currentItem == null

    val hasNoResults: Boolean
        get() = !isScanning && !requiresFolderSelection && overlayItems.isEmpty() && error == null

    val hasNoFilterMatches: Boolean
        get() = !isScanning && hasItems && !hasFilterMatches

    val showFullScanProgress: Boolean
        get() = isScanning && !hasFilterMatches

    val showInlineScanProgress: Boolean
        get() = isScanning && hasFilterMatches

    val filteredOutCount: Int
        get() = overlayItems.size - filteredOverlayItems.size

    companion object {
        const val DEFAULT_MIN_OVERLAY_SCORE = 0f
        const val DEFAULT_MAX_OVERLAY_SCORE = 1f
    }
}
