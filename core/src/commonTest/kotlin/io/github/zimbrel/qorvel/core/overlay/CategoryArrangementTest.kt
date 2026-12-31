package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.sources.ReadCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The order a profile gives the categories of the movies or of the series, and what it does of those that come and go. */
class CategoryArrangementTest {

    private fun delivered(vararg keys: String) = keys.mapIndexed { order, key -> ReadCategory(key, "Name $key", order) }

    private fun CategoryArrangement.told(categories: List<ReadCategory>) = sorted(categories).joinToString("") { it.key }

    /** As the screen moves one: [after] and [before] are its neighbours there. */
    private fun CategoryArrangement.moved(categories: List<ReadCategory>, key: String, after: String?, before: String?) =
        copy(places = places + assertNotNull(placesBetween(categories, key, after, before)).mapValues { OrderPosition(it.value, "device") })

    @Test
    fun withoutAGestureTheOrderIsThatOfTheProvider() {
        assertEquals("dacb", CategoryArrangement().told(delivered("d", "a", "c", "b")))
        assertEquals("dacb", CategoryArrangement(hidden = setOf("a")).told(delivered("d", "a", "c", "b")))
    }

    @Test
    fun aCategoryGoesToItsPlaceAndTheOthersStay() {
        val all = delivered("a", "b", "c", "d")
        val first = CategoryArrangement().moved(all, "d", null, "a")
        assertEquals("dabc", first.told(all))
        assertEquals(setOf("d"), first.places.keys)
        val last = first.moved(all, "a", "c", null)
        assertEquals("dbca", last.told(all))
        assertEquals("dbca", last.moved(all, "b", "d", "c").told(all))
        assertEquals("dcba", last.moved(all, "b", "c", "a").told(all))
    }

    /** Again and again at one place, the room between two runs out for no one. */
    @Test
    fun manyMovesToOnePlaceKeepTheirOrder() {
        val all = delivered("a", "b", "c", "d")
        var arrangement = CategoryArrangement()
        repeat(60) { turn -> arrangement = if (turn % 2 == 0) arrangement.moved(all, "c", "a", "b") else arrangement.moved(all, "b", "a", "c") }
        assertEquals("abcd", arrangement.told(all))
    }

    @Test
    fun aNewCategoryIsWhereItsProviderHasItAndOneThatComesBackIsWhereItWasPut() {
        val arrangement = CategoryArrangement().moved(delivered("a", "b", "c"), "c", null, "a")
        assertEquals("canb", arrangement.told(delivered("a", "n", "b", "c")))
        assertEquals("ab", arrangement.told(delivered("a", "b")))
        assertEquals("cab", arrangement.told(delivered("a", "b", "c")))
    }

    /** Two devices may have given one place to two of them: those in the way are moved too. */
    @Test
    fun oneGoesBetweenTwoThatShareAPlace() {
        val all = delivered("a", "b", "c")
        val shared = CategoryArrangement(places = mapOf("a" to OrderPosition("V", "device-1"), "b" to OrderPosition("V", "device-2")))
        val before = shared.told(all).filter { it != 'c' }
        assertEquals("ab", before)
        val written = assertNotNull(shared.placesBetween(all, "c", "a", "b"))
        assertEquals(setOf("c", "b"), written.keys)
        assertEquals("acb", shared.moved(all, "c", "a", "b").told(all))
    }

    @Test
    fun thereIsNoPlaceNextToOneThatIsGone() {
        val all = delivered("a", "b", "c")
        assertNull(CategoryArrangement().placesBetween(all, "a", "gone", null))
        assertNull(CategoryArrangement().placesBetween(all, "a", null, "gone"))
        assertNull(CategoryArrangement().placesBetween(all, "gone", "a", "b"))
        assertNull(CategoryArrangement().placesBetween(all, "a", "c", "b"))
    }
}
