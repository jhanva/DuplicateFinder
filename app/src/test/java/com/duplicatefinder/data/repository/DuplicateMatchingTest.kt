package com.duplicatefinder.data.repository

import android.content.ContentResolver
import android.content.Context
import com.duplicatefinder.data.local.db.dao.ImageHashDao
import com.duplicatefinder.data.media.MediaStoreDataSource
import com.duplicatefinder.domain.FakeSettingsRepository
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.FilterCriteria
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.ScanMode
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.usecase.FindDuplicatesUseCase
import com.duplicatefinder.util.hash.MD5HashCalculator
import com.duplicatefinder.util.hash.PerceptualHashCalculator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito
import kotlin.random.Random

/** Regressions that run the real matching code of [ImageRepositoryImpl]. */
class DuplicateMatchingTest {

    private val context = Mockito.mock(Context::class.java).also {
        Mockito.`when`(it.contentResolver).thenReturn(Mockito.mock(ContentResolver::class.java))
    }
    private val repository = ImageRepositoryImpl(
        context = context,
        mediaStoreDataSource = Mockito.mock(MediaStoreDataSource::class.java),
        imageHashDao = Mockito.mock(ImageHashDao::class.java),
        md5HashCalculator = MD5HashCalculator(context),
        perceptualHashCalculator = PerceptualHashCalculator(context)
    )

    @Test
    fun `pairs at every exact threshold boundary are matched without false negatives`() = runTest {
        val base = "0".repeat(BITS)
        for (maxDistance in 0..BITS) {
            val threshold = 1f - maxDistance.toFloat() / BITS
            // Differences spread across the whole hash, the worst case for banding.
            val spread = flip(base, List(maxDistance) { it * BITS / maxDistance })

            val groups = repository.findSimilarImages(
                listOf(hashed(1, base), hashed(2, spread)),
                threshold
            )

            assertEquals("distance $maxDistance", 1, groups.size)
        }
    }

    @Test
    fun `pairs one bit beyond the threshold are not matched`() = runTest {
        val base = "0".repeat(BITS)
        for (maxDistance in 0 until BITS) {
            val threshold = 1f - maxDistance.toFloat() / BITS
            val beyond = flip(base, (0..maxDistance).toList())

            val groups = repository.findSimilarImages(
                listOf(hashed(1, base), hashed(2, beyond)),
                threshold
            )

            assertEquals("distance ${maxDistance + 1}", 0, groups.size)
        }
    }

    @Test
    fun `banded grouping and average match a brute force reference`() = runTest {
        val random = Random(7)
        repeat(300) { round ->
            val seeds = List(4) { String(CharArray(BITS) { if (random.nextBoolean()) '1' else '0' }) }
            val images = (1L..40L).map { id ->
                val flips = List(random.nextInt(0, 14)) { random.nextInt(BITS) }.distinct()
                hashed(id, flip(seeds.random(random), flips))
            }
            val threshold = listOf(0.8f, 0.85f, 0.9f, 0.95f, 1f)[round % 5]

            val actual = repository.findSimilarImages(images, threshold)
            val expected = bruteForce(images, threshold)

            assertEquals(
                "round $round",
                expected.map { group -> group.map { it.id } },
                actual.map { group -> group.images.map { it.id } }
            )
            expected.zip(actual).forEach { (images, group) ->
                val pairs = images.indices.flatMap { x ->
                    (x + 1 until images.size).map { y -> similarity(images[x], images[y]).toDouble() }
                }
                assertEquals(pairs.average().toFloat(), group.similarityScore, 0.00001f)
            }
        }
    }

    @Test
    fun `similar group with one additional image is merged into the exact group`() = runTest {
        val hash = "0".repeat(BITS)
        val images = listOf(
            hashed(1, hash, size = 100, md5 = "a"),
            hashed(2, hash, size = 100, md5 = "a"),
            hashed(3, flip(hash, listOf(5)), size = 70, md5 = "b")
        )

        val result = useCase()(images, ScanMode.EXACT_AND_SIMILAR)

        val group = result.single()
        assertEquals(MatchType.BOTH, group.matchType)
        assertEquals(listOf(1L, 2L, 3L), group.images.map { it.id })
        assertEquals(270L, group.totalSize)
        assertEquals(170L, group.potentialSavings)
    }

    @Test
    fun `oldest image is kept by original selection and savings after merge`() = runTest {
        val hash = "0".repeat(BITS)
        val images = listOf(
            hashed(1, hash, size = 100, md5 = "a", date = 30),
            hashed(2, hash, size = 100, md5 = "a", date = 20),
            hashed(3, flip(hash, listOf(5)), size = 500, md5 = "b", date = 10)
        )

        val group = useCase()(images, ScanMode.EXACT_AND_SIMILAR).single()

        assertOriginal(group, originalId = 3, duplicateIds = listOf(2, 1), savings = 200)
    }

    @Test
    fun `equal dates resolve to the same original regardless of input order`() = runTest {
        val images = listOf(
            hashed(2, "0".repeat(BITS), size = 100, md5 = "a", date = 5),
            hashed(1, "0".repeat(BITS), size = 100, md5 = "a", date = 5)
        )

        val group = repository.findExactDuplicates(images).single()

        assertOriginal(group, originalId = 1, duplicateIds = listOf(2), savings = 100)
    }

    @Test
    fun `group built in any order excludes the oldest from duplicates`() {
        val group = DuplicateGroup(
            id = "g",
            images = listOf(testImage(1, 10, dateModified = 9), testImage(2, 10, dateModified = 1)),
            matchType = MatchType.SIMILAR,
            similarityScore = 1f,
            totalSize = 20,
            potentialSavings = 10
        )

        assertEquals(listOf(1L), group.duplicates.map { it.id })
    }

    @Test
    fun `filtering recomputes original and savings from the remaining images`() = runTest {
        val images = listOf(
            hashed(1, "0".repeat(BITS), size = 100, md5 = "a", date = 1),
            hashed(2, "0".repeat(BITS), size = 100, md5 = "a", date = 2),
            hashed(3, "0".repeat(BITS), size = 100, md5 = "a", date = 3)
        )
        val groups = repository.findExactDuplicates(images)

        val filtered = repository.applyFilter(
            groups,
            FilterCriteria(dateRange = com.duplicatefinder.domain.model.DateRange(2, 3))
        ).single()

        assertOriginal(filtered, originalId = 2, duplicateIds = listOf(3), savings = 100)
    }

    private fun useCase() = FindDuplicatesUseCase(repository, FakeSettingsRepository(0.9f))

    private fun assertOriginal(
        group: DuplicateGroup,
        originalId: Long,
        duplicateIds: List<Long>,
        savings: Long
    ) {
        assertEquals(originalId, group.originalImage?.id)
        assertEquals(originalId, group.images.first().id)
        assertEquals(duplicateIds, group.duplicates.map { it.id })
        assertEquals(savings, group.potentialSavings)
    }

    private fun hashed(
        id: Long,
        hash: String,
        size: Long = 100,
        md5: String? = null,
        date: Long = id
    ): ImageItem = testImage(id, size, dateModified = date)
        .copy(perceptualHash = hash, md5Hash = md5)

    private fun flip(hash: String, positions: List<Int>): String {
        val chars = hash.toCharArray()
        positions.forEach { chars[it] = if (chars[it] == '0') '1' else '0' }
        return String(chars)
    }

    private fun similarity(a: ImageItem, b: ImageItem): Float =
        PerceptualHashCalculator.similarity(a.perceptualHash!!, b.perceptualHash!!)

    private fun bruteForce(images: List<ImageItem>, threshold: Float): List<List<ImageItem>> {
        val processed = mutableSetOf<Long>()
        return images.indices.mapNotNull { i ->
            val base = images[i]
            if (base.id in processed) return@mapNotNull null
            val group = listOf(base) + images.drop(i + 1).filter {
                it.id !in processed && similarity(base, it) >= threshold
            }
            if (group.size < 2) return@mapNotNull null
            processed += group.map { it.id }
            group.sortedBy { it.dateModified }
        }
    }

    private companion object {
        const val BITS = PerceptualHashCalculator.HASH_BITS
    }
}
