package com.duplicatefinder.domain.model

/**
 * Order-independent signature of the images in the scanned folders. Rows can be
 * subtracted, so deletions made by the app keep a cached scan valid while any
 * other gallery change does not.
 */
data class GalleryFingerprint(
    val count: Int = 0,
    val hash: Long = 0L
) {
    fun plus(id: Long, dateModified: Long, size: Long) =
        GalleryFingerprint(count + 1, hash + rowHash(id, dateModified, size))

    fun minus(images: Collection<ImageItem>) = GalleryFingerprint(
        count = count - images.size,
        hash = hash - images.sumOf { rowHash(it.id, it.dateModified, it.size) }
    )

    private fun rowHash(id: Long, dateModified: Long, size: Long): Long =
        mix(mix(mix(id) + dateModified) + size)

    private fun mix(value: Long): Long {
        var x = value * -7046029254386353131L
        x = (x xor (x ushr 30)) * -4658895280553007687L
        x = (x xor (x ushr 27)) * -7723592293110705685L
        return x xor (x ushr 31)
    }
}
