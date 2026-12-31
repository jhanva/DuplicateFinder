package com.duplicatefinder.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.duplicatefinder.R
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.presentation.theme.HigherQualityContainer
import com.duplicatefinder.presentation.theme.HigherQualityContainerDark
import com.duplicatefinder.presentation.theme.OnHigherQualityContainer
import com.duplicatefinder.presentation.theme.OnHigherQualityContainerDark
import com.duplicatefinder.util.extension.formatFileSize

@Suppress("UNUSED_PARAMETER") // onGroupClick has no action yet; kept for callers.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DuplicateGroupCard(
    group: DuplicateGroup,
    selectedImages: Set<Long>,
    onImageClick: (Long) -> Unit,
    onGroupClick: () -> Unit,
    modifier: Modifier = Modifier,
    qualityHints: Map<Long, QualityHint> = emptyMap(),
    maxThumbnailHeight: Dp = Dp.Infinity
) {
    var previewId by rememberSaveable(group.id) { mutableStateOf<Long?>(null) }
    val folders = remember(group.images) { folderLabels(group.images) }
    val originalId = remember(group.images) { group.originalImage?.id }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MatchTypeBadge(
                        matchType = group.matchType,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.duplicates_images,
                            group.imageCount,
                            group.imageCount
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }

                Text(
                    text = stringResource(
                        R.string.duplicates_group_savings,
                        group.potentialSavings.formatFileSize().replace(' ', NO_BREAK_SPACE)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            if (group.matchType == MatchType.SIMILAR) {
                Text(
                    text = stringResource(
                        R.string.duplicates_similarity,
                        (group.similarityScore * 100).toInt()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val tileWidth = thumbnailWidthDp(
                    availableDp = maxWidth.value,
                    fontScale = LocalDensity.current.fontScale,
                    imageCount = group.imageCount
                ).dp

                LazyRow(horizontalArrangement = Arrangement.spacedBy(TILE_GAP_DP.dp)) {
                    items(items = group.images, key = { it.id }) { image ->
                        ImageTile(
                            image = image,
                            folder = folders.getValue(image.id),
                            matchType = group.matchType,
                            qualityHint = qualityHints[image.id],
                            isOriginal = image.id == originalId,
                            isSelected = image.id in selectedImages,
                            onToggle = { onImageClick(image.id) },
                            onExpand = { previewId = image.id },
                            thumbnailHeight = min(tileWidth, maxThumbnailHeight),
                            modifier = Modifier.width(tileWidth)
                        )
                    }
                }
            }
        }
    }

    group.images.firstOrNull { it.id == previewId }?.let { image ->
        DuplicateImagePreview(
            image = image,
            isOriginal = image.id == originalId,
            qualityHint = visibleQualityHint(group.matchType, qualityHints[image.id]),
            onDismiss = { previewId = null }
        )
    }
}

@Composable
private fun ImageTile(
    image: ImageItem,
    folder: String,
    matchType: MatchType,
    qualityHint: QualityHint?,
    isOriginal: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onExpand: () -> Unit,
    thumbnailHeight: Dp,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(8.dp)

    Column(modifier = modifier) {
        // Selection and expansion are sibling targets so one can never trigger the other.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggle() }),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(thumbnailHeight)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 3.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        shape = shape
                    )
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(image.uri)
                        .size(THUMBNAIL_SIZE_PX)
                        .build(),
                    contentDescription = image.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(3.dp)
                )

                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape)
                            .size(24.dp)
                    )
                }
            }

            // Every line keeps its height in all tiles, so data stays aligned across the row.
            TileText(
                text = if (isOriginal) stringResource(R.string.duplicates_original) else "",
                fontWeight = FontWeight.Bold
            )
            TileText(text = folder, lines = 2)
            TileText(text = resolutionText(image))
            TileText(text = image.size.formatFileSize())

            if (matchType != MatchType.EXACT) {
                QualitySlot(visibleQualityHint(matchType, qualityHint))
            }
        }

        val expandDescription = stringResource(R.string.duplicates_view_image, image.name)
        OutlinedButton(
            onClick = onExpand,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = expandDescription }
        ) {
            Icon(
                imageVector = Icons.Filled.ZoomIn,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.duplicates_view),
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}

@Composable
private fun TileText(
    text: String,
    lines: Int = 1,
    fontWeight: FontWeight? = null
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = fontWeight,
        minLines = lines,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
internal fun resolutionText(image: ImageItem): String =
    if (image.width > 0 && image.height > 0) {
        "${image.width} x ${image.height}"
    } else {
        stringResource(R.string.duplicates_unknown_resolution)
    }

/** Reserves the room of both labels so a hint arriving later does not move anything. */
@Composable
private fun QualitySlot(hint: QualityHint?) {
    Box {
        QualityHint.entries.forEach {
            QualityLabel(it, Modifier.alpha(0f).clearAndSetSemantics {})
        }
        if (hint != null) {
            QualityLabel(hint)
        }
    }
}

@Composable
internal fun QualityLabel(hint: QualityHint, modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val (textRes, container, content) = when (hint) {
        QualityHint.HIGHER -> Triple(
            R.string.duplicates_quality_higher,
            if (isDark) HigherQualityContainerDark else HigherQualityContainer,
            if (isDark) OnHigherQualityContainerDark else OnHigherQualityContainer
        )
        QualityHint.LOWER -> Triple(
            R.string.duplicates_quality_lower,
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
    }

    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.labelMedium,
        color = content,
        modifier = modifier
            .background(container, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

internal const val NO_BREAK_SPACE = '\u00A0'

// Fixed decode size: keeps every cache key identical across recompositions and avoids
// decoding full-resolution photos for previews while scrolling through many groups.
private const val THUMBNAIL_SIZE_PX = 384

@Composable
private fun MatchTypeBadge(
    matchType: MatchType,
    modifier: Modifier = Modifier
) {
    val (textRes, color) = when (matchType) {
        MatchType.EXACT -> R.string.filter_match_exact to MaterialTheme.colorScheme.error
        MatchType.SIMILAR -> R.string.filter_match_similar to MaterialTheme.colorScheme.tertiary
        MatchType.BOTH -> R.string.duplicates_match_mixed to MaterialTheme.colorScheme.secondary
    }

    Box(
        modifier = modifier
            .background(
                color.copy(alpha = 0.1f),
                RoundedCornerShape(4.dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = stringResource(textRes),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Medium
        )
    }
}
