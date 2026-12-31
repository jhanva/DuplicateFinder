package com.duplicatefinder.presentation.components

import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint

/**
 * Folder label per image id. Folders that share a name but live in different places
 * get the shortest parent path that tells them apart, e.g. "Camera (DCIM)".
 */
internal fun folderLabels(images: List<ImageItem>): Map<Long, String> {
    val directories = images.associate { it.id to directorySegments(it.path) }
    val names = images.associate { image ->
        image.id to image.folderName.ifBlank { directories.getValue(image.id).lastOrNull().orEmpty() }
    }

    return images.associate { image ->
        val name = names.getValue(image.id)
        val own = directories.getValue(image.id)
        val homonyms = images
            .filter { names.getValue(it.id).equals(name, ignoreCase = true) }
            .map { directories.getValue(it.id) }
            .distinct()

        image.id to if (homonyms.size < 2) {
            name
        } else {
            val parents = homonyms.map { it.dropLast(1) }
            val longest = parents.maxOf { it.size }
            val depth = (1..longest).firstOrNull { depth ->
                parents.map { it.takeLast(depth) }.distinct().size == parents.size
            } ?: longest
            val suffix = own.dropLast(1).takeLast(depth).joinToString("/")
            if (suffix.isEmpty()) name else "$name ($suffix)"
        }
    }
}

/** Directory of [path] as segments, with Android storage roots shortened to readable names. */
private fun directorySegments(path: String): List<String> {
    val segments = path.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }
    if (segments.firstOrNull() != "storage" || segments.size < 2) return segments
    return if (segments[1] == "emulated" && segments.size >= 3) {
        val root = if (segments[2] == "0") "Internal storage" else "User ${segments[2]}"
        listOf(root) + segments.drop(3)
    } else {
        segments.drop(1)
    }
}

/** Quality only compares images that are not byte-identical. */
internal fun visibleQualityHint(matchType: MatchType, hint: QualityHint?): QualityHint? =
    hint.takeIf { matchType != MatchType.EXACT }

/**
 * Width in dp shared by every thumbnail of a card: at least two side by side when the
 * font size allows it, leaving part of the next one visible when the row scrolls.
 */
internal fun thumbnailWidthDp(availableDp: Float, fontScale: Float, imageCount: Int): Float {
    val minWidth = MIN_TILE_DP * fontScale.coerceIn(1f, 2f)
    val columns = ((availableDp + TILE_GAP_DP) / (minWidth + TILE_GAP_DP)).toInt().coerceAtLeast(1)
    val scrolls = imageCount > columns
    val gaps = TILE_GAP_DP * if (scrolls) columns else columns - 1
    val peek = if (scrolls) PEEK_DP else 0f
    return ((availableDp - gaps - peek) / columns).coerceAtMost(MAX_TILE_DP)
}

internal const val TILE_GAP_DP = 8f
private const val PEEK_DP = 24f
private const val MIN_TILE_DP = 124f
private const val MAX_TILE_DP = 220f
