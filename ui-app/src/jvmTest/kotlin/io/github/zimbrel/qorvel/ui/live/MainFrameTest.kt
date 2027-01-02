package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainFrameTest {
    private val phone = WindowSizeClass(WidthClass.COMPACT, HeightClass.REGULAR)
    private val phoneSideways = WindowSizeClass(WidthClass.EXPANDED, HeightClass.SHORT)
    private val tablet = WindowSizeClass(WidthClass.MEDIUM, HeightClass.REGULAR)

    @Test
    fun thePlacesAreInOrder() {
        assertEquals(listOf("TV", "GUIDE", "MOVIES", "SERIES", "SEARCH", "SETTINGS"), MainEntry.entries.map { it.name })
    }

    @Test
    fun thePhoneKeepsFiveEntriesHoweverItIsHeldAndTheSeriesHaveTheirOwnElsewhere() {
        val five = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.MOVIES, MainEntry.SEARCH, MainEntry.SETTINGS)
        assertEquals(five, menuOf(MainEntry.entries, phone))
        assertEquals(five, menuOf(MainEntry.entries, phoneSideways))
        assertEquals(MainEntry.entries.toList(), menuOf(MainEntry.entries, tablet))
    }

    @Test
    fun aProfileShownNeitherHasNoEntryForThem() {
        listOf(phone, phoneSideways, tablet).forEach { assertEquals(listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SEARCH, MainEntry.SETTINGS), menuOf(WITHOUT_TITLES, it)) }
    }

    @Test
    fun theMenuIsAtTheBottomOnlyOfANarrowWindowHeldUpright() {
        assertTrue(menuAtBottom(WidthClass.COMPACT, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.COMPACT, HeightClass.SHORT))
        assertFalse(menuAtBottom(WidthClass.MEDIUM, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.EXPANDED, HeightClass.REGULAR))
    }
}
