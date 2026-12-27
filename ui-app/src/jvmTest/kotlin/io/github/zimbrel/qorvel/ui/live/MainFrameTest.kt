package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.WidthClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainFrameTest {
    @Test
    fun theMenuIsFiveEntriesInOrder() {
        assertEquals(listOf("TV", "GUIDE", "MOVIES", "SEARCH", "SETTINGS"), MainEntry.entries.map { it.name })
    }

    @Test
    fun theMenuIsAtTheBottomOnlyOfANarrowWindowHeldUpright() {
        assertTrue(menuAtBottom(WidthClass.COMPACT, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.COMPACT, HeightClass.SHORT))
        assertFalse(menuAtBottom(WidthClass.MEDIUM, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.EXPANDED, HeightClass.REGULAR))
    }
}
