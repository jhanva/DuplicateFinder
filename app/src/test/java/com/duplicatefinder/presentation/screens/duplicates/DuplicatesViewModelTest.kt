package com.duplicatefinder.presentation.screens.duplicates

import com.duplicatefinder.domain.BaseImageRepositoryFake
import com.duplicatefinder.domain.BaseTrashRepositoryFake
import com.duplicatefinder.domain.FakeSettingsRepository
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.GalleryFingerprint
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.ScanMode
import com.duplicatefinder.domain.repository.GalleryFingerprintProvider
import com.duplicatefinder.domain.repository.ScanResultStore
import com.duplicatefinder.domain.testImage
import com.duplicatefinder.domain.usecase.FilterImagesUseCase
import com.duplicatefinder.domain.usecase.FindDuplicatesUseCase
import com.duplicatefinder.domain.usecase.MoveToTrashUseCase
import com.duplicatefinder.domain.usecase.ScanImagesUseCase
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
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DuplicatesViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `mass selection and deletion of 100k duplicates keeps the cache coherent`() =
        runTest(dispatcher) {
            val images = List(100_001) { testImageLight(it + 1L) }
            val group = DuplicateGroup(
                id = "g",
                images = images,
                matchType = MatchType.EXACT,
                similarityScore = 1f,
                totalSize = images.size.toLong(),
                potentialSavings = images.size - 1L
            )
            val folders = setOf("Camera")
            val gallery = images.fold(GalleryFingerprint()) { acc, image ->
                acc.plus(image.id, image.dateModified, image.size)
            }
            val store = ScanResultStore().apply {
                save(listOf(group), folders, ScanMode.EXACT_AND_SIMILAR, 0.9f, gallery)
            }
            val settings = FakeSettingsRepository().apply {
                runBlocking { setScanFolders(folders) }
            }
            val repository = BaseImageRepositoryFake()
            val viewModel = DuplicatesViewModel(
                settingsRepository = settings,
                scanImagesUseCase = ScanImagesUseCase(repository, dispatcher),
                findDuplicatesUseCase = FindDuplicatesUseCase(repository, settings),
                filterImagesUseCase = FilterImagesUseCase(repository),
                moveToTrashUseCase = MoveToTrashUseCase(BaseTrashRepositoryFake()),
                scanResultStore = store,
                galleryFingerprintProvider = object : GalleryFingerprintProvider {
                    override suspend fun getGalleryFingerprint(folders: Set<String>) = gallery
                }
            )
            advanceUntilIdle()

            viewModel.selectAllDuplicates()
            assertEquals(100_000, viewModel.uiState.value.selectedCount)

            viewModel.deleteSelectedImages()
            advanceUntilIdle()

            assertEquals(0, viewModel.uiState.value.selectedCount)
            assertEquals(emptyList<DuplicateGroup>(), viewModel.uiState.value.duplicateGroups)
            val remaining = images.first().let {
                GalleryFingerprint().plus(it.id, it.dateModified, it.size)
            }
            assertNotNull(
                store.get(folders, ScanMode.EXACT_AND_SIMILAR, 0.9f, remaining)
            )
        }

    private val template: ImageItem by lazy { testImage(id = 0, size = 1) }

    // One Mockito Uri per image would dominate the test.
    private fun testImageLight(id: Long) = template.copy(id = id, dateModified = id)
}
