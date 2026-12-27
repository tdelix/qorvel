package io.github.zimbrel.qorvel.ui.keys

import io.github.zimbrel.qorvel.ui.live.MainEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShortcutsTest {
    private fun typed(character: Char, place: MainEntry = MainEntry.TV, isTyping: Boolean = false, hasCommand: Boolean = false, isEscape: Boolean = false) =
        shortcutOf(character, isEscape, hasCommand, place, isTyping)

    @Test
    fun eachCharacterDoesItsOwn() {
        assertEquals(
            listOf(Shortcut.FULLSCREEN, Shortcut.LIST, Shortcut.GUIDE, Shortcut.SEARCH, Shortcut.PAUSE, Shortcut.MUTE, Shortcut.HELP, null, null),
            listOf('f', 'L', 'g', '/', ' ', 'M', '?', 'x', '￿').map { typed(it) },
        )
        assertEquals(Shortcut.BACK, typed('\u001B', isEscape = true))
    }

    @Test
    fun nowIsOfTheGuideAlone() {
        assertEquals(Shortcut.NOW, typed('t', MainEntry.GUIDE))
        assertNull(typed('t', MainEntry.TV))
    }

    @Test
    fun whileTypingOnlyEscapeIsOne() {
        Shortcut.entries.mapNotNull { it.character }.forEach { assertNull(typed(it, MainEntry.GUIDE, isTyping = true), "$it") }
        assertEquals(Shortcut.BACK, typed('\u001B', isTyping = true, isEscape = true))
    }

    @Test
    fun aLetterWithCtrlIsNotOne() = assertNull(typed('f', hasCommand = true))

    @Test
    fun theNextLineTakesThePlaceOfOneThatLeft() {
        val before = listOf("a", "b", "c", "d")
        assertEquals("c", lineAfter(before, listOf("a", "c", "d"), "b"))
        assertEquals("c", lineAfter(before, listOf("a", "b", "c"), "d"), "the last one")
        assertEquals("d", lineAfter(before, listOf("a", "d"), "b"), "several at once")
        assertNull(lineAfter(before, emptyList(), "b"))
        assertNull(lineAfter(before, before, "z"))
    }
}
