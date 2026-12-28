package com.duplicatefinder.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.duplicatefinder.data.local.db.dao.OverlayDetectionDao
import com.duplicatefinder.domain.model.OverlayModelExecutionException
import com.duplicatefinder.domain.repository.OverlayModelBundleInfo
import com.duplicatefinder.domain.repository.OverlayModelRuntime
import com.duplicatefinder.domain.repository.OverlayModelBundleRepository
import com.duplicatefinder.domain.testImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import com.duplicatefinder.domain.repository.OverlayDetectorOutputFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.Mockito
import java.io.File

class OverlayRepositoryImplTest {

    @Test
    fun `analyze bitmap does not silently fallback when active bundle inference fails`() {
        val runtime = Mockito.mock(OverlayOnnxRuntime::class.java)
        val bundleInfo = bundleInfo()
        val expected = OverlayModelExecutionException("Overlay model bundle failed during detection.")
        val bitmap = Mockito.mock(Bitmap::class.java)
        Mockito.`when`(runtime.analyze(bitmap, bundleInfo)).thenThrow(expected)

        val repository = OverlayRepositoryImpl(
            overlayDetectionDao = Mockito.mock(OverlayDetectionDao::class.java),
            context = Mockito.mock(Context::class.java),
            overlayModelBundleRepository = Mockito.mock(OverlayModelBundleRepository::class.java),
            overlayOnnxRuntime = runtime
        )

        try {
            repository.analyzeBitmap(bitmap, bundleInfo)
            fail("Expected OverlayModelExecutionException")
        } catch (error: OverlayModelExecutionException) {
            assertEquals(expected.message, error.message)
        }
    }

    @Test
    fun `detection propagates model execution failures`() {
        val failure = runCatching {
            detect { throw OverlayModelExecutionException("broken model") }
        }.exceptionOrNull()

        assertEquals("broken model", failure?.message)
    }

    @Test
    fun `detection skips images that cannot be decoded`() {
        val detections = detect(decoder = { null }) { error("not reached") }

        assertEquals(0, detections.size)
    }

    @Test
    fun `detection propagates cancellation`() {
        val failure = runCatching {
            detect { throw CancellationException("cancelled") }
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
    }

    @Test
    fun `detection reports out of memory instead of skipping the image`() {
        val cause = OutOfMemoryError("heap")
        val failure = runCatching {
            detect(decoder = { throw cause }) { error("not reached") }
        }.exceptionOrNull()

        assertTrue(failure is OverlayModelExecutionException)
        assertTrue(generateSequence(failure) { it.cause }.any { it === cause })
    }

    @Test
    fun `unreadable heatmap output is a model failure`() {
        val failure = runCatching {
            requireDecodableOutput(
                floatArrayOf(0f),
                longArrayOf(1, 1, 4, 4),
                OverlayDetectorOutputFormat.HEATMAP
            )
        }.exceptionOrNull()

        assertTrue(failure is OverlayModelExecutionException)
    }

    private fun detect(
        decoder: () -> Bitmap? = { Mockito.mock(Bitmap::class.java) },
        analyze: () -> OverlayAnalysisResult
    ) = runBlocking {
        val bundleInfo = bundleInfo()
        val bundleRepository = object : OverlayModelBundleRepository {
            override suspend fun getActiveBundleInfo() = bundleInfo
            override suspend fun ensureBundleAvailable() = bundleInfo
        }
        val runtime = Mockito.mock(OverlayOnnxRuntime::class.java) { analyze() }
        val repository = OverlayRepositoryImpl(
            overlayDetectionDao = Mockito.mock(OverlayDetectionDao::class.java),
            context = Mockito.mock(Context::class.java),
            overlayModelBundleRepository = bundleRepository,
            overlayOnnxRuntime = runtime
        )
        repository.bitmapDecoder = { decoder() }
        repository.detectOverlayCandidates(
            images = listOf(testImage(id = 1, size = 1)),
            modelVersion = bundleInfo.bundleVersion
        )
    }

    private fun bundleInfo() = OverlayModelBundleInfo(
        bundleVersion = "overlay-bundle-v1",
        runtime = OverlayModelRuntime.ONNX_RUNTIME_ANDROID,
        textDetectorPath = "det.onnx",
        maskRefinerEncoderPath = "enc.onnx",
        maskRefinerDecoderPath = "dec.onnx",
        inputSizeTextDetector = 512,
        inputSizeMaskRefiner = 512
    )
}
