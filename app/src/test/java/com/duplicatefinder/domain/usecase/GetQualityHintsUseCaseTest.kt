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
    fun `equivalent images of the same resolution have no hints`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.50f, 2L to 0.52f))

        val result = hints(repository, group(image(1), image(2)))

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
    fun `more pixels win with equivalent or better quality`() = runTest {
        listOf(0.6f to 0.6f, 0.6f to 0.58f, 0.6f to 0.8f).forEach { (small, large) ->
            val repository = FakeRepository(mapOf(1L to small, 2L to large))
            val result = hints(repository, group(image(1), image(2, 2000, 2000)))

            assertEquals("$small to $large", mapOf(1L to LOWER, 2L to HIGHER), result)
        }
    }

    @Test
    fun `visible deterioration in the larger image gives no hints`() = runTest {
        listOf(
            ImageQualityMetrics(0.2f, 0.6f, 0f),
            ImageQualityMetrics(0.6f, 0.2f, 0f),
            ImageQualityMetrics(0.6f, 0.6f, 0.4f),
            ImageQualityMetrics(0.9f, 0.9f, 0.4f)
        ).forEach { artifacts ->
            val repository = object : BaseQualityRepositoryFake() {
                override suspend fun calculateQualityMetrics(image: ImageItem) =
                    if (image.id == 2L) artifacts else ImageQualityMetrics(0.6f, 0.6f, 0f)
            }
            val result = GetQualityHintsUseCase(repository, StandardTestDispatcher(testScheduler))(
                group(image(1), image(2, 2000, 2000))
            ).first()

            assertEquals("$artifacts", emptyMap<Long, Any>(), result)
        }
    }

    @Test
    fun `intermediate versions are not labelled`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.3f, 2L to 0.6f, 3L to 0.9f))

        val result = hints(
            repository,
            group(image(1), image(2, 1500, 1500), image(3, 2000, 2000))
        )

        assertEquals(mapOf(1L to LOWER, 3L to HIGHER), result)
    }

    @Test
    fun `a version that wins and loses is intermediate`() = runTest {
        // 2 loses to 1 and beats the smaller 3, so it is intermediate.
        val repository = FakeRepository(mapOf(1L to 0.9f, 2L to 0.4f, 3L to 0.4f))

        val result = hints(
            repository,
            group(image(1, 2000, 2000), image(2, 2000, 2000), image(3))
        )

        assertEquals(mapOf(1L to HIGHER, 3L to LOWER), result)
    }

    @Test
    fun `different aspect ratio gives no hints`() = runTest {
        val repository = FakeRepository(mapOf(1L to 0.3f, 2L to 0.8f))

        val result = hints(repository, group(image(1), image(2, 2000, 1000)))

        assertEquals(emptyMap<Long, Any>(), result)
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
    fun `massive group is ranked from cached metrics`() = runTest {
        val template = image(0)
        val images = (1L..50_000L).map { template.copy(id = it) }
        val cached = images.associate {
            val level = if (it.id % 2 == 0L) 0.8f else 0.3f
            it.id to CachedImageQuality(0f, level, level, 0f, it.dateModified, it.size)
        }
        val repository = FakeRepository(emptyMap(), cached)

        val result = hints(repository, group(*images.toTypedArray()))

        assertEquals(images.associate { it.id to if (it.id % 2 == 0L) HIGHER else LOWER }, result)
        assertEquals(emptyList<Long>(), repository.analyzed)
    }

    @Test
    fun `memory cache drops the least recently used groups`() = runTest {
        val template = image(0)
        fun large(first: Long) =
            group(*(first until first + 2_000).map { template.copy(id = it) }.toTypedArray())
        val repository = FakeRepository(emptyMap())
        val useCase = useCase(repository)

        listOf(0L, 10_000L, 0L, 20_000L).forEach { useCase(large(it)).first() }
        repository.analyzed.clear()
        useCase(large(0)).first()
        useCase(large(10_000)).first()

        assertEquals(listOf(10_000L), repository.analyzed)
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
