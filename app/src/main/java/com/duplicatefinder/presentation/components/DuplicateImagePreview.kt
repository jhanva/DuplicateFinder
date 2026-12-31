package com.duplicatefinder.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.duplicatefinder.R
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.util.extension.formatDate
import com.duplicatefinder.util.extension.formatFileSize
import com.duplicatefinder.util.extension.formatMegapixels

/** Full-screen view of one image and its metadata. It never changes the selection. */
@Composable
internal fun DuplicateImagePreview(
    image: ImageItem,
    isOriginal: Boolean,
    qualityHint: QualityHint?,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.safeDrawingPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.duplicates_preview_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() }
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.duplicates_preview_close)
                        )
                    }
                }

                BoxWithConstraints {
                    val imageHeight = max(maxHeight * 0.6f, 160.dp)
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AsyncImage(
                            model = image.uri,
                            contentDescription = image.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(imageHeight)
                        )
                        ImageMetadata(image, isOriginal, qualityHint)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageMetadata(
    image: ImageItem,
    isOriginal: Boolean,
    qualityHint: QualityHint?
) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MetadataField(R.string.duplicates_preview_name, image.name)
            MetadataField(R.string.duplicates_preview_path, image.path)
            val resolution = resolutionText(image)
            MetadataField(
                R.string.duplicates_preview_resolution,
                if (image.width > 0 && image.height > 0) {
                    val megapixels = image.width.toLong() * image.height / 1_000_000f
                    "$resolution (${megapixels.formatMegapixels()})"
                } else {
                    resolution
                }
            )
            MetadataField(R.string.duplicates_preview_size, image.size.formatFileSize())
            MetadataField(R.string.duplicates_preview_type, image.mimeType)
            MetadataField(R.string.duplicates_preview_modified, image.dateModified.formatDate())
            if (isOriginal) {
                Text(
                    text = stringResource(R.string.duplicates_preview_original),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (qualityHint != null) {
                QualityLabel(qualityHint)
            }
        }
    }
}

@Composable
private fun MetadataField(labelRes: Int, value: String) {
    Column {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}
