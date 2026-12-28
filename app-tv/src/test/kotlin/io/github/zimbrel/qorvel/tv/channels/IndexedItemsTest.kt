package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexedItemsTest {

    /** Counts the comparisons; [hash] may be the same for several. */
    private class Item(val name: String, val hash: Int = name.hashCode()) {
        override fun hashCode() = hash

        override fun equals(other: Any?): Boolean {
            comparisons++
            return other is Item && other.name == name
        }
    }

    @Test
    fun eachItemIsAtItsPlace() {
        listOf(0, 1, 2, 3, 100, 1_000).forEach { size ->
            val names = List(size) { "item $it" }
            val items = IndexedItems(names)
            assertEquals(names, items)
            names.forEachIndexed { index, name -> assertEquals(index, items.indexOf(String(name.toCharArray()))) }
            assertEquals(-1, items.indexOf("gone"))
        }
    }

    /** As in any list. */
    @Test
    fun anItemMetTwiceIsAtItsFirstPlace() = assertEquals(listOf(0, 1, 1), IndexedItems(listOf("a", "b", "b", "a")).let { listOf(it.indexOf("a"), it.indexOf("b"), it.indexOf("b")) })

    @Test
    fun itemsOfOneHashAreToldApart() {
        val items = IndexedItems(List(5) { Item("$it", hash = -7) })
        assertEquals(listOf(0, 1, 2, 3, 4), List(5) { items.indexOf(Item("$it", hash = -7)) })
        assertEquals(-1, items.indexOf(Item("5", hash = -7)))
    }

    @Test
    fun aPlaceIsFoundWithoutGoingThroughTheList() {
        val items = IndexedItems(List(30_000) { Item("item $it") })
        comparisons = 0
        assertEquals(29_999, items.indexOf(Item("item 29999")))
        assertEquals(-1, items.indexOf(Item("gone")))
        assertTrue("$comparisons", comparisons < 100)
    }

    private companion object {
        var comparisons = 0
    }
}
