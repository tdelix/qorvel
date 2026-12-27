package io.github.zimbrel.qorvel.ui.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Where the entry the movies and the series share opens. */
class LastCatalogueTest {
    private val saved = mutableListOf<MainEntry>()

    private fun last(kept: MainEntry = MainEntry.MOVIES) = LastCatalogue(CoroutineScope(Dispatchers.Unconfined), load = { kept }, save = { saved += it }).also { runBlocking { it.read() } }

    @Test
    fun theEntryBothShareOpensOnTheLastOneChosen() {
        val last = last()
        assertEquals(MainEntry.MOVIES, last.behind(MainEntry.MOVIES, MainEntry.TV, isShared = true))
        last.choose(MainEntry.SERIES)
        assertEquals(MainEntry.SERIES, last.behind(MainEntry.MOVIES, MainEntry.TV, isShared = true))
        assertEquals(MainEntry.GUIDE, last.behind(MainEntry.GUIDE, MainEntry.TV, isShared = true))
        last.choose(MainEntry.SEARCH)
        assertEquals(listOf(MainEntry.SERIES), saved)
        assertEquals(MainEntry.SERIES, last(kept = MainEntry.SERIES).behind(MainEntry.MOVIES, MainEntry.TV, isShared = true), "at the next launch")
    }

    @Test
    fun touchedAgainItStaysWhereTheViewerIsAndTheEntriesApartLeadToTheirOwn() {
        val last = last()
        assertEquals(MainEntry.SERIES, last.behind(MainEntry.MOVIES, MainEntry.SERIES, isShared = true))
        last.choose(MainEntry.SERIES)
        assertEquals(MainEntry.MOVIES, last.behind(MainEntry.MOVIES, MainEntry.TV, isShared = false))
    }
}
