package io.github.zimbrel.qorvel.core.movies

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TitleSortTest {

    @Test
    fun theSameOrderChosenAgainGoesTheOtherWayWhereItHasOne() {
        val byName = TitleSort(TitleOrder.PROVIDER).choosing(TitleOrder.NAME)
        assertEquals(TitleSort(TitleOrder.NAME), byName)
        assertEquals(TitleSort(TitleOrder.NAME, isReversed = true), byName.choosing(TitleOrder.NAME))
        assertEquals(TitleSort(TitleOrder.NAME), byName.choosing(TitleOrder.NAME).choosing(TitleOrder.NAME))
        assertEquals(TitleSort(TitleOrder.YEAR, isReversed = true), TitleSort(TitleOrder.YEAR).choosing(TitleOrder.YEAR))
        assertEquals(TitleSort(TitleOrder.YEAR), TitleSort(TitleOrder.NAME, isReversed = true).choosing(TitleOrder.YEAR))
        for (order in listOf(TitleOrder.ADDED, TitleOrder.RATING, TitleOrder.PROVIDER)) assertEquals(TitleSort(order), TitleSort(order).choosing(order))
    }

    @Test
    fun theOrdersAreOfferedInOneSequenceAndOnlyThoseThatCanBe() {
        assertEquals(
            listOf(TitleOrder.ADDED, TitleOrder.NAME, TitleOrder.YEAR, TitleOrder.RATING, TitleOrder.PROVIDER),
            ShownSort.of(null, setOf(TitleOrder.PROVIDER, TitleOrder.RATING, TitleOrder.YEAR, TitleOrder.ADDED)).offered,
        )
        assertEquals(listOf(TitleOrder.NAME, TitleOrder.RATING), ShownSort.of(null, setOf(TitleOrder.RATING)).offered)
        // The order of the provider is kept as a catalogue is read: one read before that is without it.
        assertEquals(listOf(TitleOrder.NAME), ShownSort.of(null, emptySet()).offered)
    }

    @Test
    fun theLatestComeFirstAtTheStartAndByNameWithoutTheirDates() {
        assertEquals(TitleSort(TitleOrder.ADDED), ShownSort.of(null, setOf(TitleOrder.ADDED)).inUse)
        assertEquals(TitleSort.BY_NAME, ShownSort.of(null, setOf(TitleOrder.YEAR)).inUse)
    }

    @Test
    fun aChosenSortThatIsNotOfferedHereGivesWayToThatOfTheStart() {
        val chosen = TitleSort(TitleOrder.YEAR, isReversed = true)
        assertEquals(chosen, ShownSort.of(chosen, setOf(TitleOrder.ADDED, TitleOrder.YEAR)).inUse)
        assertEquals(TitleSort(TitleOrder.ADDED), ShownSort.of(chosen, setOf(TitleOrder.ADDED)).inUse)
        assertEquals(TitleSort.BY_NAME, ShownSort.of(chosen, emptySet()).inUse)
    }

    @Test
    fun aSortIsReadBackAsItWasWrittenAndWhatIsUnknownIsNone() {
        val all = TitleOrder.entries.flatMap { order -> listOfNotNull(TitleSort(order), TitleSort(order, isReversed = true).takeIf { order.hasTwoWays }) }
        assertEquals(all, all.map { TitleSort.decode(it.encode()) })
        assertEquals(listOf("added", "name", "name:reversed", "year", "year:reversed", "rating", "provider"), all.map { it.encode() })
        listOf("", "popularity", ":reversed", "NAME").forEach { assertNull(TitleSort.decode(it), it) }
        assertEquals(TitleSort(TitleOrder.ADDED), TitleSort.decode("added:reversed"))
    }
}
