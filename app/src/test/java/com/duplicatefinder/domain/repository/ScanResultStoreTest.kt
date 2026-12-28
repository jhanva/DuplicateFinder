package com.duplicatefinder.domain.repository

import com.duplicatefinder.domain.model.GalleryFingerprint
import com.duplicatefinder.domain.model.ScanMode
import com.duplicatefinder.domain.testImage
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ScanResultStoreTest {

    private val folders = setOf("Camera")
    private val first = testImage(id = 1, size = 10)
    private val second = testImage(id = 2, size = 10)
    private val gallery = GalleryFingerprint()
        .plus(first.id, first.dateModified, first.size)
        .plus(second.id, second.dateModified, second.size)

    private fun store(mode: ScanMode) = ScanResultStore().apply {
        save(emptyList(), folders, mode, 0.9f, gallery)
    }

    @Test
    fun `threshold invalidates only similar scans`() {
        assertNull(
            store(ScanMode.EXACT_AND_SIMILAR)
                .get(folders, ScanMode.EXACT_AND_SIMILAR, 0.8f, gallery)
        )
        assertNotNull(store(ScanMode.EXACT).get(folders, ScanMode.EXACT, 0.8f, gallery))
    }

    @Test
    fun `gallery changes invalidate the snapshot`() {
        val added = gallery.plus(3, 3, 10)
        val edited = GalleryFingerprint()
            .plus(first.id, first.dateModified + 1, first.size)
            .plus(second.id, second.dateModified, second.size)

        listOf(added, edited, gallery.minus(listOf(second))).forEach {
            assertNull(store(ScanMode.EXACT).get(folders, ScanMode.EXACT, 0.9f, it))
        }
    }

    @Test
    fun `deletions reported by the app keep the snapshot valid`() {
        val store = store(ScanMode.EXACT)

        store.updateGroups(emptyList(), listOf(second))

        val remaining = GalleryFingerprint().plus(first.id, first.dateModified, first.size)
        assertNotNull(store.get(folders, ScanMode.EXACT, 0.9f, remaining))
    }
}
