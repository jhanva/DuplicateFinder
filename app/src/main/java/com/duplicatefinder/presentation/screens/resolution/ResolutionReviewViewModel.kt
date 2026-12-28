package com.duplicatefinder.presentation.screens.resolution

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.duplicatefinder.domain.model.ResolutionReviewItem
import com.duplicatefinder.domain.model.ScanPhase
import com.duplicatefinder.domain.model.UserConfirmationRequiredException
import com.duplicatefinder.domain.repository.ImageRepository
import com.duplicatefinder.domain.repository.SettingsRepository
import com.duplicatefinder.domain.usecase.MoveToTrashUseCase
import com.duplicatefinder.domain.usecase.ScanResolutionImagesUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ResolutionReviewViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val imageRepository: ImageRepository,
    private val scanResolutionImagesUseCase: ScanResolutionImagesUseCase,
    private val moveToTrashUseCase: MoveToTrashUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(ResolutionReviewUiState())
    val uiState: StateFlow<ResolutionReviewUiState> = _uiState.asStateFlow()

    // Screen recreation calls startReview again; only an attempt that left nothing to lose can rerun.
    private var canStartReview = true

    fun startReview() {
        if (!canStartReview) return
        canStartReview = false

        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isScanning = true,
                        isPaused = false,
                        error = null,
                        requiresFolderSelection = false,
                        resolutionItems = emptyList(),
                        reviewMegapixelMin = ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MIN,
                        reviewMegapixelMax = ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MAX,
                        currentIndex = -1,
                        keptImageIds = emptySet(),
                        markedForTrashIds = emptySet(),
                        movedToTrashIds = emptySet(),
                        pendingBatchIds = emptySet(),
                        pendingDeleteIntentSender = null
                    )
                }

                val selectedFolders = settingsRepository.scanFolders.first()
                if (selectedFolders.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            requiresFolderSelection = true,
                            scanProgress = it.scanProgress.copy(phase = ScanPhase.ERROR),
                            error = "Select at least one folder from Home before starting resolution review."
                        )
                    }
                    canStartReview = true
                    return@launch
                }

                scanResolutionImagesUseCase(selectedFolders).collect { scanState ->
                    _uiState.update { current ->
                        val isComplete = scanState.progress.phase == ScanPhase.COMPLETE
                        val hasItems = scanState.items.isNotEmpty()

                        if (hasItems) {
                            val isFirstItems = current.resolutionItems.isEmpty()
                            val reviewMin: Float
                            val reviewMax: Float
                            if (isFirstItems) {
                                val sliderMax = maxOf(
                                    ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MAX,
                                    scanState.items.maxOfOrNull { it.megapixels }
                                        ?: ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MAX
                                )
                                reviewMin = ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MIN
                                reviewMax = minOf(
                                    ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MAX,
                                    sliderMax
                                )
                            } else {
                                reviewMin = current.reviewMegapixelMin
                                reviewMax = current.reviewMegapixelMax
                            }

                            val updated = current.copy(
                                isScanning = !isComplete,
                                scanProgress = scanState.progress,
                                resolutionItems = scanState.items,
                                reviewMegapixelMin = reviewMin,
                                reviewMegapixelMax = reviewMax,
                                error = null
                            )
                            updated.copy(
                                currentIndex = updated.indexKeeping(current.currentItem?.image?.id)
                            )
                        } else {
                            current.copy(
                                isScanning = !isComplete,
                                scanProgress = scanState.progress
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                canStartReview = _uiState.value.resolutionItems.isEmpty()
                _uiState.update { it.copy(isScanning = false) }
                throw e
            } catch (e: Exception) {
                canStartReview = _uiState.value.resolutionItems.isEmpty()
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        error = e.message ?: "Failed to review image resolution."
                    )
                }
            }
        }
    }

    fun keepCurrent() {
        val state = _uiState.value
        if (state.isPaused) return
        val current = state.currentItem ?: return

        _uiState.update {
            val decided = it.copy(keptImageIds = it.keptImageIds + current.image.id)
            decided.copy(currentIndex = decided.firstPendingIndex)
        }
    }

    fun markCurrentForTrash() {
        val state = _uiState.value
        if (state.isPaused) return
        val current = state.currentItem ?: return

        _uiState.update {
            val decided = it.copy(markedForTrashIds = it.markedForTrashIds + current.image.id)
            decided.copy(currentIndex = decided.firstPendingIndex)
        }
    }

    fun updateReviewMegapixelRange(minMegapixels: Float, maxMegapixels: Float) {
        _uiState.update { state ->
            val sliderMax = state.sliderMegapixelMax
            val normalizedMin = normalizeMegapixels(minMegapixels).coerceIn(
                ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MIN,
                sliderMax
            )
            val normalizedMax = normalizeMegapixels(maxMegapixels).coerceIn(
                ResolutionReviewUiState.DEFAULT_REVIEW_MEGAPIXEL_MIN,
                sliderMax
            )
            val rangeMin = minOf(normalizedMin, normalizedMax)
            val rangeMax = maxOf(normalizedMin, normalizedMax)
            val updated = state.copy(reviewMegapixelMin = rangeMin, reviewMegapixelMax = rangeMax)
            updated.copy(currentIndex = updated.firstPendingIndex)
        }
    }

    fun pauseReview() {
        _uiState.update { it.copy(isPaused = true) }
    }

    fun resumeReview() {
        _uiState.update { it.copy(isPaused = false) }
    }

    fun applyBatchToTrash() {
        val ids = _uiState.value.markedForTrashIds
        if (ids.isEmpty()) return
        applyBatchToTrash(ids)
    }

    fun onDeleteConfirmationResult(granted: Boolean) {
        val pendingIds = _uiState.value.pendingBatchIds
        _uiState.update { it.copy(pendingDeleteIntentSender = null) }

        if (!granted) {
            _uiState.update {
                it.copy(
                    isApplyingBatch = false,
                    pendingBatchIds = emptySet(),
                    error = "Storage permission was not granted. Batch move was canceled."
                )
            }
            return
        }

        if (pendingIds.isNotEmpty()) {
            applyBatchToTrash(pendingIds)
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun applyBatchToTrash(ids: Set<Long>) {
        viewModelScope.launch {
            val images = _uiState.value.resolutionItems
                .filter { it.image.id in ids }
                .map { it.image }

            if (images.isEmpty()) return@launch

            _uiState.update { it.copy(isApplyingBatch = true, error = null, pendingBatchIds = ids) }

            val result = moveToTrashUseCase(images)
            result.onSuccess {
                val moved = resolveMovedIds(ids)

                _uiState.update { current ->
                    current
                        .withMovedToTrash(moved)
                        .copy(
                            isApplyingBatch = false,
                            pendingBatchIds = emptySet(),
                            error = if (moved.size < ids.size) {
                                "Only ${moved.size} of ${ids.size} images were moved to trash."
                            } else {
                                null
                            }
                        )
                }
            }

            result.onFailure { error ->
                if (error is CancellationException) {
                    _uiState.update { it.copy(isApplyingBatch = false, pendingBatchIds = emptySet()) }
                    throw error
                }
                val moved = resolveMovedIds(ids)
                if (error is UserConfirmationRequiredException) {
                    val pendingIds = ids - moved
                    _uiState.update { current ->
                        current
                            .withMovedToTrash(moved)
                            .copy(
                                isApplyingBatch = false,
                                pendingBatchIds = pendingIds,
                                pendingDeleteIntentSender = if (pendingIds.isNotEmpty()) {
                                    error.intentSender
                                } else {
                                    null
                                }
                            )
                    }
                } else {
                    _uiState.update { current ->
                        current
                            .withMovedToTrash(moved)
                            .copy(
                                isApplyingBatch = false,
                                pendingBatchIds = emptySet(),
                                error = "Failed to move images to trash."
                            )
                    }
                }
            }
        }
    }

    private suspend fun resolveMovedIds(ids: Set<Long>): Set<Long> {
        if (ids.isEmpty()) return emptySet()
        val remaining = imageRepository.getImagesByIds(ids.toList()).map { it.id }.toSet()
        return ids - remaining
    }

    private fun ResolutionReviewUiState.withMovedToTrash(moved: Set<Long>): ResolutionReviewUiState {
        if (moved.isEmpty()) return this
        val marked = markedForTrashIds - moved
        val movedSet = movedToTrashIds + moved
        val updated = copy(markedForTrashIds = marked, movedToTrashIds = movedSet)
        return updated.copy(currentIndex = updated.indexKeeping(currentItem?.image?.id))
    }

    private fun normalizeMegapixels(value: Float): Float {
        return (value * 10f).roundToInt() / 10f
    }
}
