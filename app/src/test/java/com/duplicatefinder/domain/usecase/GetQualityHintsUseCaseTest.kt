package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.BaseQualityRepositoryFake
import com.duplicatefinder.domain.model.CachedImageQuality
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.model.ImageQualityUpdate
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint.HIGHER
import com.duplicatefinder.domain.model.QualityHint.LOWER
import com.duplicatefinder.domain.testImage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GetQualityHintsUseCaseTest {

    /** Metrics level per image id; a missing id cannot be analyzed. */
    private class FakeRepository(
        private val levels: Map<Long, Float>,
        private val cached: Map<Long, CachedImageQuality> = emptyMap()
    ) : BaseQualityRepositoryFake() {
        val analyzed = mutableListOf<Long>()
        val saved = mutableListOf<Long>()
        var running = 0
        var maxRunning = 0

        override suspend fun getCachedQualities(imageIds: List<Long>) =
            cached.filterKeys { it in imageIds }

        override suspend fun saveQualityScores(updates: List<ImageQualityUpdate>) {
            saved += updates.map { it.image.id }
        }

        override suspend fun calculateQualityMetrics(image: ImageItem): ImageQualityMetrics? {
            analyzed += image.id
            maxRunning = maxOf(maxRunning, ++running)
            delay(10)
            running--
            return levels[image.id]?.let { ImageQualityMetrics(it, it, 0f) }
        }
    }

    private fun image(id: Long, width: Int = 1000, height: Int = 1000, md5: String? = null) =
        testImage(id = id, size = 100).copy(width = width, height = height, md5Hash = md5)

    private fun group(vararg images: ImageItem, matchType: MatchType = MatchType.SIMILAR) =
        DuplicateGroup("g", images.toList(), matchType, 0.95f, 0, 0)

    private fun TestScope.useCase(repository: FakeRepository) =
        GetQualityHintsUseCase(repository, StandardTestDispatcher(testScheduler))

    private suspend fun TestScope.hints(repository: FakeRepository, group: DuplicateGroup) =
        useCase(repository)(group).first()

    @Test
    fun `exact groups are never analyzed`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.2f, 2L to 0.9f))

        val result = hints(repository, group(image(1), image(2), matchType = MatchType.EXACT))

        assertEquals(emptyMap<Long, Any>(), result)
        assertEquals(emptyList<Long>(), repository.analyzed)
    }

    @Test
    fun `insignificant differences have no hints`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.50f, 2L to 0.55f))

        val result = hints(repository, group(image(1), image(2, 1100, 1100)))

        assertEquals(emptyMap<Long, Any>(), result)
    }

    @Test
    fun `missing metrics or dimensions leave the whole group without hints`() = runTest {
        val unreadable = FakeRepository(mapOf(1L to 0.2f, 2L to 0.9f))
        val sizeless = FakeRepository(mapOf(1L to 0.2f, 2L to 0.9f))

        assertEquals(
            emptyMap<Long, Any>(),
            hints(unreadable, group(image(1), image(2), image(3)))
        )
        assertEquals(emptyMap<Long, Any>(), hints(sizeless, group(image(1), image(2, 0, 0))))
    }

    @Test
    fun `identical copies in a mixed group share the hint and one analysis`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.8f, 3L to 0.3f))

        val result = hints(
            repository,
            group(
                image(1, md5 = "a"), image(2, md5 = "a"), image(3),
                matchType = MatchType.BOTH
            )
        )

        assertEquals(mapOf(1L to HIGHER, 2L to HIGHER, 3L to LOWER), result)
        assertEquals(listOf(1L, 3L), repository.analyzed.sorted())
    }

    @Test
    fun `clearly larger image wins only with the same aspect ratio`() = runTest {
        val levels = mapOf(1L to 0.6f, 2L to 0.6f)

        val scaled = hints(FakeRepository(levels), group(image(1), image(2, 2000, 2000)))
        val reframed = hints(FakeRepository(levels), group(image(1), image(2, 3000, 2000)))

        assertEquals(mapOf(1L to LOWER, 2L to HIGHER), scaled)
        assertEquals(emptyMap<Long, Any>(), reframed)
    }

    @Test
    fun `sharper but much smaller image is a conflict`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.9f, 2L to 0.5f, 3L to 0.3f))

        val result = hints(repository, group(image(1), image(2, 2000, 2000), image(3)))

        assertEquals(mapOf(3L to LOWER), result)
    }

    @Test
    fun `cache is reused only while size and date match`() = runTest {
        fun entry(id: Long, level: Float, size: Long = 100) =
            CachedImageQuality(0f, level, level, 0f, dateModified = id, size = size)
        val repository = FakeRepository(
            levels = mapOf(2L to 0.3f),
            cached = mapOf(1L to entry(1, 0.8f), 2L to entry(2, 0.8f, size = 99))
        )

        val result = hints(repository, group(image(1), image(2)))

        assertEquals(mapOf(1L to HIGHER, 2L to LOWER), result)
        assertEquals(listOf(2L), repository.analyzed)
        assertEquals(listOf(2L), repository.saved)
    }

    @Test
    fun `revisiting a group does not analyze again until cleared`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.2f))
        val useCase = useCase(repository)
        val group = group(image(1), image(2))

        useCase(group).first()
        useCase(group).first()
        assertEquals(2, repository.analyzed.size)

        useCase.clear()
        useCase(group).first()
        assertEquals(4, repository.analyzed.size)
    }

    @Test
    fun `analyses are bounded across groups`() = runTest {
        val repository = FakeRepository(emptyMap())
        val useCase = useCase(repository)

        repeat(5) { index ->
            launch { useCase(group(image(index * 2L + 1), image(index * 2L + 2))).first() }
        }
        advanceUntilIdle()

        assertEquals(2, repository.maxRunning)
    }

    @Test
    fun `cancelling the collector stops the remaining analyses`() = runTest {
        val analyzed = mutableListOf<Long>()
        val repository = object : BaseQualityRepositoryFake() {
            override suspend fun calculateQualityMetrics(image: ImageItem): ImageQualityMetrics? {
                analyzed += image.id
                awaitCancellation()
            }
        }
        val useCase = GetQualityHintsUseCase(repository, StandardTestDispatcher(testScheduler))

        val job = launch { useCase(group(image(1), image(2))).first() }
        advanceUntilIdle()
        job.cancelAndJoin()

        assertEquals(listOf(1L), analyzed)
    }
}
