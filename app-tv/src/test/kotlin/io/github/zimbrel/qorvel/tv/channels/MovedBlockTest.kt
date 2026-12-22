package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovedBlockTest {

    /** Scattered places, put at every place the block may take, read as a copy made by hand. */
    @Test
    fun aBlockOfScatteredPlacesReadsAsTheListMovedByHand() {
        val items = (0..<12).map { "c$it" }
        val block = listOf(1, 4, 5, 9)
        val others = items.filterIndexed { index, _ -> index !in block }
        for (to in 0..others.size) {
            val expected = others.take(to) + block.map(items::get) + others.drop(to)
            val moved = MovedBlock.at(items, block.shuffled(), to)
            assertEquals("at $to", expected, moved.toList())
            assertEquals(expected.size, moved.size)
            for (item in items) assertEquals("$item at $to", expected.indexOf(item), moved.indexOf(item))
            assertEquals(-1, moved.indexOf("none"))
            assertTrue("c4" in moved)
            assertFalse("none" in moved)
        }
    }

    @Test
    fun aBlockGoesAfterOrBeforeANeighbourOrFirst() {
        val items = listOf("a", "b", "c", "d", "e", "f")
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), MovedBlock.of(items, listOf("e", "b"), after = "d", before = "f").toList())
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), MovedBlock.of(items, listOf("b", "e"), after = "d", before = null).toList())
        assertEquals(listOf("b", "e", "a", "c", "d", "f"), MovedBlock.of(items, listOf("b", "e"), after = null, before = "a").toList())
        assertEquals(listOf("b", "e", "a", "c", "d", "f"), MovedBlock.of(items, listOf("b", "e"), after = null, before = null).toList())
        assertEquals("a neighbour gone: before it then", listOf("a", "c", "b", "e", "d", "f"), MovedBlock.of(items, listOf("b", "e"), after = "x", before = "d").toList())
        assertEquals("nothing there", items, MovedBlock.of(items, listOf("x"), after = "d", before = null))
    }

    /** The groups may hold tens of thousands of channels: making the block reads none of them. */
    @Test
    fun makingABlockReadsNoneOfTheList() {
        var reads = 0
        val items = object : AbstractList<Int>(), RandomAccess {
            override val size = 10_000
            override fun get(index: Int): Int = index.also { reads++ }
        }
        val moved = MovedBlock.at(items, (0..<300).map { it * 30 }, 5_000)
        assertEquals(0, reads)
        assertEquals(0, moved[5_000])
        assertEquals(1, reads)
        assertEquals(1, moved[0])
    }
}
