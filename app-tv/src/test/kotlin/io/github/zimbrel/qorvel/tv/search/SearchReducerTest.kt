package io.github.zimbrel.qorvel.tv.search

import org.junit.Assert.assertEquals
import org.junit.Test

/** The keys of the search, with programmes in three tabs and channels that are only names. */
class SearchReducerTest {

    private val both = SearchFinds(listOf(listOf("film", "news", "match"), listOf("past", "older"), listOf("next")), listOf("one", "two"))
    private val nothing = SearchFinds<String, String>(listOf(emptyList(), emptyList(), emptyList()), emptyList())

    private fun SearchFinds<String, String>.withTabs(vararg tabs: List<String>) = copy(tabs = tabs.toList())

    private class Journey(var finds: SearchFinds<String, String>, var state: SearchState<String, String> = SearchState()) {
        val outcomes = mutableListOf<SearchOutcome<String, String>>()
        var buttons = 1

        fun press(vararg keys: SearchKey) = apply { keys.forEach { press(it, isHeld = false) } }

        /** The key stays down: it comes again and again. */
        fun hold(key: SearchKey, times: Int = 5) = apply { repeat(times) { press(key, isHeld = it > 0) } }

        private fun press(key: SearchKey, isHeld: Boolean) = stepSearch(finds, state, key, buttons, isHeld).let { state = it.state; it.outcome?.let(outcomes::add) }

        /** What the screen does as what is found changes under the remote. */
        fun found(finds: SearchFinds<String, String>) = apply {
            this.finds = finds
            state = state.settledIn(finds)
        }

        fun at(): Any? = when (state.focusIn(finds)) {
            SearchFocus.TEXT -> "text"
            SearchFocus.TABS -> "tab ${state.tabIn(finds)}"
            SearchFocus.PROGRAMMES -> state.programmeIn(finds)
            SearchFocus.CHANNELS -> state.channelIn(finds)
            SearchFocus.RECENT -> state.recentIn(finds)
            SearchFocus.CLEAR -> "clear"
        }
    }

    /** Down pressed on the text goes to the tabs, then into the list, and Up goes back the same way. */
    @Test
    fun downGoesFromTheTextToTheTabsThenToTheProgrammesAndUpBackToIt() {
        val journey = Journey(both).press(SearchKey.DOWN)
        assertEquals("tab 0", journey.at())
        assertEquals("film", journey.press(SearchKey.DOWN).at())
        assertEquals("news", journey.press(SearchKey.DOWN).at())
        assertEquals("the last one stays", "match", journey.press(SearchKey.DOWN, SearchKey.DOWN).at())
        assertEquals("tab 0", journey.press(SearchKey.UP, SearchKey.UP, SearchKey.UP).at())
        assertEquals("text", journey.press(SearchKey.UP).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
    }

    /** What is found came after the text was ended: the remote goes straight to the first line, the tabs are above it. */
    @Test
    fun whatIsFoundIsGoneToOnItsFirstLine() {
        val journey = Journey(both.withTabs(emptyList(), listOf("past"), listOf("next"))).press(SearchKey.FOUND)
        assertEquals("past", journey.at())
        assertEquals("tab 1", journey.press(SearchKey.UP).at())
        assertEquals("text", journey.press(SearchKey.UP).at())
        assertEquals("pressed, Down stops on the tabs", "tab 1", journey.press(SearchKey.DOWN).at())
    }

    @Test
    fun foundWithoutAnyProgrammeGoesToTheChannelsOrStaysOnTheText() {
        assertEquals("one", Journey(both.withTabs(emptyList(), emptyList(), emptyList())).press(SearchKey.FOUND).at())
        assertEquals("text", Journey(nothing).press(SearchKey.FOUND).at())
        assertEquals("only from the text", "news", Journey(both).press(SearchKey.FOUND, SearchKey.DOWN, SearchKey.FOUND).at())
    }

    /** An empty tab is passed over, and after the last tab the channels come. */
    @Test
    fun theSideArrowsGoFromTabToTabOverTheEmptyOnesThenToTheChannels() {
        val journey = Journey(both.withTabs(listOf("film"), emptyList(), listOf("next"))).press(SearchKey.DOWN)
        assertEquals("tab 2", journey.press(SearchKey.RIGHT).at())
        assertEquals("one", journey.press(SearchKey.RIGHT).at())
        assertEquals("back to the line of the tab", "next", journey.press(SearchKey.LEFT).at())
        assertEquals("tab 2", journey.press(SearchKey.UP).at())
        assertEquals("tab 0", journey.press(SearchKey.LEFT).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
        assertEquals("nothing before the first", "tab 0", journey.press(SearchKey.LEFT).at())
        assertEquals(listOf(SearchOutcome.Top), journey.outcomes)
        assertEquals("no channels: the last tab stays", "tab 2", Journey(journey.finds.copy(channels = emptyList())).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.RIGHT).at())
    }

    @Test
    fun theFirstTabWithSomethingIsChosen() {
        assertEquals("tab 1", Journey(both.withTabs(emptyList(), listOf("past"), listOf("next"))).press(SearchKey.DOWN).at())
        assertEquals("tab 2", Journey(both.withTabs(emptyList(), emptyList(), listOf("next"))).press(SearchKey.DOWN).at())
    }

    /** A tab keeps its line while another one is looked at, even once another line came before it; changing tab opens nothing. */
    @Test
    fun eachTabKeepsItsLine() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.UP)
        assertEquals("tab 1", journey.press(SearchKey.RIGHT).at())
        assertEquals("older", journey.press(SearchKey.DOWN, SearchKey.DOWN).at())
        assertEquals("older", journey.press(SearchKey.RIGHT, SearchKey.LEFT).at())
        assertEquals("tab 1", journey.press(SearchKey.UP, SearchKey.UP).at())
        journey.found(both.withTabs(listOf("cinema", "film", "news"), listOf("past", "older"), listOf("next")))
        assertEquals("film", journey.press(SearchKey.LEFT, SearchKey.DOWN).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
        assertEquals(null, journey.state.sheet)
    }

    @Test
    fun eachColumnKeepsItsPlaceUntilTheTextIsLeftAgain() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.DOWN, SearchKey.RIGHT)
        assertEquals("one", journey.at())
        assertEquals("two", journey.press(SearchKey.DOWN).at())
        assertEquals("news", journey.press(SearchKey.LEFT, SearchKey.LEFT).at())
        assertEquals("two", journey.press(SearchKey.RIGHT, SearchKey.RIGHT).at())
        assertEquals("from the top", "tab 0", journey.press(SearchKey.BACK, SearchKey.BACK, SearchKey.DOWN).at())
        assertEquals("film", journey.press(SearchKey.DOWN).at())
        assertEquals("one", journey.press(SearchKey.RIGHT).at())
    }

    /** Back on the text, the tab shown is the one Down comes to. */
    @Test
    fun backGoesFromTheTabsToTheText() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.BACK)
        assertEquals("text", journey.at())
        assertEquals(0, journey.state.tabIn(journey.finds))
        assertEquals(0, journey.press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN, SearchKey.UP, SearchKey.UP).state.tabIn(journey.finds))
    }

    @Test
    fun okOnATabGoesIntoItsList() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.OK)
        assertEquals("past", journey.at())
        assertEquals(emptyList<Any>(), journey.outcomes)
    }

    @Test
    fun nothingLeadsToAnEmptyColumn() {
        assertEquals("text", Journey(nothing).press(SearchKey.DOWN).at())
        assertEquals("film", Journey(both.copy(channels = emptyList())).press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.RIGHT).at())
    }

    @Test
    fun okOpensASheetThenActsAndWatchesAChannelAtOnce() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.DOWN, SearchKey.OK)
        assertEquals("news", journey.state.sheet)
        assertEquals("the sheet has the keys", "news", journey.press(SearchKey.DOWN, SearchKey.RIGHT).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
        journey.press(SearchKey.OK)
        assertEquals(listOf(SearchOutcome.Act("news")), journey.outcomes)
        assertEquals(null, journey.state.sheet)
        journey.press(SearchKey.RIGHT, SearchKey.OK)
        assertEquals(SearchOutcome.Watch("one"), journey.outcomes.last())
    }

    @Test
    fun backGoesUpOneLevelAtATime() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN, SearchKey.DOWN, SearchKey.OK, SearchKey.BACK)
        assertEquals("older", journey.at())
        assertEquals("the tab of the list", "tab 1", journey.press(SearchKey.BACK).at())
        assertEquals("its line is kept", "older", journey.press(SearchKey.DOWN).at())
        assertEquals("text", journey.press(SearchKey.BACK, SearchKey.BACK).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
        assertEquals(listOf(SearchOutcome.Top), journey.press(SearchKey.BACK).outcomes)
    }

    @Test
    fun backGoesFromTheChannelsToTheTabsOrToTheTextWithoutAny() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN, SearchKey.RIGHT)
        assertEquals("one", journey.at())
        assertEquals("tab 1", journey.press(SearchKey.BACK).at())
        assertEquals("past", journey.press(SearchKey.DOWN).at())
        val channelsAlone = Journey(both.withTabs(emptyList(), emptyList(), emptyList())).press(SearchKey.DOWN, SearchKey.BACK)
        assertEquals("text", channelsAlone.at())
        assertEquals(emptyList<Any>(), journey.outcomes + channelsAlone.outcomes)
    }

    /** The list empties under the remote, which is on the tabs then: Back goes to the text, not out of the search. */
    @Test
    fun backFromAListLeftEmptySkipsNoLevel() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN)
        journey.found(both.withTabs(listOf("film"), emptyList(), listOf("next")))
        assertEquals("tab 0", journey.at())
        assertEquals("text", journey.press(SearchKey.BACK).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
    }

    @Test
    fun leftAtTheEdgeAsksToGoFurtherUp() {
        val withoutProgrammes = both.withTabs(emptyList(), emptyList(), emptyList())
        val edges = mapOf(
            "the text" to Journey(both), "the first tab" to Journey(both).press(SearchKey.DOWN), "a list" to Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN),
            "the channels alone" to Journey(withoutProgrammes).press(SearchKey.DOWN),
        )
        edges.forEach { (edge, journey) ->
            val before = journey.at()
            assertEquals(edge, listOf(SearchOutcome.Top), journey.press(SearchKey.LEFT).outcomes)
            assertEquals(edge, before, journey.at())
        }
    }

    @Test
    fun leftOnTheFirstButtonClosesTheSheet() {
        val journey = Journey(both).press(SearchKey.FOUND).apply { buttons = 2 }
        journey.press(SearchKey.OK, SearchKey.RIGHT, SearchKey.LEFT)
        assertEquals("the button before", "film", journey.state.sheet)
        journey.press(SearchKey.LEFT)
        assertEquals(null, journey.state.sheet)
        assertEquals("film", journey.at())
        assertEquals(emptyList<Any>(), journey.outcomes)
    }

    /** Held down, Left runs along the tabs or the buttons and stops at their end: another press leaves. */
    @Test
    fun leftHeldDownNeitherLeavesNorCloses() {
        val journey = Journey(both).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.RIGHT)
        assertEquals("tab 0", journey.hold(SearchKey.LEFT).at())
        assertEquals("from the channels, the programmes", "film", journey.press(SearchKey.DOWN, SearchKey.RIGHT).hold(SearchKey.LEFT).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
        journey.buttons = 3
        journey.press(SearchKey.OK, SearchKey.RIGHT, SearchKey.RIGHT).hold(SearchKey.LEFT)
        assertEquals("film", journey.state.sheet)
        assertEquals(0, journey.state.sheetButton)
    }

    @Test
    fun okOnTheTextAsksForTheKeyboard() {
        assertEquals(listOf(SearchOutcome.Type), Journey(both).press(SearchKey.OK).outcomes)
    }

    /** The list, or the guide, changed meanwhile. */
    @Test
    fun theRemoteStaysOnWhatItWasOnWhereverItIsFound() {
        val journey = Journey(both).press(SearchKey.FOUND, SearchKey.DOWN)
        journey.found(both.withTabs(listOf("film", "new", "news"), emptyList(), emptyList()))
        assertEquals("news", journey.at())
        assertEquals("new", journey.press(SearchKey.UP).at())
        journey.found(both.withTabs(listOf("film"), emptyList(), emptyList()))
        assertEquals("the one before, its own being gone", "film", journey.at())
        journey.found(both.withTabs(emptyList(), emptyList(), emptyList()))
        assertEquals("one", journey.at())
        journey.found(nothing)
        assertEquals("text", journey.at())
        assertEquals(emptyList<Any>(), journey.press(SearchKey.DOWN).outcomes)
    }

    /** It is over, with nothing to see again: the remote goes to the one that followed it in its tab, not to the top nor to another tab. */
    @Test
    fun whatIsGoneGivesWayToItsNeighbourInTheSameTab() {
        val journey = Journey(both).press(SearchKey.FOUND, SearchKey.DOWN)
        journey.found(both.withTabs(listOf("film", "match"), listOf("past"), listOf("next")))
        assertEquals("match", journey.at())
        journey.found(both.withTabs(listOf("film"), listOf("match", "past"), listOf("next")))
        assertEquals("the one before, the one after being in another tab", "film", journey.at())
        journey.found(both.withTabs(listOf("cinema", "film"), listOf("past"), listOf("next")))
        assertEquals("film", journey.at())
        journey.found(both.withTabs(listOf("cinema", "theatre"), listOf("film"), listOf("next")))
        assertEquals("the first one, no neighbour being left", "cinema", journey.at())
    }

    /** What starts leaves the tab of what is to come: the remote stays in that tab. */
    @Test
    fun whatChangesTabLeavesTheRemoteInItsTab() {
        val journey = Journey(both.withTabs(listOf("film"), emptyList(), listOf("soon", "later"))).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN)
        assertEquals("soon", journey.at())
        journey.found(journey.finds.withTabs(listOf("film", "soon"), emptyList(), listOf("later")))
        assertEquals("later", journey.at())
    }

    /** The chosen tab has nothing left: the first one with something is chosen, the remote on the tabs. It stays so if the other fills again. */
    @Test
    fun aTabLeftEmptyGivesWayToTheFirstOneOnTheTabs() {
        val journey = Journey(both.withTabs(listOf("film"), listOf("past"), listOf("soon"))).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.RIGHT, SearchKey.DOWN)
        assertEquals("soon", journey.at())
        journey.found(journey.finds.withTabs(listOf("film", "soon"), listOf("past"), emptyList()))
        assertEquals("tab 0", journey.at())
        journey.found(journey.finds.withTabs(listOf("film", "soon"), listOf("past"), listOf("later")))
        assertEquals("tab 0", journey.at())
        assertEquals("film", journey.press(SearchKey.DOWN).at())

        val onTabs = Journey(both.withTabs(listOf("film"), listOf("past"), listOf("soon"))).press(SearchKey.DOWN, SearchKey.RIGHT)
        onTabs.found(onTabs.finds.withTabs(listOf("film"), emptyList(), listOf("soon")))
        assertEquals("tab 0", onTabs.at())
    }

    /** Another one comes before it, as one to come starts: the remote stays on the first one it came to. */
    @Test
    fun theFirstOneIsKeptWhenAnotherComesBeforeIt() {
        val journey = Journey(both).press(SearchKey.FOUND)
        journey.found(both.withTabs(listOf("cinema", "film", "news"), emptyList(), emptyList()))
        assertEquals("film", journey.at())
    }

    /** Known by its key, a channel is the same whatever else of it changes; gone, the one after it takes its place, else the one before, until it is back. */
    @Test
    fun aChannelKeepsTheRemoteOrGivesItToItsNeighbour() {
        fun found(vararg channels: String) = SearchFinds<String, String>(emptyList(), channels.toList(), keyOf = { it.substringBefore(':') })
        val journey = Journey(found("1:one", "2:two", "3:three")).press(SearchKey.DOWN, SearchKey.DOWN)
        assertEquals("2:two", journey.at())
        assertEquals("2:deux", journey.found(found("1:one", "2:deux", "3:three")).at())
        assertEquals("3:three", journey.found(found("1:one", "3:three")).at())
        assertEquals("1:one", journey.found(found("1:one")).at())
        assertEquals("2:two", journey.found(found("1:one", "2:two", "3:three")).at())
    }

    @Test
    fun aSheetOutlivesWhatWasFound() {
        val journey = Journey(both).press(SearchKey.FOUND, SearchKey.OK)
        journey.found(nothing)
        assertEquals("film", journey.state.sheet)
        assertEquals(listOf(SearchOutcome.Act("film")), journey.press(SearchKey.OK).outcomes)
    }

    @Test
    fun theSheetTellsWhichOfItsButtonsWasPressed() {
        val journey = Journey(both).press(SearchKey.FOUND).apply { buttons = 2 }
        journey.press(SearchKey.OK, SearchKey.RIGHT, SearchKey.RIGHT, SearchKey.OK)
        journey.press(SearchKey.OK, SearchKey.OK, SearchKey.OK, SearchKey.RIGHT, SearchKey.LEFT, SearchKey.OK)
        assertEquals(listOf(1, 0, 0).map { SearchOutcome.Act("film", it) }, journey.outcomes)
    }

    // --- the movies, in a tab after those of the programmes

    private fun withMovies(vararg movies: String, isOffer: Boolean = false) =
        both.copy(tabs = both.tabs + listOf(movies.toList()), opens = { it in movies }, offers = if (isOffer) setOf(both.tabs.size) else emptySet())

    /** A movie has no sheet over the search: it is left for its page, and is there again with the remote on it. */
    @Test
    fun okOnAMovieOpensItAndLeavesTheRemoteOnIt() {
        val journey = Journey(withMovies("one film", "two films")).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.RIGHT, SearchKey.RIGHT)
        assertEquals("tab 3", journey.at())
        journey.press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.OK)
        assertEquals(listOf(SearchOutcome.Open("two films")), journey.outcomes)
        assertEquals(null, journey.state.sheet)
        assertEquals("two films", journey.at())
        assertEquals("tab 3", journey.press(SearchKey.BACK).at())
        assertEquals("one", journey.press(SearchKey.RIGHT).at())
        assertEquals("two films", journey.press(SearchKey.LEFT).at())
    }

    @Test
    fun theMoviesAloneAreGoneToAsTheProgrammesAre() {
        val movies = withMovies("film").withTabs(emptyList(), emptyList(), emptyList(), listOf("film"))
        assertEquals("film", Journey(movies).press(SearchKey.FOUND).at())
    }

    /** What was found goes before what is only offered, which can be reached all the same. */
    @Test
    fun anOfferComesAfterWhatWasFound() {
        val offer = withMovies("open", isOffer = true)
        assertEquals("tab 0", Journey(offer).press(SearchKey.DOWN).at())
        val channels = offer.withTabs(emptyList(), emptyList(), emptyList(), listOf("open"))
        val journey = Journey(channels).press(SearchKey.FOUND)
        assertEquals("one", journey.at())
        assertEquals("open", journey.press(SearchKey.LEFT).at())
        assertEquals("open", Journey(channels.copy(channels = emptyList())).press(SearchKey.FOUND).at())
        assertEquals("tab 3", Journey(channels).press(SearchKey.DOWN).at())
    }

    /** Neither the movies nor the series were ever read. */
    @Test
    fun theOffersComeOneAfterTheOther() {
        val offers = both.copy(tabs = both.tabs.map { emptyList<String>() } + listOf(listOf("open the movies"), listOf("open the series")), opens = { "open" in it }, offers = setOf(both.tabs.size, both.tabs.size + 1))
        assertEquals("one", Journey(offers).press(SearchKey.FOUND).at())
        val alone = offers.copy(channels = emptyList())
        assertEquals("open the movies", Journey(alone).press(SearchKey.FOUND).at())
        assertEquals("open the series", Journey(alone).press(SearchKey.DOWN, SearchKey.RIGHT, SearchKey.DOWN).at())
        val found = alone.copy(tabs = alone.tabs.dropLast(1) + listOf(listOf("series")), offers = setOf(both.tabs.size))
        assertEquals("what was found goes before", "series", Journey(found).press(SearchKey.FOUND).at())
    }

    private val searches = nothing.copy(recent = listOf("rugby", "weather", "cooking"))

    @Test
    fun downGoesThroughTheLastSearchesToTheLineThatForgetsThemAndUpBackToTheText() {
        val journey = Journey(searches)
        assertEquals("the text is first", "text", journey.at())
        assertEquals("rugby", journey.press(SearchKey.DOWN).at())
        assertEquals("weather", journey.press(SearchKey.DOWN).at())
        assertEquals("clear", journey.press(SearchKey.DOWN, SearchKey.DOWN).at())
        assertEquals("nothing is under it", "clear", journey.press(SearchKey.DOWN, SearchKey.RIGHT).at())
        assertEquals("cooking", journey.press(SearchKey.UP).at())
        assertEquals("text", journey.press(SearchKey.UP, SearchKey.UP, SearchKey.UP).at())
        assertEquals(emptyList<Any>(), journey.outcomes)
    }

    @Test
    fun okDoesASearchAgainFromTheTextOrAsksToForgetThemAll() {
        val journey = Journey(searches).press(SearchKey.DOWN, SearchKey.DOWN, SearchKey.OK)
        assertEquals("text", journey.at())
        assertEquals(listOf<Any>(SearchOutcome.Again("weather")), journey.outcomes)
        journey.press(SearchKey.DOWN).hold(SearchKey.DOWN).press(SearchKey.OK)
        assertEquals("the question is over it", "clear", journey.at())
        assertEquals(SearchOutcome.ClearAll, journey.outcomes.last())
    }

    @Test
    fun fromTheLastSearchesLeftGoesToTheMenuAndBackToTheText() {
        for (downs in listOf(1, 2, 4)) {
            val journey = Journey(searches).press(*Array(downs) { SearchKey.DOWN })
            val at = journey.at()
            assertEquals(at, journey.press(SearchKey.RIGHT, SearchKey.LEFT).at())
            assertEquals(listOf<Any>(SearchOutcome.Top), journey.outcomes)
            assertEquals("text", journey.press(SearchKey.BACK).at())
            assertEquals(1, journey.outcomes.size)
        }
        assertEquals("held since before, it stops there", 1, Journey(searches).press(SearchKey.DOWN).hold(SearchKey.LEFT).outcomes.size)
    }

    @Test
    fun theNeighbourOfASearchThatGoesHasTheRemote() {
        val journey = Journey(searches).press(SearchKey.DOWN, SearchKey.DOWN)
        journey.found(nothing.copy(recent = listOf("rugby", "cooking")))
        assertEquals("the next one", "cooking", journey.at())
        // As the menu that takes one out does.
        journey.state = journey.state.onRecent(journey.finds, "cooking")
        journey.found(nothing.copy(recent = listOf("rugby")))
        assertEquals("else the one before, not the line that forgets them all", "rugby", journey.at())
        journey.found(nothing)
        assertEquals("text", journey.at())
        assertEquals("text", Journey(searches).press(*Array(4) { SearchKey.DOWN }).found(nothing).at())
    }
}
