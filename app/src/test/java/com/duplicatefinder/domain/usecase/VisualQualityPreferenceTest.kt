package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.usecase.VisualQualityPreference.Result
import com.duplicatefinder.domain.usecase.VisualQualityPreference.Version
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class VisualQualityPreferenceTest {

    @Test
    fun `larger and sharper is preferred`() {
        assertCompare(Result.PREFER_A, version(width = 4000, height = 3000, sharpness = 0.8f), version())
    }

    @Test
    fun `larger with equivalent quality is preferred regardless of file size and score`() {
        val large = version(width = 4000, height = 3000, sharpness = 0.46f, score = 30f, size = 1)
        assertCompare(Result.PREFER_A, large, version(score = 60f, size = 9_000_000))
    }

    @Test
    fun `larger losing any metric is a conflict even with a higher score`() {
        listOf(
            version(width = 4000, height = 3000, sharpness = 0.4f, score = 99f),
            version(width = 4000, height = 3000, detail = 0.35f, score = 99f),
            version(width = 4000, height = 3000, blockiness = 0.2f, score = 99f),
            version(width = 4000, height = 3000, sharpness = 0.9f, blockiness = 0.2f, score = 99f)
        ).forEach { assertCompare(Result.CONFLICT, it, version()) }
    }

    @Test
    fun `same resolution and equivalent quality is a tie ignoring file size`() {
        assertCompare(Result.TIE, version(size = 10), version(sharpness = 0.55f, size = 9_000_000))
    }

    @Test
    fun `resolution and rotation within tolerance count as equal`() {
        assertCompare(Result.TIE, version(width = 2000, height = 1500), version(width = 1500, height = 2010))
    }

    @Test
    fun `same resolution prefers the clearly better metric`() {
        assertCompare(Result.PREFER_A, version(sharpness = 0.6f), version())
        assertCompare(Result.PREFER_A, version(detail = 0.45f), version())
        assertCompare(Result.PREFER_A, version(), version(blockiness = 0.2f))
    }

    @Test
    fun `same resolution with mixed evidence is a conflict`() {
        assertCompare(Result.CONFLICT, version(sharpness = 0.6f), version(detail = 0.45f))
    }

    @Test
    fun `score never overrides the metrics`() {
        assertCompare(Result.PREFER_A, version(sharpness = 0.6f, score = 40f), version())
        assertCompare(Result.TIE, version(score = 70f), version())
    }

    @Test
    fun `different aspect ratio is a conflict`() {
        assertCompare(Result.CONFLICT, version(width = 4000, height = 4000), version())
    }

    @Test
    fun `invalid data is a conflict`() {
        assertCompare(Result.CONFLICT, version(width = 0), version())
        assertCompare(Result.CONFLICT, version(sharpness = Float.NaN), version())
        assertCompare(Result.CONFLICT, version(score = Float.POSITIVE_INFINITY), version())
        listOf(
            version(sharpness = 1.1f), version(detail = -0.1f), version(blockiness = 2f),
            version(score = 101f), version(score = -1f)
        ).forEach { assertCompare(Result.CONFLICT, it, version()) }
    }

    @Test
    fun `only the unambiguous extremes of three or more versions are hinted`() {
        val best = version(id = 1, width = 4000, height = 3000)
        val middle = version(id = 2)
        val worst = version(id = 3, width = 1000, height = 750)

        val expected = mapOf(best to QualityHint.HIGHER, worst to QualityHint.LOWER)
        assertEquals(expected, VisualQualityPreference.extremes(listOf(middle, worst, best)))
        assertEquals(expected, VisualQualityPreference.extremes(listOf(best, middle, worst)))
    }

    @Test
    fun `equivalent extremes share the hint without picking one`() {
        val versions = listOf(
            version(id = 1), version(id = 2),
            version(id = 3, width = 1000, height = 750), version(id = 4, width = 1000, height = 750)
        )

        assertEquals(
            listOf(QualityHint.HIGHER, QualityHint.HIGHER, QualityHint.LOWER, QualityHint.LOWER),
            versions.map { VisualQualityPreference.extremes(versions)[it] }
        )
    }

    @Test
    fun `extremes are empty for ties, single versions and invalid data`() {
        listOf(
            emptyList(),
            listOf(version()),
            listOf(version(id = 1), version(id = 2)),
            listOf(version(id = 1, sharpness = 0.9f), version(id = 2), version(id = 3, score = 101f))
        ).forEach { assertEquals(emptyMap<Version, QualityHint>(), VisualQualityPreference.extremes(it)) }
    }

    @Test
    fun `extremes match comparing every pair`() {
        val random = Random(7)
        val dimensions =
            listOf(2000 to 1500, 1500 to 2000, 2020 to 1515, 2040 to 1530, 1000 to 750, 4000 to 3000, 2000 to 2000)
        repeat(20_000) {
            val versions = (1L..random.nextLong(2, 7)).map { id ->
                val (width, height) = dimensions.random(random)
                version(
                    id = id,
                    width = width,
                    height = height,
                    sharpness = 0.5f + random.nextInt(3) * 0.04f,
                    detail = 0.4f + random.nextInt(3) * 0.02f,
                    blockiness = 0.1f + random.nextInt(3) * 0.04f
                )
            }

            val expected = versions.mapNotNull { a ->
                val results = versions.filter { it !== a }.map { VisualQualityPreference.compare(a, it) }
                val beats = Result.PREFER_A in results
                val beaten = Result.PREFER_B in results
                when {
                    Result.CONFLICT in results || beats == beaten -> null
                    else -> a to if (beats) QualityHint.HIGHER else QualityHint.LOWER
                }
            }.toMap()

            assertEquals("$versions", expected, VisualQualityPreference.extremes(versions))
        }
    }

    private fun assertCompare(expected: Result, a: Version, b: Version) {
        val mirrored = when (expected) {
            Result.PREFER_A -> Result.PREFER_B
            Result.PREFER_B -> Result.PREFER_A
            else -> expected
        }
        assertEquals(expected, VisualQualityPreference.compare(a, b))
        assertEquals(mirrored, VisualQualityPreference.compare(b, a))
    }

    private fun version(
        id: Long = 1,
        width: Int = 2000,
        height: Int = 1500,
        sharpness: Float = 0.5f,
        detail: Float = 0.4f,
        blockiness: Float = 0.1f,
        score: Float = 50f,
        size: Long = 100
    ) = Version(
        image = testImage(id = id, size = size).copy(width = width, height = height),
        metrics = ImageQualityMetrics(sharpness, detail, blockiness),
        score = score
    )
}
