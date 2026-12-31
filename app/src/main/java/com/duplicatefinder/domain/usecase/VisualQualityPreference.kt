package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import kotlin.math.abs

/**
 * Visual preference between versions of the same picture.
 *
 * Uses only pixel dimensions, visual metrics and, at equal resolution, the global score.
 * File size is ignored. The result is advisory and changes nothing.
 */
object VisualQualityPreference {

    data class Version(
        val image: ImageItem,
        val metrics: ImageQualityMetrics,
        val score: Float
    )

    enum class Result { PREFER_A, PREFER_B, TIE, CONFLICT }

    /** Metric differences up to these values are equivalent (metrics are 0..1, score 0..100). */
    const val SHARPNESS_TOLERANCE = 0.05f
    const val DETAIL_TOLERANCE = 0.03f
    const val BLOCKINESS_TOLERANCE = 0.05f
    const val SCORE_TOLERANCE = 5f

    /** Relative differences (larger / smaller - 1) up to these values are equivalent. */
    const val RESOLUTION_TOLERANCE = 0.02
    const val ASPECT_TOLERANCE = 0.02

    private const val FLOAT_EPSILON = 1e-4f

    /**
     * CONFLICT means no recommendation: invalid data, different aspect ratio (orientation is
     * ignored), a larger version that loses on any metric, or mixed evidence at equal resolution.
     * Swapping the arguments only swaps PREFER_A and PREFER_B.
     */
    fun compare(a: Version, b: Version): Result {
        if (!a.isValid() || !b.isValid()) return Result.CONFLICT
        if (relativeGap(a.aspect(), b.aspect()) > ASPECT_TOLERANCE) return Result.CONFLICT

        val aWins = a.clearlyBeats(b)
        val bWins = b.clearlyBeats(a)

        if (relativeGap(a.pixels().toDouble(), b.pixels().toDouble()) > RESOLUTION_TOLERANCE) {
            val aIsLarger = a.pixels() > b.pixels()
            return when {
                if (aIsLarger) bWins else aWins -> Result.CONFLICT
                aIsLarger -> Result.PREFER_A
                else -> Result.PREFER_B
            }
        }

        val scoreGap = a.score - b.score
        val scoreDiffers = abs(scoreGap) > SCORE_TOLERANCE + FLOAT_EPSILON
        return when {
            aWins && bWins -> Result.CONFLICT
            aWins -> if (scoreDiffers && scoreGap < 0f) Result.CONFLICT else Result.PREFER_A
            bWins -> if (scoreDiffers && scoreGap > 0f) Result.CONFLICT else Result.PREFER_B
            scoreDiffers -> Result.CONFLICT
            else -> Result.TIE
        }
    }

    /**
     * Recommended version of one duplicate group in O(n log n), without comparing all pairs.
     *
     * Returns null if the candidate has a conflict with any version or ties with all of them.
     * Among equivalent best versions, one is chosen independently of the input order.
     */
    fun recommend(versions: List<Version>): Version? {
        val ordered = versions.sortedWith(
            compareByDescending<Version> { it.pixels() }
                .thenByDescending { it.score }
                .thenBy { it.image.id }
        )
        var candidate = ordered.firstOrNull() ?: return null
        for (version in ordered) {
            if (compare(version, candidate) == Result.PREFER_A) candidate = version
        }

        var beatsAny = false
        for (version in ordered) {
            if (version === candidate) continue
            when (compare(candidate, version)) {
                Result.PREFER_A -> beatsAny = true
                Result.TIE -> Unit
                Result.PREFER_B, Result.CONFLICT -> return null
            }
        }
        return candidate.takeIf { beatsAny }
    }

    private fun Version.clearlyBeats(other: Version): Boolean =
        metrics.sharpness - other.metrics.sharpness > SHARPNESS_TOLERANCE + FLOAT_EPSILON ||
            metrics.detailDensity - other.metrics.detailDensity >
            DETAIL_TOLERANCE + FLOAT_EPSILON ||
            other.metrics.blockiness - metrics.blockiness > BLOCKINESS_TOLERANCE + FLOAT_EPSILON

    private fun Version.isValid(): Boolean =
        image.width > 0 && image.height > 0 && score.isFinite() &&
            metrics.sharpness.isFinite() &&
            metrics.detailDensity.isFinite() &&
            metrics.blockiness.isFinite()

    private fun Version.pixels(): Long = image.width.toLong() * image.height.toLong()

    private fun Version.aspect(): Double =
        maxOf(image.width, image.height).toDouble() / minOf(image.width, image.height)

    private fun relativeGap(x: Double, y: Double): Double = maxOf(x, y) / minOf(x, y) - 1.0
}
