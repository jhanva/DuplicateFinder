package com.duplicatefinder.resources

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AndroidResourcesTest {

    private val res = File("src/main/res")
    private val document = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(File(res, "values/strings.xml"))

    private fun elements(parent: Element, tag: String): List<Element> {
        val nodes = parent.getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun plural(name: String, quantity: String, vararg args: Any): String {
        val plurals = elements(document.documentElement, "plurals")
            .single { it.getAttribute("name") == name }
        val items = elements(plurals, "item")
        assertEquals(listOf("one", "other"), items.map { it.getAttribute("quantity") })
        return items.single { it.getAttribute("quantity") == quantity }
            .textContent
            .format(*args)
    }

    @Test
    fun filterCountsAgreeWithTotal() {
        mapOf(
            "quality_filter_showing" to "scanned image",
            "resolution_filter_showing" to "scanned image",
            "overlay_filter_showing" to "detected candidate"
        ).forEach { (name, noun) ->
            assertEquals("Showing 0 of 1 $noun", plural(name, "one", 0, 1))
            assertEquals("Showing 1 of 2 ${noun}s", plural(name, "other", 1, 2))
        }
    }

    @Test
    fun countsUseSingularAndPluralText() {
        assertEquals("1 group found", plural("duplicates_groups", "one", 1))
        assertEquals("2 groups found", plural("duplicates_groups", "other", 2))
        assertEquals("1 item", plural("trash_items", "one", 1))
        assertEquals("0 items", plural("trash_items", "other", 0))
        assertEquals("Items will be deleted after 1 day", plural("trash_auto_delete", "one", 1))
        assertEquals("Items will be deleted after 30 days", plural("trash_auto_delete", "other", 30))
    }

    @Test
    fun dialogMessagesAgreeWithCount() {
        assertEquals(
            "1 image will be moved to trash. You can restore it before it is auto-deleted.",
            plural("dialog_delete_message", "one", 1)
        )
        assertEquals(
            "2 images will be moved to trash. You can restore them before they are auto-deleted.",
            plural("dialog_delete_message", "other", 2)
        )
        assertEquals(
            "1 image will be permanently deleted. This action cannot be undone.",
            plural("dialog_delete_permanent_message", "one", 1)
        )
        assertEquals(
            "2 images will be permanently deleted. This action cannot be undone.",
            plural("dialog_delete_permanent_message", "other", 2)
        )
        assertEquals(
            "1 image will be restored to its original location.",
            plural("dialog_restore_message", "one", 1)
        )
        assertEquals(
            "2 images will be restored to their original location.",
            plural("dialog_restore_message", "other", 2)
        )
    }

    @Test
    fun scoreRangeDescriptionsKeepBothBounds() {
        val strings = elements(document.documentElement, "string")
            .associate { it.getAttribute("name") to it.textContent }
        assertEquals(
            "Only images with a score in this range will appear in the queue: 20-60.",
            strings.getValue("quality_filter_description").format(20, 60)
        )
        assertEquals(
            "Only candidates with a score in this range will appear in the queue: 20-60.",
            strings.getValue("overlay_filter_description").format(20, 60)
        )
    }

    @Test
    fun launcherIconsNeedNoVersionQualifier() {
        assertFalse(File(res, "mipmap-anydpi-v26").exists())
        assertTrue(File(res, "mipmap-anydpi/ic_launcher.xml").isFile)
        assertTrue(File(res, "mipmap-anydpi/ic_launcher_round.xml").isFile)
    }
}
