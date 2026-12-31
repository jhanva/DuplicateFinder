package com.duplicatefinder.visual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.ImageLoader
import coil.test.FakeImageLoaderEngine
import com.duplicatefinder.R
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.presentation.components.DuplicateGroupCard
import com.duplicatefinder.presentation.theme.DuplicateFinderTheme
import com.duplicatefinder.util.extension.formatFileSize

/**
 * The only place that calls the production card. When it gains
 * `qualityHints: Map<Long, QualityHint>`, add the parameter here (default
 * `emptyMap()`), pass it through from [DuplicatesContainer], and supply hints
 * per fixture id (see [Fixtures]: group N uses ids N*100 + index).
 */
@Composable
private fun CardUnderTest(
    group: DuplicateGroup,
    selected: Set<Long>,
    onImageClick: (Long) -> Unit,
    onGroupClick: () -> Unit,
    modifier: Modifier
) {
    DuplicateGroupCard(
        group = group,
        selectedImages = selected,
        onImageClick = onImageClick,
        onGroupClick = onGroupClick,
        modifier = modifier
    )
}

fun cardTag(group: DuplicateGroup) = "card-${group.id}"

const val LIST_TAG = "duplicates-list"

/** Mirrors the populated state of DuplicatesScreen: app bar, summary row and padded list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesContainer(
    groups: List<DuplicateGroup>,
    darkTheme: Boolean,
    initialSelection: Set<Long> = emptySet(),
    onImageClick: (Long) -> Unit = {},
    onGroupClick: () -> Unit = {}
) {
    DuplicateFinderTheme(darkTheme = darkTheme) {
        var selected by remember { mutableStateOf(initialSelection) }
        Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(R.string.duplicates_title)) }) }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.duplicates_groups,
                                groups.size,
                                groups.size
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(
                                R.string.duplicates_potential_savings,
                                groups.sumOf { it.potentialSavings }.formatFileSize()
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.testTag(LIST_TAG),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(items = groups, key = { it.id }) { group ->
                            CardUnderTest(
                                group = group,
                                selected = selected,
                                onImageClick = { id ->
                                    selected = if (id in selected) selected - id else selected + id
                                    onImageClick(id)
                                },
                                onGroupClick = onGroupClick,
                                modifier = Modifier.testTag(cardTag(group))
                            )
                        }
                    }
                }
            }
        }
    }
}

object Fixtures {
    private const val LONG_NAME =
        "IMG_20261231_235959_vacaciones_familiares_en_la_costa_version_editada_final_definitiva_copia"

    val groups: List<DuplicateGroup> = listOf(
        group(1, MatchType.EXACT, 1f, listOf("IMG_0001.jpg", "IMG_0001 (copy).jpg")),
        group(2, MatchType.SIMILAR, 0.93f, List(6) { "${LONG_NAME}_$it.jpg" }),
        group(3, MatchType.BOTH, 0.97f, listOf("foto.png", "$LONG_NAME.png", "otra.png"))
    )

    private fun group(
        number: Int,
        type: MatchType,
        similarity: Float,
        names: List<String>
    ): DuplicateGroup {
        val images = names.mapIndexed { index, name ->
            val id = number * 100L + index
            ImageItem(
                id = id,
                uri = Uri.parse("content://visual-test/$id"),
                path = "/fake/$name",
                name = name,
                // Large on purpose: the savings label reaches its widest form.
                size = 987L * 1024 * 1024,
                dateModified = id,
                mimeType = "image/jpeg",
                width = 4000,
                height = 3000
            )
        }
        return DuplicateGroup("group-$number", images, type, similarity, 0, 0).withImages(images)
    }
}

/** Replaces Coil's singleton loader with in-memory images, one colour per id. */
@OptIn(coil.annotation.ExperimentalCoilApi::class)
fun installFakeImages(context: Context) {
    val engine = FakeImageLoaderEngine.Builder()
        .intercept(
            { data -> data is Uri },
            { chain ->
                val id = (chain.request.data as Uri).lastPathSegment!!.toLong()
                coil.request.SuccessResult(
                    drawable = BitmapDrawable(context.resources, thumbnail(id)),
                    request = chain.request,
                    dataSource = coil.decode.DataSource.MEMORY
                )
            }
        )
        .build()
    Coil.setImageLoader(ImageLoader.Builder(context).components { add(engine) }.build())
}

private fun thumbnail(id: Long): Bitmap {
    val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.HSVToColor(floatArrayOf((id * 47 % 360).toFloat(), 0.55f, 0.8f)))
    canvas.drawCircle(128f, 150f, 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    return bitmap
}
