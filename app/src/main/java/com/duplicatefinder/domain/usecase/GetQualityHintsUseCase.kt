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
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Relative quality of the images of one duplicate group.
 *
 * Byte-identical copies (same MD5) count as one image and share the hint. An image
 * beats another when its score is clearly higher without a meaningfully smaller
 * resolution, or when it has a clearly larger resolution, the same aspect ratio and
 * a comparable score. A clear difference that fits neither rule is a conflict.
 * HIGHER: beats some image, is never beaten and has no conflict. LOWER: is beaten
 * and beats none. Everything else, including groups with missing data, has no hint.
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
    private val results = ConcurrentHashMap<List<ImageKey>, Map<Long, QualityHint>>()

    operator fun invoke(group: DuplicateGroup): Flow<Map<Long, QualityHint>> = flow {
        emit(hintsFor(group))
    }.flowOn(dispatcher)

    /** Forgets in-memory results so failed analyses are retried. */
    fun clear() = results.clear()

    private suspend fun hintsFor(group: DuplicateGroup): Map<Long, QualityHint> {
        if (group.matchType == MatchType.EXACT) return emptyMap()

        val copies = group.images.groupBy { it.md5Hash ?: "id:${it.id}" }.values.toList()
        if (copies.size < 2) return emptyMap()

        val key = group.images
            .map { ImageKey(it.id, it.size, it.dateModified, it.md5Hash, it.width, it.height) }
            .sortedBy { it.id }
        results[key]?.let { return it }

        return try {
            compare(copies).also { results[key] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private suspend fun compare(copies: List<List<ImageItem>>): Map<Long, QualityHint> {
        if (copies.any { images -> images.first().pixels <= 0L }) return emptyMap()

        val cached = qualityRepository.getCachedQualities(copies.flatten().map { it.id })
        val candidates = copies.map { images ->
            val metrics = images.firstNotNullOfOrNull { cached[it.id]?.metricsFor(it) }
                ?: analyze(images.first())
                ?: return emptyMap()
            val image = images.first()
            Candidate(images, image, ImageQualityScorer.score(image, metrics))
        }

        return buildMap {
            candidates.forEach { candidate ->
                val others = candidates.filter { it !== candidate }
                val beats = others.any { candidate.beats(it) }
                val beaten = others.any { it.beats(candidate) }
                val hint = when {
                    beaten && !beats -> QualityHint.LOWER
                    beats && !beaten && others.none { candidate.conflictsWith(it) } ->
                        QualityHint.HIGHER
                    else -> null
                }
                if (hint != null) candidate.copies.forEach { put(it.id, hint) }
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

    private fun Candidate.beats(other: Candidate): Boolean {
        val scoreGain = score - other.score
        val clearlyBetter = scoreGain >= SCORE_MARGIN &&
            image.pixels >= other.image.pixels * MIN_PIXEL_SHARE
        val clearlyLarger = image.pixels >= other.image.pixels * RESOLUTION_RATIO &&
            abs(image.aspect - other.image.aspect) <= ASPECT_TOLERANCE &&
            scoreGain >= -SCORE_TOLERANCE
        return clearlyBetter || clearlyLarger
    }

    private fun Candidate.conflictsWith(other: Candidate): Boolean {
        if (beats(other) || other.beats(this)) return false
        val largest = max(image.pixels, other.image.pixels)
        val smallest = min(image.pixels, other.image.pixels)
        return abs(score - other.score) >= SCORE_MARGIN || largest >= smallest * RESOLUTION_RATIO
    }

    private val ImageItem.pixels: Long
        get() = if (width > 0 && height > 0) width.toLong() * height else 0L

    /** Orientation independent: long side over short side. */
    private val ImageItem.aspect: Float
        get() = max(width, height).toFloat() / min(width, height)

    private class Candidate(
        val copies: List<ImageItem>,
        val image: ImageItem,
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
        const val SCORE_TOLERANCE = 3f
        const val RESOLUTION_RATIO = 1.5
        const val MIN_PIXEL_SHARE = 0.9
        const val ASPECT_TOLERANCE = 0.02f
    }
}
