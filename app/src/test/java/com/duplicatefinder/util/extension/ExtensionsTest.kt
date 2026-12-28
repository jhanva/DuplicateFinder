package com.duplicatefinder.util.extension

import org.junit.Assert.assertEquals
import org.junit.Test

class ExtensionsTest {

    @Test
    fun `formatFileSize switches unit at each boundary`() {
        assertEquals("1023 B", 1023L.formatFileSize())
        assertEquals("1.0 KB", 1024L.formatFileSize())
        assertEquals("1.0 MB", (1024L * 1024).formatFileSize())
        assertEquals("1.00 GB", (1024L * 1024 * 1024).formatFileSize())
    }

    @Test
    fun `formatMegapixels keeps one decimal`() {
        assertEquals("12.2 MP", 12.19f.formatMegapixels())
    }

    @Test
    fun `pluralize handles one, many and custom plural`() {
        assertEquals("1 image", 1.pluralize("image"))
        assertEquals("0 images", 0.pluralize("image"))
        assertEquals("2 copies", 2.pluralize("copy", "copies"))
    }
}
