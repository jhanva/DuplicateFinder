package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.CachedImageQuality
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.model.ImageQualityUpdate
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.domain.repository.QualityRepository
import com.duplicatefinder.domain.usecase.VisualQualityPreference.Version
import com.duplicatefinder.util.image.ImageQualityScorer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/**
 * Relative quality of the images of one duplicate group, following [VisualQualityPreference].
 *
 * Byte-identical copies (same MD5) count as one image and share the hint. Exact groups and
 * groups with missing data have no hints.
 */
class GetQualityHintsUseCase @Inject constructor(
    private val qualityRepository: QualityRepository
) {
    private var dispatcher: CoroutineDispatcher = Dispatchers.Default

    constructor(
        qualityRepository: QualityRepository,
        dispatcher: CoroutineDispatcher
    ) : this(qualityRepository) {
        this.dispatcher = dispatcher
    }

    private val permits = Semaphore(MAX_CONCURRENT_ANALYSES)
    private val results =
        LinkedHashMap<List<ImageKey>, Map<Long, QualityHint>>(16, 0.75f, true)
    private var cachedImages = 0

    operator fun invoke(group: DuplicateGroup): Flow<Map<Long, QualityHint>> = flow {
        emit(hintsFor(group))
    }.flowOn(dispatcher)

    /** Forgets in-memory results so failed analyses are retried. */
    fun clear() = synchronized(results) {
        results.clear()
        cachedImages = 0
    }

    /** Least recently used groups are dropped; the bound counts images, not groups. */
    private fun remember(key: List<ImageKey>, hints: Map<Long, QualityHint>) =
        synchronized(results) {
            if (key.size > MAX_CACHED_IMAGES) return@synchronized
            if (results.put(key, hints) == null) cachedImages += key.size
            val eldest = results.keys.iterator()
            while (cachedImages > MAX_CACHED_IMAGES) {
                cachedImages -= eldest.next().size
                eldest.remove()
            }
        }

    private suspend fun hintsFor(group: DuplicateGroup): Map<Long, QualityHint> {
        if (group.matchType == MatchType.EXACT) return emptyMap()

        val copies = group.images.groupBy { it.md5Hash ?: "id:${it.id}" }.values.toList()
        if (copies.size < 2) return emptyMap()

        val key = group.images
            .map { ImageKey(it.id, it.size, it.dateModified, it.md5Hash, it.width, it.height) }
            .sortedBy { it.id }
        synchronized(results) { results[key] }?.let { return it }

        return try {
            compare(copies).also { remember(key, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private suspend fun compare(copies: List<List<ImageItem>>): Map<Long, QualityHint> {
        if (copies.any { it.first().width <= 0 || it.first().height <= 0 }) return emptyMap()

        val cached = qualityRepository.getCachedQualities(copies.flatten().map { it.id })
        val context = currentCoroutineContext()
        val versions = copies.map { images ->
            context.ensureActive()
            val metrics = images.firstNotNullOfOrNull { cached[it.id]?.metricsFor(it) }
                ?: analyze(images.first())
                ?: return emptyMap()
            val image = images.first()
            Version(image, metrics, ImageQualityScorer.score(image, metrics))
        }

        context.ensureActive()
        val hints = VisualQualityPreference.extremes(versions)
        return buildMap {
            versions.forEachIndexed { index, version ->
                val hint = hints[version] ?: return@forEachIndexed
                copies[index].forEach { put(it.id, hint) }
            }
        }
    }

    private suspend fun analyze(image: ImageItem): ImageQualityMetrics? = permits.withPermit {
        currentCoroutineContext().ensureActive()
        qualityRepository.calculateQualityMetrics(image)?.also { metrics ->
            qualityRepository.saveQualityScores(
                listOf(
                    ImageQualityUpdate(
                        image = image,
                        qualityScore = ImageQualityScorer.score(image, metrics),
                        sharpness = metrics.sharpness,
                        detailDensity = metrics.detailDensity,
                        blockiness = metrics.blockiness
                    )
                )
            )
        }
    }

    private fun CachedImageQuality.metricsFor(image: ImageItem): ImageQualityMetrics? =
        if (size == image.size && dateModified == image.dateModified) {
            ImageQualityMetrics(sharpness, detailDensity, blockiness)
        } else {
            null
        }

    private data class ImageKey(
        val id: Long,
        val size: Long,
        val dateModified: Long,
        val md5: String?,
        val width: Int,
        val height: Int
    )

    private companion object {
        const val MAX_CONCURRENT_ANALYSES = 2
        const val MAX_CACHED_IMAGES = 5_000
    }
}
