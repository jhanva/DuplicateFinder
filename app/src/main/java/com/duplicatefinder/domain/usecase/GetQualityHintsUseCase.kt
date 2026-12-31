package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.CachedImageQuality
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.model.ImageQualityUpdate
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.domain.repository.QualityRepository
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
import java.util.TreeMap
import javax.inject.Inject

/**
 * Relative quality of the images of one duplicate group.
 *
 * Byte-identical copies (same MD5) count as one image and share the hint. An image
 * beats another only when its score is clearly higher and its resolution is not
 * meaningfully smaller; more pixels alone never win, since they may be upscaling.
 * Two images conflict when the sharper one is meaningfully smaller, or when their
 * scores are comparable but one has a clearly larger resolution.
 * HIGHER: beats some image and is never beaten. LOWER: is beaten and beats none.
 * An image with any conflict, or in a group with missing data, has no hint.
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
        if (copies.any { images -> images.first().pixels <= 0L }) return emptyMap()

        val cached = qualityRepository.getCachedQualities(copies.flatten().map { it.id })
        val context = currentCoroutineContext()
        val candidates = copies.map { images ->
            context.ensureActive()
            val metrics = images.firstNotNullOfOrNull { cached[it.id]?.metricsFor(it) }
                ?: analyze(images.first())
                ?: return emptyMap()
            val image = images.first()
            Candidate(images, image.pixels, ImageQualityScorer.score(image, metrics))
        }

        return rank(candidates)
    }

    /**
     * Applies the pairwise rules in O(n log n). Walking candidates by score, the others
     * split into clearly lower, comparable and clearly higher, and only the extreme
     * resolutions of each part decide.
     */
    private suspend fun rank(candidates: List<Candidate>): Map<Long, QualityHint> {
        val context = currentCoroutineContext()
        val sorted = candidates.sortedBy { it.score }
        val smallestFrom = LongArray(sorted.size + 1) { Long.MAX_VALUE }
        val largestFrom = LongArray(sorted.size + 1)
        for (i in sorted.indices.reversed()) {
            smallestFrom[i] = minOf(smallestFrom[i + 1], sorted[i].pixels)
            largestFrom[i] = maxOf(largestFrom[i + 1], sorted[i].pixels)
        }

        val comparable = TreeMap<Long, Int>()
        var smallestBelow = Long.MAX_VALUE
        var largestBelow = 0L
        var lower = 0
        var higher = 0
        return buildMap {
            for (candidate in sorted) {
                context.ensureActive()
                while (higher < sorted.size &&
                    sorted[higher].score - candidate.score < SCORE_MARGIN
                ) {
                    comparable.merge(sorted[higher++].pixels, 1, Int::plus)
                }
                while (candidate.score - sorted[lower].score >= SCORE_MARGIN) {
                    val pixels = sorted[lower++].pixels
                    smallestBelow = minOf(smallestBelow, pixels)
                    largestBelow = maxOf(largestBelow, pixels)
                    comparable.merge(pixels, -1) { a, b -> (a + b).takeIf { it > 0 } }
                }

                val pixels = candidate.pixels
                val conflict =
                    smallestFrom[higher] < pixels * MIN_PIXEL_SHARE ||
                        pixels < largestBelow * MIN_PIXEL_SHARE ||
                        comparable.lastKey() >= pixels * RESOLUTION_RATIO ||
                        pixels >= comparable.firstKey() * RESOLUTION_RATIO
                if (conflict) continue

                val beaten = higher < sorted.size &&
                    largestFrom[higher] >= pixels * MIN_PIXEL_SHARE
                val beats = lower > 0 && pixels >= smallestBelow * MIN_PIXEL_SHARE
                if (beaten == beats) continue
                val hint = if (beats) QualityHint.HIGHER else QualityHint.LOWER
                candidate.copies.forEach { put(it.id, hint) }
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

    private val ImageItem.pixels: Long
        get() = if (width > 0 && height > 0) width.toLong() * height else 0L

    private class Candidate(
        val copies: List<ImageItem>,
        val pixels: Long,
        val score: Float
    )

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
        const val SCORE_MARGIN = 8f
        const val RESOLUTION_RATIO = 1.5
        const val MIN_PIXEL_SHARE = 0.9
        const val MAX_CACHED_IMAGES = 5_000
    }
}
