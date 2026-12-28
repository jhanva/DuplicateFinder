package com.duplicatefinder.data.repository

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.os.Build
import com.duplicatefinder.data.local.db.dao.ImageHashDao
import com.duplicatefinder.data.local.db.entities.ImageHashEntity
import com.duplicatefinder.data.media.MediaStoreDataSource
import com.duplicatefinder.domain.model.CachedImageHashes
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.FilterCriteria
import com.duplicatefinder.domain.model.ImageHashUpdate
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.UserConfirmationRequiredException
import com.duplicatefinder.domain.repository.ImageRepository
import com.duplicatefinder.util.hash.MD5HashCalculator
import com.duplicatefinder.util.hash.PerceptualHashCalculator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImageRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaStoreDataSource: MediaStoreDataSource,
    private val imageHashDao: ImageHashDao,
    private val md5HashCalculator: MD5HashCalculator,
    private val perceptualHashCalculator: PerceptualHashCalculator
) : ImageRepository {

    private val contentResolver: ContentResolver = context.contentResolver

    override suspend fun getAllImages(folders: Set<String>): List<ImageItem> {
        return mediaStoreDataSource.getAllImages(folders)
    }

    override suspend fun getImagesBatch(
        folders: Set<String>,
        limit: Int,
        offset: Int
    ): List<ImageItem> {
        return mediaStoreDataSource.getImagesBatch(folders, limit, offset)
    }

    override suspend fun getImageById(id: Long): ImageItem? {
        return mediaStoreDataSource.getImageById(id)
    }

    override suspend fun getImagesByIds(ids: List<Long>): List<ImageItem> {
        return mediaStoreDataSource.getImagesByIds(ids)
    }

    override suspend fun calculateMd5Hash(image: ImageItem): String? {
        return md5HashCalculator.calculate(image.uri)
    }

    override suspend fun calculatePerceptualHash(image: ImageItem): String? {
        return perceptualHashCalculator.calculate(image.uri)
    }

    override suspend fun getCachedHashes(
        imageIds: List<Long>
    ): Map<Long, CachedImageHashes> {
        if (imageIds.isEmpty()) return emptyMap()

        val result = mutableMapOf<Long, CachedImageHashes>()

        imageIds.chunked(HASH_QUERY_BATCH_SIZE).forEach { batch ->
            imageHashDao.getByImageIds(batch).forEach { entity ->
                result[entity.imageId] = CachedImageHashes(
                    md5Hash = entity.md5Hash.ifBlank { null },
                    perceptualHash = entity.perceptualHash,
                    dateModified = entity.dateModified,
                    size = entity.size
                )
            }
        }

        return result
    }

    override suspend fun saveHash(image: ImageItem, md5Hash: String?, perceptualHash: String?) {
        val entity = ImageHashEntity(
            imageId = image.id,
            path = image.path,
            md5Hash = md5Hash ?: "",
            perceptualHash = perceptualHash,
            dateModified = image.dateModified,
            size = image.size
        )

        imageHashDao.insert(entity)
    }

    override suspend fun saveHashes(updates: List<ImageHashUpdate>) {
        if (updates.isEmpty()) return

        val entities = updates.map { update ->
            ImageHashEntity(
                imageId = update.image.id,
                path = update.image.path,
                md5Hash = update.md5Hash ?: "",
                perceptualHash = update.perceptualHash,
                dateModified = update.image.dateModified,
                size = update.image.size
            )
        }

        imageHashDao.insertAll(entities)
    }

    override suspend fun findExactDuplicates(images: List<ImageItem>): List<DuplicateGroup> =
        withContext(Dispatchers.Default) {
            val imagesBySize = images.groupBy { it.size }
                .filter { it.value.size >= 2 }

            val duplicateGroups = mutableListOf<DuplicateGroup>()

            imagesBySize.forEach { (_, sameSize) ->
                val imagesByHash = sameSize
                    .filter { it.md5Hash != null }
                    .groupBy { it.md5Hash!! }
                    .filter { it.value.size >= 2 }

                imagesByHash.forEach { (_, duplicates) ->
                    duplicateGroups.add(newGroup(duplicates, MatchType.EXACT, similarityScore = 1.0f))
                }
            }

            duplicateGroups
        }

    override suspend fun findSimilarImages(
        images: List<ImageItem>,
        threshold: Float
    ): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        data class PHashEntry(
            val image: ImageItem,
            val hash: Long,
            val hashBits: Int
        )

        val entries = images.mapNotNull { image ->
            val hashString = image.perceptualHash ?: return@mapNotNull null
            val hash = PerceptualHashCalculator.toLong(hashString) ?: return@mapNotNull null
            PHashEntry(image = image, hash = hash, hashBits = hashString.length)
        }

        if (entries.size < 2) return@withContext emptyList()

        val hashBits = entries.first().hashBits
        val filtered = entries.filter { it.hashBits == hashBits }
        if (filtered.size < 2) return@withContext emptyList()

        val maxDistance = maxMatchingDistance(threshold, hashBits)
        val masks = bandMasks(maxDistance, hashBits)
        // One bucket map per band, keyed by the hash bits inside that band.
        val buckets = masks.map { HashMap<Long, MutableList<Int>>() }

        filtered.forEachIndexed { index, entry ->
            masks.forEachIndexed { band, mask ->
                buckets[band].getOrPut(entry.hash and mask) { mutableListOf() }.add(index)
            }
        }

        val processed = BooleanArray(filtered.size)
        val seen = IntArray(filtered.size)
        var stamp = 1
        val duplicateGroups = mutableListOf<DuplicateGroup>()

        fun considerCandidate(baseIndex: Int, candidateIndex: Int, baseHash: Long, similar: MutableList<Int>) {
            if (candidateIndex <= baseIndex) return
            if (processed[candidateIndex]) return
            if (seen[candidateIndex] == stamp) return
            seen[candidateIndex] = stamp

            val distance = PerceptualHashCalculator.hammingDistance(
                baseHash,
                filtered[candidateIndex].hash
            )
            if (distance <= maxDistance) {
                similar.add(candidateIndex)
            }
        }

        for (i in filtered.indices) {
            if (processed[i]) continue

            val baseHash = filtered[i].hash
            stamp++
            if (stamp == Int.MAX_VALUE) {
                seen.fill(0)
                stamp = 1
            }

            val similarIndices = mutableListOf(i)

            masks.forEachIndexed { band, mask ->
                buckets[band][baseHash and mask]?.forEach { j ->
                    considerCandidate(i, j, baseHash, similarIndices)
                }
            }

            if (similarIndices.size >= 2) {
                similarIndices.forEach { processed[it] = true }

                val hashes = LongArray(similarIndices.size) { filtered[similarIndices[it]].hash }

                duplicateGroups.add(
                    newGroup(
                        images = similarIndices.map { filtered[it].image },
                        matchType = MatchType.SIMILAR,
                        similarityScore = averagePairSimilarity(hashes, hashBits)
                    )
                )
            }
        }

        duplicateGroups
    }

    private fun newGroup(
        images: List<ImageItem>,
        matchType: MatchType,
        similarityScore: Float
    ): DuplicateGroup = DuplicateGroup(
        id = UUID.randomUUID().toString(),
        images = emptyList(),
        matchType = matchType,
        similarityScore = similarityScore,
        totalSize = 0L,
        potentialSavings = 0L
    ).withImages(images)

    override suspend fun applyFilter(
        groups: List<DuplicateGroup>,
        criteria: FilterCriteria
    ): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        if (!criteria.hasActiveFilters) return@withContext groups

        groups.mapNotNull { group ->
            val filteredImages = group.images.filter { image ->
                val folderMatch = criteria.folders.isEmpty() ||
                        criteria.folders.any { image.path.contains(it) }

                val dateMatch = criteria.dateRange == null ||
                        (image.dateModified >= criteria.dateRange.startDate &&
                                image.dateModified <= criteria.dateRange.endDate)

                val sizeMatch = (criteria.minSize == null || image.size >= criteria.minSize) &&
                        (criteria.maxSize == null || image.size <= criteria.maxSize)

                val typeMatch = criteria.mimeTypes.isEmpty() ||
                        criteria.mimeTypes.any { image.mimeType.contains(it, true) }

                folderMatch && dateMatch && sizeMatch && typeMatch
            }

            if (filteredImages.size >= 2) group.withImages(filteredImages) else null
        }.filter { criteria.matchTypes.contains(it.matchType) }
    }

    override suspend fun deleteImages(images: List<ImageItem>): Result<Int> =
        withContext(Dispatchers.IO) {
            try {
                var deletedCount = 0
                var failedCount = 0
                var lastError: Exception? = null

                images.forEach { image ->
                    try {
                        val result = contentResolver.delete(image.uri, null, null)
                        if (result > 0) {
                            imageHashDao.deleteByImageId(image.id)
                            deletedCount++
                        } else {
                            failedCount++
                        }
                    } catch (securityException: SecurityException) {
                        failedCount++
                        lastError = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            securityException is RecoverableSecurityException
                        ) {
                            UserConfirmationRequiredException(
                                intentSender = securityException.userAction.actionIntent.intentSender,
                                message = "Deletion requires user confirmation."
                            )
                        } else {
                            securityException
                        }
                    } catch (e: Exception) {
                        failedCount++
                        lastError = e
                    }
                }

                if (deletedCount == 0 && failedCount > 0) {
                    Result.failure(
                        lastError ?: IOException("Failed to delete ${images.size} image(s).")
                    )
                } else {
                    Result.success(deletedCount)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun getFolders(): List<String> {
        return mediaStoreDataSource.getFolders()
    }

    override suspend fun getImageCount(folders: Set<String>): Int {
        return mediaStoreDataSource.getImageCount(folders)
    }

    override suspend fun getSizeCounts(folders: Set<String>): Map<Long, Int> {
        return mediaStoreDataSource.getSizeCounts(folders)
    }
}

private const val HASH_QUERY_BATCH_SIZE = 900
