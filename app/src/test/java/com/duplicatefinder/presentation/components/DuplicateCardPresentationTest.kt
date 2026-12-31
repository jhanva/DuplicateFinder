package com.duplicatefinder.presentation.components

import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.domain.testImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateCardPresentationTest {

    private fun image(id: Long, path: String, folder: String = "Camera") =
        testImage(id = id, size = 10L).copy(path = path, folderName = folder)

    @Test
    fun sameDirectoryKeepsThePlainFolderName() {
        val labels = folderLabels(
            listOf(
                image(1, "/storage/emulated/0/DCIM/Camera/a.jpg"),
                image(2, "/storage/emulated/0/DCIM/Camera/b.jpg")
            )
        )

        assertEquals(mapOf(1L to "Camera", 2L to "Camera"), labels)
    }

    @Test
    fun homonymousFoldersShowTheShortestDistinctParent() {
        val labels = folderLabels(
            listOf(
                image(1, "/storage/emulated/0/DCIM/Camera/a.jpg"),
                image(2, "/storage/emulated/0/Backup/Camera/a.jpg"),
                image(3, "/storage/1A2B-3C4D/DCIM/Camera/a.jpg"),
                image(4, "/storage/emulated/0/DCIM/Screenshots/a.jpg", "Screenshots")
            )
        )

        assertEquals("Camera (Internal storage/DCIM)", labels[1L])
        assertEquals("Camera (Internal storage/Backup)", labels[2L])
        assertEquals("Camera (1A2B-3C4D/DCIM)", labels[3L])
        assertEquals("Screenshots", labels[4L])
    }

    @Test
    fun blankFolderNameFallsBackToThePath() {
        val labels = folderLabels(listOf(image(1, "/storage/emulated/0/Download/a.jpg", "")))

        assertEquals("Download", labels[1L])
    }

    @Test
    fun exactGroupsNeverShowQuality() {
        assertNull(visibleQualityHint(MatchType.EXACT, QualityHint.HIGHER))
        assertEquals(QualityHint.HIGHER, visibleQualityHint(MatchType.SIMILAR, QualityHint.HIGHER))
        assertEquals(QualityHint.LOWER, visibleQualityHint(MatchType.BOTH, QualityHint.LOWER))
        assertNull(visibleQualityHint(MatchType.BOTH, null))
    }

    @Test
    fun narrowScreensStillShowTwoThumbnails() {
        // 320dp screen minus list and card padding.
        val available = 264f

        val pair = thumbnailWidthDp(available, fontScale = 1f, imageCount = 2)
        val many = thumbnailWidthDp(available, fontScale = 1f, imageCount = 5)

        assertEquals(128f, pair, 0.01f)
        assertTrue(many * 2 + TILE_GAP_DP < available)
    }

    @Test
    fun largeFontsAndWideScreensKeepBoundedThumbnails() {
        assertEquals(220f, thumbnailWidthDp(264f, fontScale = 2f, imageCount = 1), 0.01f)
        assertEquals(220f, thumbnailWidthDp(556f, fontScale = 2f, imageCount = 2), 0.01f)
        assertTrue(thumbnailWidthDp(556f, fontScale = 1f, imageCount = 8) in 112f..220f)
    }
}
