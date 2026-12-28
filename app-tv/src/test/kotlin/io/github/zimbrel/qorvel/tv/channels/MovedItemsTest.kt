package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MovedItemsTest {

    private val items = listOf("a", "b", "c", "d", "e")

    @Test
    fun anItemMovedFromAnywhereToAnywhereIsWhereACopyWouldHaveIt() {
        for (from in items.indices) for (to in items.indices) {
            val copy = items.toMutableList().apply { add(to, removeAt(from)) }
            val moved = MovedItems(items, from, to)
            assertEquals("$from to $to", copy, moved)
            assertEquals("$from to $to", copy.indices.toList(), copy.map(moved::indexOf))
            assertEquals(-1, moved.indexOf("z"))
            assertTrue("c" in moved && "z" !in moved)
        }
    }

    @Test
    fun anItemGoesNextToItsNeighboursWhereverTheyAre() {
        assertEquals(listOf("b", "c", "a", "d", "e"), items.moving("a", after = "c", before = "d"))
        assertEquals(listOf("a", "e", "b", "c", "d"), items.moving("e", after = "a", before = "b"))
        assertEquals(listOf("d", "a", "b", "c", "e"), items.moving("d", after = null, before = "a"))
        assertEquals("only the next one is left", listOf("b", "c", "a", "d", "e"), items.moving("a", after = "z", before = "d"))
        assertEquals(listOf("a", "b", "c", "e", "d"), items.moving("d", after = "e", before = null))
        assertSame("there already", items, items.moving("b", after = "a", before = "c"))
        assertSame(items, items.moving("b", after = "z", before = null))
        assertSame(items, items.moving("z", after = "a", before = "b"))
    }
}
