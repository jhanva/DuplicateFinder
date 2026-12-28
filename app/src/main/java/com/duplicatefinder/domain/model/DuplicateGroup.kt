package com.duplicatefinder.domain.model

/** Oldest first; the id breaks ties so the original does not depend on input order. */
private val ORIGINAL_FIRST = compareBy<ImageItem>({ it.dateModified }, { it.id })

data class DuplicateGroup(
    val id: String,
    val images: List<ImageItem>,
    val matchType: MatchType,
    val similarityScore: Float,
    val totalSize: Long,
    val potentialSavings: Long
) {
    val imageCount: Int
        get() = images.size

    val originalImage: ImageItem?
        get() = images.minWithOrNull(ORIGINAL_FIRST)

    val duplicates: List<ImageItem>
        get() {
            val originalId = originalImage?.id
            return images.filterNot { it.id == originalId }
        }

    /**
     * Replaces the images, keeping the original first so that order, totals and
     * savings (everything but the original) stay consistent.
     */
    fun withImages(newImages: List<ImageItem>): DuplicateGroup {
        val sorted = newImages.sortedWith(ORIGINAL_FIRST)
        val total = sorted.sumOf { it.size }
        return copy(
            images = sorted,
            totalSize = total,
            potentialSavings = total - (sorted.firstOrNull()?.size ?: 0L)
        )
    }
}

enum class MatchType {
    EXACT,
    SIMILAR,
    BOTH
}
