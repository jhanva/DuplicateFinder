package com.duplicatefinder.util.image

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class ImageProcessorSampleSizeTest {

    private val processor = ImageProcessor(Mockito.mock(Context::class.java))

    @Test
    fun `common aspect ratios keep their sample size`() {
        assertEquals(8, processor.calculateSampleSize(4000, 3000, 256, 256))
        assertEquals(8, processor.calculateSampleSize(4032, 2268, 256, 256))
        assertEquals(1, processor.calculateSampleSize(200, 100, 256, 256))
    }

    @Test
    fun `panoramas stay within the pixel budget`() {
        listOf(20_000 to 500, 500 to 20_000, 100_000 to 300).forEach { (width, height) ->
            val sample = processor.calculateSampleSize(width, height, 256, 256)

            assertTrue((width / sample) * (height / sample) <= 256 * 256 * 8)
        }
    }
}
