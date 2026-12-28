package com.duplicatefinder.presentation.screens.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.duplicatefinder.domain.model.ScanPhase
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.domain.repository.GalleryFingerprintProvider
import com.duplicatefinder.domain.repository.ScanResultStore
import com.duplicatefinder.domain.repository.SettingsRepository
import com.duplicatefinder.domain.usecase.FindDuplicatesUseCase
import com.duplicatefinder.domain.usecase.ScanImagesUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScanViewModel @Inject constructor(
    private val scanImagesUseCase: ScanImagesUseCase,
    private val findDuplicatesUseCase: FindDuplicatesUseCase,
    private val settingsRepository: SettingsRepository,
    private val scanResultStore: ScanResultStore,
    private val galleryFingerprintProvider: GalleryFingerprintProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null

    fun startScan() {
        if (scanJob?.isActive == true) return

        scanJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(ScanPhase.LOADING, 0, 0),
                        error = null
                    )
                }

                val scanMode = settingsRepository.scanMode.first()
                val selectedFolders = settingsRepository.scanFolders.first()

                if (selectedFolders.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            scanProgress = ScanProgress(ScanPhase.ERROR, 0, 0),
                            error = "Select at least one folder to scan."
                        )
                    }
                    return@launch
                }

                val threshold = settingsRepository.similarityThreshold.first()
                val fingerprint =
                    galleryFingerprintProvider.getGalleryFingerprint(selectedFolders)

                scanImagesUseCase(scanMode, selectedFolders).collect { (progress, images) ->
                    _uiState.update { it.copy(scanProgress = progress) }

                    if (progress.phase == ScanPhase.COMPLETE) {
                        _uiState.update {
                            it.copy(
                                scanProgress = ScanProgress(ScanPhase.COMPARING, 0, images.size)
                            )
                        }

                        val duplicateGroups = if (images.isEmpty()) {
                            emptyList()
                        } else {
                            findDuplicatesUseCase(images, scanMode, threshold)
                        }

                        scanResultStore.save(
                            duplicateGroups,
                            selectedFolders,
                            scanMode,
                            threshold,
                            fingerprint
                        )

                        val totalDuplicates = duplicateGroups.sumOf { it.imageCount - 1 }
                        val potentialSavings = duplicateGroups.sumOf { it.potentialSavings }
                        val timestamp = System.currentTimeMillis() / 1000

                        settingsRepository.setLastScanSummary(
                            timestamp = timestamp,
                            duplicateCount = totalDuplicates,
                            potentialSavings = potentialSavings
                        )

                        _uiState.update {
                            it.copy(
                                scanProgress = ScanProgress(ScanPhase.COMPLETE, images.size, images.size),
                                duplicateGroups = duplicateGroups,
                                totalDuplicates = totalDuplicates,
                                potentialSavings = potentialSavings
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(ScanPhase.ERROR, 0, 0),
                        error = e.message ?: "Unknown error occurred"
                    )
                }
            }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _uiState.update {
            ScanUiState()
        }
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
    }
}
