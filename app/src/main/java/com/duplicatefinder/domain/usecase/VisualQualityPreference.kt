package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.model.QualityHint

/**
 * Visual preference between versions of the same picture.
 *
 * Only pixel dimensions and visual metrics decide. File size is ignored, and so is the global
 * score: its weighted metric gaps within tolerance stay below what would be significant. The
 * result is advisory and changes nothing.
 */
object VisualQualityPreference {

    data class Version(
        val image: ImageItem,
        val metrics: ImageQualityMetrics,
        val score: Float
    )

    enum class Result { PREFER_A, PREFER_B, TIE, CONFLICT }

    /** Metric differences up to these values are equivalent (metrics are 0..1). */
    const val SHARPNESS_TOLERANCE = 0.05f
    const val DETAIL_TOLERANCE = 0.03f
    const val BLOCKINESS_TOLERANCE = 0.05f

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

        val aWins = a.metrics.clearlyBeats(b.metrics)
        val bWins = b.metrics.clearlyBeats(a.metrics)

        if (differentResolution(a.pixels(), b.pixels())) {
            val aIsLarger = a.pixels() > b.pixels()
            return when {
                if (aIsLarger) bWins else aWins -> Result.CONFLICT
                aIsLarger -> Result.PREFER_A
                else -> Result.PREFER_B
            }
        }

        return when {
            aWins && bWins -> Result.CONFLICT
            aWins -> Result.PREFER_A
            bWins -> Result.PREFER_B
            else -> Result.TIE
        }
    }

    /**
     * Unambiguous extremes of one group of versions, in the order of the input.
     *
     * HIGHER: has no conflict, is preferred to some version and no version is preferred to it.
     * LOWER: the opposite. Everything else, including intermediate versions, is absent.
     * Equivalent extremes all get the hint.
     *
     * Equals applying [compare] to every pair, but in O(n): having no conflict and never losing
     * (or never winning) only depends on the extreme value of each dimension in the group.
     */
    fun extremes(versions: List<Version>): Map<Version, QualityHint> {
        if (versions.size < 2 || versions.any { !it.isValid() }) return emptyMap()

        val minPixels = versions.minOf { it.pixels() }
        val maxPixels = versions.maxOf { it.pixels() }
        val minAspect = versions.minOf { it.aspect() }
        val maxAspect = versions.maxOf { it.aspect() }
        val best = ImageQualityMetrics(
            sharpness = versions.maxOf { it.metrics.sharpness },
            detailDensity = versions.maxOf { it.metrics.detailDensity },
            blockiness = versions.minOf { it.metrics.blockiness }
        )
        val worst = ImageQualityMetrics(
            sharpness = versions.minOf { it.metrics.sharpness },
            detailDensity = versions.minOf { it.metrics.detailDensity },
            blockiness = versions.maxOf { it.metrics.blockiness }
        )

        return buildMap {
            for (version in versions) {
                val aspect = version.aspect()
                if (relativeGap(aspect, minAspect) > ASPECT_TOLERANCE ||
                    relativeGap(aspect, maxAspect) > ASPECT_TOLERANCE
                ) {
                    continue
                }
                val hasLarger = differentResolution(maxPixels, version.pixels())
                val hasSmaller = differentResolution(version.pixels(), minPixels)

                if (!hasLarger && !best.clearlyBeats(version.metrics)) {
                    if (hasSmaller || version.metrics.clearlyBeats(worst)) {
                        put(version, QualityHint.HIGHER)
                    }
                } else if (!hasSmaller && !version.metrics.clearlyBeats(worst)) {
                    put(version, QualityHint.LOWER)
                }
            }
        }
    }

    private fun differentResolution(x: Long, y: Long): Boolean =
        relativeGap(x.toDouble(), y.toDouble()) > RESOLUTION_TOLERANCE

    private fun ImageQualityMetrics.clearlyBeats(other: ImageQualityMetrics): Boolean =
        sharpness - other.sharpness > SHARPNESS_TOLERANCE + FLOAT_EPSILON ||
            detailDensity - other.detailDensity > DETAIL_TOLERANCE + FLOAT_EPSILON ||
            other.blockiness - blockiness > BLOCKINESS_TOLERANCE + FLOAT_EPSILON

    /** NaN and infinities fall outside every range. */
    private fun Version.isValid(): Boolean =
        image.width > 0 && image.height > 0 && score in 0f..100f &&
            metrics.sharpness in 0f..1f &&
            metrics.detailDensity in 0f..1f &&
            metrics.blockiness in 0f..1f

    private fun Version.pixels(): Long = image.width.toLong() * image.height.toLong()

    private fun Version.aspect(): Double =
        maxOf(image.width, image.height).toDouble() / minOf(image.width, image.height)

    private fun relativeGap(x: Double, y: Double): Double = maxOf(x, y) / minOf(x, y) - 1.0
}
