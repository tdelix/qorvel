package io.github.zimbrel.qorvel.tv.player.libvlc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.IntBuffer

/** What shows of the subtitles, in an image as large as the picture whose rows are longer than what they hold. */
class SubtitleReaderTest {
    private fun image(vararg rows: String) =
        IntBuffer.wrap(rows.flatMap { row -> row.map { if (it == '#') 0xFF000000.toInt() else if (it == '.') 0x00FFFFFF else -1 } }.toIntArray())

    @Test
    fun theSmallestPartThatHoldsThemAllIsKept() {
        assertEquals(Shown(1, 1, 3, 2), shownPart(image(".....|", "..##.|", ".#...|", ".....|"), stride = 6, width = 5, height = 4))
        assertEquals(Shown(0, 0, 5, 1), shownPart(image("#####|"), stride = 6, width = 5, height = 1))
    }

    @Test
    fun nothingIsKeptOfAnImageThatShowsNothing() {
        assertNull("what lies past the row does not show", shownPart(image(".....|", ".....|"), stride = 6, width = 5, height = 2))
    }
}
