package com.duplicatefinder.visual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import coil.Coil
import coil.ImageLoader
import coil.test.FakeImageLoaderEngine
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.presentation.screens.duplicates.DUPLICATES_LIST_TAG
import com.duplicatefinder.presentation.screens.duplicates.DuplicatesContent
import com.duplicatefinder.presentation.screens.duplicates.DuplicatesUiState
import com.duplicatefinder.presentation.screens.duplicates.duplicateCardTag
import com.duplicatefinder.presentation.theme.DuplicateFinderTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow

fun cardTag(group: DuplicateGroup) = duplicateCardTag(group.id)

const val LIST_TAG = DUPLICATES_LIST_TAG

/** What the harness was asked to do by the screen under test. */
class ScreenEvents {
    val toggled = mutableListOf<Long>()
    val actions = mutableListOf<String>()
}

/** The production screen content, with the view model replaced by local state and flows. */
@Composable
fun DuplicatesHarness(
    groups: List<DuplicateGroup>,
    darkTheme: Boolean,
    events: ScreenEvents,
    initialSelection: Set<Long> = emptySet()
) {
    DuplicateFinderTheme(darkTheme = darkTheme) {
        var state by remember {
            mutableStateOf(
                DuplicatesUiState(
                    duplicateGroups = groups,
                    filteredGroups = groups,
                    selectedImages = initialSelection
                )
            )
        }
        DuplicatesContent(
            uiState = state,
            qualityHintsFor = { group ->
                flow {
                    emit(Fixtures.qualityHints.filterKeys { id -> group.images.any { it.id == id } })
                    awaitCancellation()
                }
            },
            onToggleImage = { id ->
                events.toggled += id
                val selected = state.selectedImages
                state = state.copy(
                    selectedImages = if (id in selected) selected - id else selected + id
                )
            },
            onSelectAll = { events.actions += "selectAll" },
            onDeselectAll = {
                events.actions += "deselectAll"
                state = state.copy(selectedImages = emptySet())
            },
            onFilter = { events.actions += "filter" },
            onRefresh = { events.actions += "refresh" },
            onDeleteClick = { events.actions += "delete" }
        )
    }
}

object Fixtures {
    const val PORTRAIT_ID = 300L

    /** MediaStore says landscape, the decoded image is portrait (EXIF rotation). */
    const val ROTATED_ID = 302L

    fun decodedSize(id: Long): Pair<Int, Int> =
        if (id == PORTRAIT_ID || id == ROTATED_ID) 300 to 400 else 400 to 300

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
                width = if (id == PORTRAIT_ID) 3000 else 4000,
                height = if (id == PORTRAIT_ID) 4000 else 3000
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

/** Framed to the edges, so a cut or distorted thumbnail is obvious in the captures. */
private fun thumbnail(id: Long): Bitmap {
    val (width, height) = Fixtures.decodedSize(id)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.HSVToColor(floatArrayOf((id * 47 % 360).toFloat(), 0.55f, 0.8f)))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 4f, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 16f
    canvas.drawRect(8f, 8f, width - 8f, height - 8f, paint)
    return bitmap
}
