package com.duplicatefinder.data.repository

/**
 * Largest Hamming distance whose similarity, computed exactly as
 * `PerceptualHashCalculator.similarity` does, still reaches [threshold].
 * Deriving it from `(1 - threshold) * bits` loses boundary distances to Float rounding.
 */
internal fun maxMatchingDistance(threshold: Float, hashBits: Int): Int =
    (hashBits downTo 0).firstOrNull { 1f - it.toFloat() / hashBits >= threshold } ?: 0

/**
 * Splits the hash into `maxDistance + 1` non-empty, disjoint bands whose widths
 * differ by at most one bit. By pigeonhole, hashes within [maxDistance] share at
 * least one band. When every distance matches, a single empty mask groups all.
 */
internal fun bandMasks(maxDistance: Int, hashBits: Int): LongArray {
    if (maxDistance >= hashBits) return longArrayOf(0L)

    val bandCount = maxDistance + 1
    val baseWidth = hashBits / bandCount
    val widerBands = hashBits % bandCount
    var start = 0
    return LongArray(bandCount) { band ->
        val width = if (band < widerBands) baseWidth + 1 else baseWidth
        val mask = ((1L shl width) - 1) shl start
        start += width
        mask
    }
}

/**
 * Mean similarity over all pairs in O(hashes * bits): each bit position adds
 * `ones * zeros` to the total Hamming distance.
 */
internal fun averagePairSimilarity(hashes: LongArray, hashBits: Int): Float {
    val count = hashes.size.toLong()
    if (count < 2) return 0f

    var totalDistance = 0L
    for (bit in 0 until hashBits) {
        var ones = 0L
        for (hash in hashes) ones += (hash ushr bit) and 1L
        totalDistance += ones * (count - ones)
    }
    val pairs = count * (count - 1) / 2
    return (1.0 - totalDistance.toDouble() / (pairs * hashBits)).toFloat()
}
