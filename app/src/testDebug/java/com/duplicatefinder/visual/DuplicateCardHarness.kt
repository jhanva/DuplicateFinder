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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.presentation.components.DuplicateGroupCard
import com.duplicatefinder.presentation.theme.DuplicateFinderTheme
import com.duplicatefinder.util.extension.formatFileSize

/** The only place that calls the production card. */
@Composable
private fun CardUnderTest(
    group: DuplicateGroup,
    selected: Set<Long>,
    qualityHints: Map<Long, QualityHint>,
    onImageClick: (Long) -> Unit,
    onGroupClick: () -> Unit,
    modifier: Modifier
) {
    DuplicateGroupCard(
        group = group,
        selectedImages = selected,
        onImageClick = onImageClick,
        onGroupClick = onGroupClick,
        modifier = modifier,
        qualityHints = qualityHints
    )
}

fun cardTag(group: DuplicateGroup) = "card-${group.id}"

const val LIST_TAG = "duplicates-list"

/**
 * Mirrors the populated state of DuplicatesScreen: app bar and its actions, wrapping
 * summary, padded list and selection bar. The screen itself cannot be rendered here
 * because it hard-codes empty quality hints.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.duplicates_title)) },
                    actions = {
                        if (selected.isNotEmpty()) {
                            ActionIcon(Icons.Default.CheckCircle, R.string.duplicates_deselect_all)
                        }
                        ActionIcon(Icons.Default.SelectAll, R.string.duplicates_select_all)
                        ActionIcon(Icons.Default.FilterList, R.string.filter_title)
                        ActionIcon(Icons.Default.Refresh, R.string.duplicates_refresh)
                    }
                )
            },
            bottomBar = { if (selected.isNotEmpty()) SelectionBar(selected.size) }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                Column {
                    val savings = groups.sumOf { it.potentialSavings }
                    if (savings > 0) {
                        FlowRow(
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
                                    savings.formatFileSize()
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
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
                                qualityHints = Fixtures.qualityHints,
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

@Composable
private fun ActionIcon(icon: ImageVector, description: Int) {
    IconButton(onClick = {}) {
        Icon(imageVector = icon, contentDescription = stringResource(description))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionBar(count: Int) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = pluralStringResource(R.plurals.duplicates_selected, count, count),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
            Button(
                onClick = {},
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.duplicates_delete_selected),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

object Fixtures {
    private const val LONG_NAME =
        "IMG_20261231_235959_vacaciones_familiares_en_la_costa_version_editada_final_definitiva_copia"

    /** Too long for the two folder lines of any tile. */
    val LONG_FOLDER =
        "Fotos de las vacaciones familiares en la costa del verano pasado con los primos " +
            "y los abuelos copia de seguridad antigua del telefono anterior"

    /** The exact group also gets hints: the card must hide them. */
    val qualityHints: Map<Long, QualityHint> = mapOf(
        100L to QualityHint.HIGHER,
        101L to QualityHint.LOWER,
        200L to QualityHint.HIGHER,
        201L to QualityHint.LOWER,
        300L to QualityHint.HIGHER,
        301L to QualityHint.LOWER
    )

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
                path = if (number == 2) "/fake/$LONG_FOLDER/$name" else "/fake/$name",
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
