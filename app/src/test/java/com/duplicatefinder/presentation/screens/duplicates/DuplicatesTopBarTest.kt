package com.duplicatefinder.presentation.screens.duplicates

import org.junit.Assert.assertEquals
import org.junit.Test

class DuplicatesTopBarTest {

    @Test
    fun everyActionStaysInTheBarWhenTheTitleFits() {
        assertEquals(4, visibleActionCount(411f, titleWidthDp = 110f, actionCount = 4))
    }

    @Test
    fun largeFontOnNarrowScreenMovesActionsToTheMenu() {
        // One icon plus the menu button leave 196dp for the title.
        assertEquals(1, visibleActionCount(320f, titleWidthDp = 160f, actionCount = 4))
        assertEquals(0, visibleActionCount(320f, titleWidthDp = 220f, actionCount = 4))
    }

    @Test
    fun menuButtonTakesOneOfTheSlots() {
        // Three slots for four actions: two icons and the menu.
        assertEquals(2, visibleActionCount(320f, titleWidthDp = 120f, actionCount = 4))
    }

    @Test
    fun aTitleWiderThanTheBarNeverYieldsNegativeCounts() {
        assertEquals(0, visibleActionCount(320f, titleWidthDp = 400f, actionCount = 4))
    }
}
