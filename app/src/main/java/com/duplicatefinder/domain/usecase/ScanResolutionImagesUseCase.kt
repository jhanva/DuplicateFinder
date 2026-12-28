package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ResolutionReviewItem
import com.duplicatefinder.domain.model.ResolutionScanState
import com.duplicatefinder.domain.model.ScanPhase
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.domain.repository.ImageRepository
import com.duplicatefinder.util.collection.mergeSorted
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject

class ScanResolutionImagesUseCase @Inject constructor(
    private val imageRepository: ImageRepository
) {
    private var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    constructor(
        imageRepository: ImageRepository,
        ioDispatcher: CoroutineDispatcher
    ) : this(imageRepository) {
        this.ioDispatcher = ioDispatcher
    }


    operator fun invoke(
        folders: Set<String>
    ): Flow<ResolutionScanState> = flow {
        emit(
            ResolutionScanState(
                progress = ScanProgress(ScanPhase.LOADING, 0, 0),
                items = emptyList()
            )
        )

        val total = imageRepository.getImageCount(folders)
        emit(
            ResolutionScanState(
                progress = ScanProgress(ScanPhase.ANALYZING, 0, total),
                items = emptyList()
            )
        )

        if (total == 0) {
            emit(
                ResolutionScanState(
                    progress = ScanProgress(ScanPhase.COMPLETE, 0, 0),
                    items = emptyList()
                )
            )
            return@flow
        }

        var sortedItems = emptyList<ResolutionReviewItem>()
        val order = compareBy<ResolutionReviewItem> { it.pixelCount }
        val seenIds = HashSet<Long>()
        var offset = 0
        var processed = 0

        while (offset < total) {
            val page = imageRepository.getImagesBatch(
                folders = folders,
                limit = BATCH_SIZE,
                offset = offset
            )
            if (page.isEmpty()) break
            val batch = page.filter { seenIds.add(it.id) }

            val batchItems = ArrayList<ResolutionReviewItem>(batch.size)
            batch.forEach { image ->
                ResolutionReviewItem.from(image)?.let { item ->
                    batchItems.add(item)
                }
                processed += 1

                if (processed % PROGRESS_STEP == 0 || processed == total) {
                    emit(
                        ResolutionScanState(
                            progress = ScanProgress(
                                phase = ScanPhase.ANALYZING,
                                current = processed,
                                total = total,
                                currentFile = image.name
                            ),
                            items = emptyList()
                        )
                    )
                }
            }

            sortedItems = mergeSorted(sortedItems, batchItems, order)
            emit(
                ResolutionScanState(
                    progress = ScanProgress(
                        phase = ScanPhase.ANALYZING,
                        current = processed,
                        total = total
                    ),
                    items = sortedItems
                )
            )

            offset += page.size
        }

        emit(
            ResolutionScanState(
                progress = ScanProgress(ScanPhase.COMPLETE, processed, total),
                items = sortedItems
            )
        )
    }.flowOn(ioDispatcher)

    companion object {
        private const val BATCH_SIZE = 500
        private const val PROGRESS_STEP = 20
    }
}
