package com.duplicatefinder.domain.usecase

import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.usecase.VisualQualityPreference.Result
import com.duplicatefinder.domain.usecase.VisualQualityPreference.Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun `same resolution with mixed or contradicting evidence is a conflict`() {
        assertCompare(Result.CONFLICT, version(sharpness = 0.6f), version(detail = 0.45f))
        assertCompare(Result.CONFLICT, version(sharpness = 0.6f, score = 40f), version())
        assertCompare(Result.CONFLICT, version(score = 70f), version())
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
    }

    @Test
    fun `recommend picks the best version in any order`() {
        val best = version(id = 3, width = 4000, height = 3000)
        val group = listOf(version(id = 1), version(id = 2, width = 1000, height = 750), best)

        assertEquals(best, VisualQualityPreference.recommend(group))
        assertEquals(best, VisualQualityPreference.recommend(group.reversed()))
    }

    @Test
    fun `recommend picks the clearly better of two nearly equal resolutions`() {
        val sharper = version(id = 1, sharpness = 0.7f)
        val slightlyLarger = version(id = 2, width = 2010)

        assertEquals(sharper, VisualQualityPreference.recommend(listOf(slightlyLarger, sharper)))
    }

    @Test
    fun `recommend keeps a stable choice among equivalent best versions`() {
        val group = listOf(version(id = 2), version(id = 1), version(id = 3, width = 1000, height = 750))

        assertEquals(1L, VisualQualityPreference.recommend(group)?.image?.id)
        assertEquals(1L, VisualQualityPreference.recommend(group.reversed())?.image?.id)
    }

    @Test
    fun `recommend returns nothing on conflict, full tie or no comparison`() {
        val degraded = version(id = 1, width = 4000, height = 3000, sharpness = 0.3f)

        assertNull(VisualQualityPreference.recommend(listOf(degraded, version(id = 2))))
        assertNull(VisualQualityPreference.recommend(listOf(version(id = 1), version(id = 2))))
        assertNull(VisualQualityPreference.recommend(listOf(version())))
        assertNull(VisualQualityPreference.recommend(emptyList()))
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
