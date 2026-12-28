package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.OverlayDetection
import com.duplicatefinder.domain.model.OverlayReviewItem
import com.duplicatefinder.domain.model.OverlayScanState
import com.duplicatefinder.domain.model.ScanPhase
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.domain.repository.ImageRepository
import com.duplicatefinder.domain.repository.OverlayModelBundleRepository
import com.duplicatefinder.domain.repository.OverlayRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject

class ScanOverlayCandidatesUseCase @Inject constructor(
    private val imageRepository: ImageRepository,
    private val overlayRepository: OverlayRepository,
    private val overlayModelBundleRepository: OverlayModelBundleRepository
) {
    private var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    constructor(
        imageRepository: ImageRepository,
        overlayRepository: OverlayRepository,
        overlayModelBundleRepository: OverlayModelBundleRepository,
        ioDispatcher: CoroutineDispatcher
    ) : this(imageRepository, overlayRepository, overlayModelBundleRepository) {
        this.ioDispatcher = ioDispatcher
    }


    operator fun invoke(
        folders: Set<String>,
        modelVersion: String = DEFAULT_MODEL_VERSION,
        reviewThreshold: Float = MIN_REVIEW_SCORE
    ): Flow<OverlayScanState> = flow {
        val resolvedModelVersion = overlayModelBundleRepository.getActiveBundleInfo()
            ?.bundleVersion
            ?.takeIf { it.isNotBlank() }
            ?: modelVersion

        emit(
            OverlayScanState(
                progress = ScanProgress(ScanPhase.LOADING, 0, 0),
                items = emptyList(),
                candidateCount = 0,
                scannedCount = 0
            )
        )

        val total = imageRepository.getImageCount(folders)
        emit(
            OverlayScanState(
                progress = ScanProgress(ScanPhase.ANALYZING, 0, total),
                items = emptyList(),
                candidateCount = 0,
                scannedCount = 0
            )
        )

        if (total == 0) {
            emit(
                OverlayScanState(
                    progress = ScanProgress(ScanPhase.COMPLETE, 0, 0),
                    items = emptyList(),
                    candidateCount = 0,
                    scannedCount = 0
                )
            )
            return@flow
        }

        val collectedDetections = mutableListOf<OverlayDetection>()
        var offset = 0

        while (offset < total) {
            val batch = imageRepository.getImagesBatch(
                folders = folders,
                limit = BATCH_SIZE,
                offset = offset
            )
            if (batch.isEmpty()) break

            val cached = overlayRepository.getCachedDetections(
                images = batch,
                modelVersion = resolvedModelVersion
            )

            val missing = batch.filter { it.id !in cached }
            val freshDetections = if (missing.isNotEmpty()) {
                overlayRepository.detectOverlayCandidates(
                    images = missing,
                    modelVersion = resolvedModelVersion
                )
            } else {
                emptyList()
            }
            if (freshDetections.isNotEmpty()) {
                overlayRepository.saveDetections(freshDetections)
            }

            // Only candidates above the review threshold are retained in
            // memory; with 80k+ libraries keeping every below-threshold
            // detection (each holding an ImageItem) would dominate the heap.
            collectedDetections += cached.values.filter { it.refinedScore >= reviewThreshold }
            collectedDetections += freshDetections.filter { it.refinedScore >= reviewThreshold }

            val candidates = buildReviewItems(
                detections = collectedDetections,
                reviewThreshold = reviewThreshold
            )

            val scannedCount = (offset + batch.size).coerceAtMost(total)
            emit(
                OverlayScanState(
                    progress = ScanProgress(
                        phase = ScanPhase.ANALYZING,
                        current = scannedCount,
                        total = total
                    ),
                    items = candidates,
                    candidateCount = candidates.size,
                    scannedCount = scannedCount
                )
            )

            offset += batch.size
        }

        val finalItems = buildReviewItems(
            detections = collectedDetections,
            reviewThreshold = reviewThreshold
        )
        emit(
            OverlayScanState(
                progress = ScanProgress(ScanPhase.COMPLETE, total, total),
                items = finalItems,
                candidateCount = finalItems.size,
                scannedCount = total
            )
        )
    }.flowOn(ioDispatcher)

    private fun buildReviewItems(
        detections: List<OverlayDetection>,
        reviewThreshold: Float
    ): List<OverlayReviewItem> {
        return detections
            .asSequence()
            .filter { it.refinedScore >= reviewThreshold }
            .map { detection ->
                OverlayReviewItem(
                    image = detection.image,
                    detection = detection,
                    rankScore = detection.refinedScore
                )
            }
            .sortedWith(
                compareByDescending<OverlayReviewItem> { it.rankScore }
                    .thenByDescending { it.detection.overlayCoverageRatio }
                    .thenBy { it.image.id }
            )
            .toList()
    }

    companion object {
        private const val BATCH_SIZE = 200
        /** Lowest score kept in memory, and therefore the floor of the review filter. */
        const val MIN_REVIEW_SCORE = 0.6f
        private const val DEFAULT_MODEL_VERSION = "overlay-bundle-v1"
    }
}
