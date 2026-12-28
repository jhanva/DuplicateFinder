package com.duplicatefinder.presentation.screens.review

import com.duplicatefinder.domain.BaseImageRepositoryFake
import com.duplicatefinder.domain.BaseOverlayModelBundleRepositoryFake
import com.duplicatefinder.domain.BaseOverlayRepositoryFake
import com.duplicatefinder.domain.BaseQualityRepositoryFake
import com.duplicatefinder.domain.BaseTrashRepositoryFake
import com.duplicatefinder.domain.FakeSettingsRepository
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.ImageQualityMetrics
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.testOverlayDetection
import com.duplicatefinder.domain.usecase.MoveToTrashUseCase
import com.duplicatefinder.domain.usecase.ScanOverlayCandidatesUseCase
import com.duplicatefinder.domain.usecase.ScanQualityImagesUseCase
import com.duplicatefinder.domain.usecase.ScanResolutionImagesUseCase
import com.duplicatefinder.presentation.screens.overlay.OverlayReviewViewModel
import com.duplicatefinder.presentation.screens.overlay.SamsungGalleryEditIntentFactory
import com.duplicatefinder.presentation.screens.quality.QualityReviewViewModel
import com.duplicatefinder.presentation.screens.resolution.ResolutionReviewViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/** Behaviour shared by the quality, resolution and overlay review screens. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewProgressRegressionTest {

    private val dispatcher = StandardTestDispatcher()

    // Image 2 arrives in a second batch and sorts before image 1 in all three queues.
    private val first = testImage(id = 1, size = 100).copy(width = 1600, height = 1200)
    private val later = testImage(id = 2, size = 200).copy(width = 640, height = 480)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `quality keeps pending items inserted before the current one`() = runTest(dispatcher) {
        val images = GatedImageRepository()
        val viewModel = quality(images)
        viewModel.startReview()
        advanceUntilIdle()
        images.gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1L, viewModel.uiState.value.currentItem?.image?.id)
        val queue = viewModel.uiState.value.filteredQualityItems
        viewModel.keepCurrent()

        assertEquals(2L, viewModel.uiState.value.currentItem?.image?.id)
        assertSame(queue, viewModel.uiState.value.filteredQualityItems)
    }

    @Test
    fun `resolution keeps pending items inserted before the current one`() = runTest(dispatcher) {
        val images = GatedImageRepository()
        val viewModel = resolution(images)
        viewModel.startReview()
        advanceUntilIdle()
        images.gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1L, viewModel.uiState.value.currentItem?.image?.id)
        val queue = viewModel.uiState.value.filteredResolutionItems
        viewModel.markCurrentForTrash()

        assertEquals(2L, viewModel.uiState.value.currentItem?.image?.id)
        assertSame(queue, viewModel.uiState.value.filteredResolutionItems)
    }

    @Test
    fun `overlay keeps pending items inserted before the current one`() = runTest(dispatcher) {
        val images = GatedImageRepository()
        val viewModel = overlay(images)
        viewModel.startReview()
        advanceUntilIdle()
        images.gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1L, viewModel.uiState.value.currentItem?.image?.id)
        val queue = viewModel.uiState.value.filteredOverlayItems
        viewModel.keepCurrent()

        assertEquals(2L, viewModel.uiState.value.currentItem?.image?.id)
        assertSame(queue, viewModel.uiState.value.filteredOverlayItems)
    }

    @Test
    fun `quality does not rescan or lose decisions when started again`() = runTest(dispatcher) {
        val images = GatedImageRepository(open = true)
        val viewModel = quality(images)
        viewModel.startReview()
        advanceUntilIdle()
        viewModel.keepCurrent()
        val decided = viewModel.uiState.value

        viewModel.startReview()
        advanceUntilIdle()

        assertEquals(decided, viewModel.uiState.value)
        assertEquals(1, images.scans)
    }

    @Test
    fun `resolution does not rescan or lose decisions when started again`() = runTest(dispatcher) {
        val images = GatedImageRepository(open = true)
        val viewModel = resolution(images)
        viewModel.startReview()
        advanceUntilIdle()
        viewModel.keepCurrent()
        val decided = viewModel.uiState.value

        viewModel.startReview()
        advanceUntilIdle()

        assertEquals(decided, viewModel.uiState.value)
        assertEquals(1, images.scans)
    }

    @Test
    fun `overlay does not rescan or lose decisions when started again`() = runTest(dispatcher) {
        val images = GatedImageRepository(open = true)
        val viewModel = overlay(images)
        viewModel.startReview()
        advanceUntilIdle()
        viewModel.keepCurrent()
        val decided = viewModel.uiState.value

        viewModel.startReview()
        advanceUntilIdle()

        assertEquals(decided, viewModel.uiState.value)
        assertEquals(1, images.scans)
    }

    @Test
    fun `cancelled scans are not reported as errors`() = runTest(dispatcher) {
        val images = GatedImageRepository(failure = CancellationException("cancelled"))
        val quality = quality(images)
        val resolution = resolution(images)
        val overlay = overlay(images)

        quality.startReview()
        resolution.startReview()
        overlay.startReview()
        advanceUntilIdle()

        assertNull(quality.uiState.value.error)
        assertNull(resolution.uiState.value.error)
        assertNull(overlay.uiState.value.error)
        assertFalse(quality.uiState.value.isScanning)
        assertFalse(resolution.uiState.value.isScanning)
        assertFalse(overlay.uiState.value.isScanning)
    }

    @Test
    fun `a scan that failed without results can be started again`() = runTest(dispatcher) {
        val images = GatedImageRepository(failure = IllegalStateException("boom"))
        val viewModel = quality(images)
        viewModel.startReview()
        advanceUntilIdle()

        viewModel.startReview()
        advanceUntilIdle()

        assertEquals(2, images.scans)
    }

    private inner class GatedImageRepository(
        open: Boolean = false,
        private val failure: Exception? = null
    ) : BaseImageRepositoryFake() {
        val gate = CompletableDeferred<Unit>().apply { if (open) complete(Unit) }
        var scans = 0

        override suspend fun getImageCount(folders: Set<String>): Int {
            scans++
            return 2
        }

        // One image per batch, so that each scan publishes its results twice.
        override suspend fun getImagesBatch(
            folders: Set<String>,
            limit: Int,
            offset: Int
        ): List<ImageItem> {
            failure?.let { throw it }
            if (offset > 0) gate.await()
            return listOf(first, later).drop(offset).take(1)
        }
    }

    private fun settings() = FakeSettingsRepository().apply {
        runBlocking { setScanFolders(setOf("Camera")) }
    }

    private fun trash() = MoveToTrashUseCase(object : BaseTrashRepositoryFake() {})

    private fun quality(images: BaseImageRepositoryFake): QualityReviewViewModel {
        val repository = object : BaseQualityRepositoryFake() {
            override suspend fun calculateQualityMetrics(image: ImageItem): ImageQualityMetrics {
                val value = if (image.id == later.id) 0.1f else 0.9f
                return ImageQualityMetrics(sharpness = value, detailDensity = value, blockiness = 0.1f)
            }
        }
        return QualityReviewViewModel(
            settings(),
            images,
            ScanQualityImagesUseCase(images, repository, dispatcher),
            trash()
        )
    }

    private fun resolution(images: BaseImageRepositoryFake) = ResolutionReviewViewModel(
        settings(),
        images,
        ScanResolutionImagesUseCase(images, dispatcher),
        trash()
    )

    private fun overlay(images: BaseImageRepositoryFake): OverlayReviewViewModel {
        val repository = object : BaseOverlayRepositoryFake() {
            override suspend fun detectOverlayCandidates(
                images: List<ImageItem>,
                modelVersion: String
            ) = images.map {
                val score = if (it.id == later.id) 0.95f else 0.7f
                testOverlayDetection(it, score = score, modelVersion = modelVersion)
            }
        }
        return OverlayReviewViewModel(
            settings(),
            images,
            ScanOverlayCandidatesUseCase(
                images,
                repository,
                BaseOverlayModelBundleRepositoryFake(),
                dispatcher
            ),
            SamsungGalleryEditIntentFactory(
                deviceManufacturer = "samsung",
                requiredMessage = "required",
                advisoryMessage = "advisory",
                isSamsungGalleryInstalled = { true }
            ),
            "launch failed",
            "no changes",
            trash()
        )
    }
}
