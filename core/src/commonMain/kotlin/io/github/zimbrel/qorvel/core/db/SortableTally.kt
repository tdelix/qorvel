package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.sources.TitleFacts

/** Counts, as the titles of a catalogue are stored, what they can be sorted by. */
internal class SortableTally {
    private var titles = 0
    private val told = mapOf<TitleOrder, Told>(TitleOrder.ADDED to Told(), TitleOrder.YEAR to Told(), TitleOrder.RATING to Told())

    private class Told {
        var count = 0
        var first: Comparable<*>? = null
        var differs = false
    }

    fun add(facts: TitleFacts) {
        titles++
        note(TitleOrder.ADDED, facts.addedAt)
        note(TitleOrder.YEAR, facts.year)
        note(TitleOrder.RATING, facts.rating)
    }

    private fun note(order: TitleOrder, value: Comparable<*>?) {
        if (value == null) return
        val its = told.getValue(order)
        its.count++
        if (its.first == null) its.first = value else if (its.first != value) its.differs = true
    }

    /**
     * The orders the catalogue gives enough for: one title out of [ENOUGH] at least has the value, and two of them do not have the same. With fewer,
     * nearly all of a category would be by name under the name of another order; more would be too much to ask, for half of a large catalogue may
     * be without a rating, and the best of the other half are what is looked for. That of the provider is kept with each title as it is stored.
     */
    fun orders(): Set<TitleOrder> = told.filterValues { it.differs && it.count * ENOUGH >= titles }.keys + setOfNotNull(TitleOrder.PROVIDER.takeIf { titles > 0 })

    private companion object {
        const val ENOUGH = 4
    }
}
