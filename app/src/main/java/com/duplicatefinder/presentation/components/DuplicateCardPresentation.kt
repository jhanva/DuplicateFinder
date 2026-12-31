package com.duplicatefinder.presentation.components

import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint

/**
 * Folder label per image id. Folders that share a name but live in different places
 * get the shortest parent path that tells them apart, e.g. "Camera (DCIM)".
 */
internal fun folderLabels(images: List<ImageItem>): Map<Long, String> {
    // Runs during composition: every distinct directory is parsed and compared only once.
    val segmentsByDirectory = HashMap<String, List<String>>()
    val entries = images.map { image ->
        val directory = image.path.substringBeforeLast('/', "")
        val segments = segmentsByDirectory.getOrPut(directory) { directorySegments(directory) }
        FolderEntry(
            id = image.id,
            name = image.folderName.ifBlank { segments.lastOrNull().orEmpty() },
            segments = segments
        )
    }

    val depthByName = entries
        .groupBy({ it.name.lowercase() }, { it.segments })
        .mapValues { (_, directories) -> parentDepth(directories.toHashSet()) }

    return entries.associate { entry ->
        val depth = depthByName.getValue(entry.name.lowercase())
        val suffix = entry.segments.dropLast(1).takeLast(depth).joinToString("/")
        entry.id to if (suffix.isEmpty()) entry.name else "${entry.name} ($suffix)"
    }
}

private class FolderEntry(val id: Long, val name: String, val segments: List<String>)

/** Parent segments needed to tell homonymous [directories] apart; 0 when there is only one. */
private fun parentDepth(directories: Set<List<String>>): Int {
    if (directories.size < 2) return 0
    val parents = directories.map { it.dropLast(1) }
    val longest = parents.maxOf { it.size }
    return (1..longest).firstOrNull { depth ->
        val seen = HashSet<List<String>>()
        parents.all { seen.add(it.takeLast(depth)) }
    } ?: longest
}

/** [directory] as segments, with Android storage roots shortened to readable names. */
private fun directorySegments(directory: String): List<String> {
    val segments = directory.split('/').filter { it.isNotEmpty() }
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
