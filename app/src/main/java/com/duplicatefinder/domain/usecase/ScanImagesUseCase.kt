package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ImageHashUpdate
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ScanMode
import com.duplicatefinder.domain.model.ScanPhase
import com.duplicatefinder.domain.model.ScanProgress
import com.duplicatefinder.domain.repository.ImageRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

class ScanImagesUseCase @Inject constructor(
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
        scanMode: ScanMode,
        folders: Set<String> = emptySet()
    ): Flow<Pair<ScanProgress, List<ImageItem>>> = channelFlow<Pair<ScanProgress, List<ImageItem>>> {
        send(ScanProgress(ScanPhase.LOADING, 0, 0) to emptyList<ImageItem>())

        // Single lightweight index pass: aggregate counts per file size straight
        // from MediaStore (SIZE column only) instead of materializing every
        // ImageItem just to learn which sizes collide. The summed counts also
        // give the total, so no separate getImageCount() row pass is needed.
        val sizeCounts = imageRepository.getSizeCounts(folders)
        val total = sizeCounts.values.sum()
        val computeSimilar = scanMode == ScanMode.EXACT_AND_SIMILAR

        if (total == 0) {
            send(ScanProgress(ScanPhase.HASHING, 0, 0) to emptyList<ImageItem>())
            send(ScanProgress(ScanPhase.COMPLETE, 0, 0) to emptyList<ImageItem>())
            return@channelFlow
        }

        val finalImages = mutableListOf<ImageItem>()
        val completed = AtomicInteger(0)
        // Hash persistence runs off the critical path; collected here so the scan
        // can await all pending Room writes before reporting completion.
        val saveJobs = mutableListOf<Job>()
        var offset = 0
        // Gallery changes mid-scan shift offsets; never let a photo appear twice,
        // or it would be reported as a duplicate of itself.
        val seenIds = HashSet<Long>()
        while (offset < total) {
            val page = imageRepository.getImagesBatch(
                folders = folders,
                limit = BATCH_SIZE,
                offset = offset
            )
            if (page.isEmpty()) break
            val batch = page.filter { seenIds.add(it.id) }

            val cachedHashes = imageRepository.getCachedHashes(batch.map { it.id })
            val hashedBatch = arrayOfNulls<ImageItem>(batch.size)
            val hashUpdates = arrayOfNulls<ImageHashUpdate>(batch.size)
            val workChannel = Channel<Int>(Channel.BUFFERED)

            val workers = List(hashParallelism()) {
                launch {
                    for (index in workChannel) {
                        val image = batch[index]

                        val cachedHash = cachedHashes[image.id]
                        val cacheValid = cachedHash != null &&
                            cachedHash.dateModified == image.dateModified &&
                            cachedHash.size == image.size

                        val shouldComputeMd5 = (sizeCounts[image.size] ?: 0) > 1

                        val md5 = if (cacheValid && cachedHash!!.md5Hash != null) {
                            cachedHash.md5Hash
                        } else if (shouldComputeMd5) {
                            imageRepository.calculateMd5Hash(image)
                        } else {
                            null
                        }

                        val pHash = if (computeSimilar) {
                            if (cacheValid && cachedHash!!.perceptualHash != null) {
                                cachedHash.perceptualHash
                            } else {
                                imageRepository.calculatePerceptualHash(image)
                            }
                        } else {
                            null
                        }

                        if (md5 != null || pHash != null) {
                            val shouldSave = !cacheValid ||
                                (computeSimilar && cachedHash!!.perceptualHash == null && pHash != null) ||
                                (shouldComputeMd5 && cachedHash!!.md5Hash == null && md5 != null)

                            if (shouldSave) {
                                hashUpdates[index] = ImageHashUpdate(
                                    image = image,
                                    md5Hash = md5,
                                    // Exact scans skip pHash; keep the cached one.
                                    perceptualHash = pHash
                                        ?: cachedHash?.perceptualHash?.takeIf { cacheValid }
                                )
                            }
                        }

                        hashedBatch[index] = image.copy(
                            md5Hash = md5,
                            perceptualHash = pHash
                        )

                        val done = completed.incrementAndGet()
                        if (done % PROGRESS_STEP == 0 || done == total) {
                            trySend(
                                ScanProgress(
                                    phase = ScanPhase.HASHING,
                                    current = done,
                                    total = total,
                                    currentFile = image.name
                                ) to emptyList<ImageItem>()
                            )
                        }
                    }
                }
            }

            batch.indices.forEach { workChannel.send(it) }
            workChannel.close()
            workers.joinAll()

            val updatesToSave = hashUpdates.filterNotNull()
            if (updatesToSave.isNotEmpty()) {
                // Persist in the background so the next batch starts fetching and
                // hashing without blocking on the Room write.
                saveJobs += launch { imageRepository.saveHashes(updatesToSave) }
            }

            val filteredBatch = hashedBatch.filterNotNull().let { items ->
                if (computeSimilar) items else items.filter { it.md5Hash != null }
            }
            finalImages.addAll(filteredBatch)
            offset += page.size
        }

        saveJobs.joinAll()

        send(
            ScanProgress(ScanPhase.COMPLETE, total, total) to finalImages.toList()
        )
    }.flowOn(ioDispatcher)

    companion object {
        private const val PROGRESS_STEP = 20
        private const val BATCH_SIZE = 500

        private fun hashParallelism(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return cores.coerceIn(2, 8)
        }
    }
}
