package io.github.zimbrel.qorvel.tv.search

/** Keys the search reacts to; the screen translates those of the remote into them. */
enum class SearchKey {
    UP, DOWN, LEFT, RIGHT, OK, BACK,

    /** Not a key of the remote: the text was ended, and what it finds is there. It goes further than Down would, to the first programme. */
    FOUND,
}

/** What the keys act on: the text, above what it finds; the tabs of the programmes, above them; the programmes beside the channels. */
enum class SearchFocus { TEXT, TABS, PROGRAMMES, CHANNELS }

/** What is found, in the order shown: the programmes in their [tabs], an empty one included, which keeps its place. */
data class SearchFinds<P : Any, C : Any>(val tabs: List<List<P>>, val channels: List<C>) {
    val programmes: List<P> = tabs.flatten()
    val isEmpty: Boolean get() = programmes.isEmpty() && channels.isEmpty()
}

/** A programme chosen in a tab, with the programmes of that tab as they were then: one of its neighbours there takes its place once it is gone. */
data class ChosenProgramme<P : Any>(val programme: P, val among: List<P>)

/**
 * Where the search stands. What is selected is known by itself, not by its place: what is found may change under the remote. Read it
 * through [focusIn], [tabIn], [programmeIn] and [channelIn].
 */
data class SearchState<P : Any, C : Any>(
    val focus: SearchFocus = SearchFocus.TEXT,
    /** By its place among all the tabs, empty ones included; null for the first one with something. */
    val tab: Int? = null,
    /** The programme of each tab, by its place; none for the first one, chosen by itself as soon as the remote comes to it. */
    val chosen: Map<Int, ChosenProgramme<P>> = emptyMap(),
    val channel: C? = null,
    /** The programme whose sheet is open, whatever becomes of the rest: it has the keys. */
    val sheet: P? = null,
    /** Which of its buttons has the remote, from 0. */
    val sheetButton: Int = 0,
)

sealed interface SearchOutcome<out P : Any, out C : Any> {
    data object Close : SearchOutcome<Nothing, Nothing>

    /** The on-screen keyboard is asked for. */
    data object Type : SearchOutcome<Nothing, Nothing>
    data class Watch<C : Any>(val channel: C) : SearchOutcome<Nothing, C>

    /** OK on the button [button] of the sheet of [programme], which is closed. */
    data class Act<P : Any>(val programme: P, val button: Int = 0) : SearchOutcome<P, Nothing>
}

data class SearchStep<P : Any, C : Any>(val state: SearchState<P, C>, val outcome: SearchOutcome<P, C>? = null)

/**
 * An open sheet has the keys, which go through its [sheetButtons]. Back goes from a sheet to what was found, from there to the text, from the text out
 * of the search. Nothing leads to an empty column nor to an empty tab.
 */
fun <P : Any, C : Any> stepSearch(finds: SearchFinds<P, C>, state: SearchState<P, C>, key: SearchKey, sheetButtons: Int = 1): SearchStep<P, C> {
    if (state.sheet != null) {
        return when (key) {
            SearchKey.OK -> SearchStep(state.copy(sheet = null), SearchOutcome.Act(state.sheet, state.sheetButton))
            SearchKey.LEFT -> SearchStep(state.copy(sheetButton = (state.sheetButton - 1).coerceAtLeast(0)))
            SearchKey.RIGHT -> SearchStep(state.copy(sheetButton = (state.sheetButton + 1).coerceAtMost(sheetButtons - 1)))
            SearchKey.BACK -> SearchStep(state.copy(sheet = null))
            else -> SearchStep(state)
        }
    }
    return when (state.focusIn(finds)) {
        SearchFocus.TEXT -> when (key) {
            SearchKey.DOWN -> SearchStep(SearchState(if (finds.programmes.isNotEmpty()) SearchFocus.TABS else finds.first() ?: SearchFocus.TEXT, tab = finds.firstTab()))
            SearchKey.FOUND -> SearchStep(SearchState<P, C>(finds.first() ?: SearchFocus.TEXT, tab = finds.firstTab()).let { it.into(finds, it.tabIn(finds)) })
            SearchKey.OK -> SearchStep(state.copy(focus = SearchFocus.TEXT), SearchOutcome.Type)
            SearchKey.BACK -> SearchStep(state, SearchOutcome.Close)
            else -> SearchStep(state.copy(focus = SearchFocus.TEXT))
        }
        SearchFocus.TABS -> {
            val tab = checkNotNull(state.tabIn(finds))
            val full = finds.tabs.indices.filter { finds.tabs[it].isNotEmpty() }
            when (key) {
                SearchKey.LEFT -> SearchStep(full.lastOrNull { it < tab }?.let { state.copy(focus = SearchFocus.TABS, tab = it) } ?: state)
                SearchKey.RIGHT -> SearchStep(
                    full.firstOrNull { it > tab }?.let { state.copy(focus = SearchFocus.TABS, tab = it) }
                        ?: if (finds.channels.isEmpty()) state else state.copy(focus = SearchFocus.CHANNELS, tab = tab),
                )
                SearchKey.DOWN, SearchKey.OK -> SearchStep(state.into(finds, tab))
                SearchKey.UP, SearchKey.BACK -> SearchStep(state.toText())
                SearchKey.FOUND -> SearchStep(state)
            }
        }
        SearchFocus.PROGRAMMES -> {
            val tab = checkNotNull(state.tabIn(finds))
            val lines = finds.tabs[tab]
            val selected = checkNotNull(state.programmeIn(finds))
            val chosen = state.chosen + (tab to ChosenProgramme(selected, lines))
            when (key) {
                SearchKey.OK -> SearchStep(state.copy(tab = tab, chosen = chosen, sheet = selected, sheetButton = 0))
                SearchKey.RIGHT -> SearchStep(if (finds.channels.isEmpty()) state else state.copy(focus = SearchFocus.CHANNELS))
                // Above the first one, the tabs.
                SearchKey.UP -> SearchStep(if (lines.indexOf(selected) == 0) state.copy(focus = SearchFocus.TABS, tab = tab, chosen = chosen) else state.inTab(tab, lines[lines.indexOf(selected) - 1], lines))
                else -> state.onColumn(key, lines, selected) { inTab(tab, it, lines) }
            }
        }
        SearchFocus.CHANNELS -> {
            val selected = checkNotNull(state.channelIn(finds))
            when (key) {
                SearchKey.OK -> SearchStep(state, SearchOutcome.Watch(selected))
                SearchKey.LEFT -> SearchStep(if (finds.programmes.isEmpty()) state else state.into(finds, checkNotNull(state.tabIn(finds))))
                else -> state.onColumn(key, finds.channels, selected) { copy(focus = SearchFocus.CHANNELS, channel = it) }
            }
        }
    }
}

/**
 * The same state once what is found changed under it: the chosen tab left empty gives way to the first one with something, and the remote that was in
 * it goes to the tabs. It stays there should the other fill again.
 */
fun <P : Any, C : Any> SearchState<P, C>.settledIn(finds: SearchFinds<P, C>): SearchState<P, C> {
    val tab = tab ?: return this
    if (finds.tabs.getOrNull(tab).orEmpty().isNotEmpty() || finds.programmes.isEmpty()) return this
    return copy(focus = if (focus == SearchFocus.PROGRAMMES) SearchFocus.TABS else focus, tab = tabIn(finds))
}

/** A column left empty by another search gives way to the other one, then to the text; the list of a tab left empty, to the tabs. */
fun <P : Any, C : Any> SearchState<P, C>.focusIn(finds: SearchFinds<P, C>): SearchFocus = when (focus) {
    SearchFocus.TEXT -> SearchFocus.TEXT
    SearchFocus.CHANNELS -> if (finds.channels.isNotEmpty()) SearchFocus.CHANNELS else finds.first() ?: SearchFocus.TEXT
    SearchFocus.TABS -> if (finds.programmes.isNotEmpty()) SearchFocus.TABS else finds.first() ?: SearchFocus.TEXT
    SearchFocus.PROGRAMMES -> when {
        finds.programmes.isEmpty() -> finds.first() ?: SearchFocus.TEXT
        tab != null && finds.tabs.getOrNull(tab).isNullOrEmpty() -> SearchFocus.TABS
        else -> SearchFocus.PROGRAMMES
    }
}

/** The chosen tab, or else the first one with something; null without any programme. */
fun <P : Any, C : Any> SearchState<P, C>.tabIn(finds: SearchFinds<P, C>): Int? = tab?.takeIf { finds.tabs.getOrNull(it).orEmpty().isNotEmpty() } ?: finds.firstTab()

/**
 * The programme selected in the chosen tab; once it is not there any more, the next one of that tab that still is, or else the one before it, or else
 * the first one of the tab; null without any.
 */
fun <P : Any, C : Any> SearchState<P, C>.programmeIn(finds: SearchFinds<P, C>): P? {
    val tab = tabIn(finds) ?: return null
    val lines = finds.tabs[tab]
    return chosen[tab]?.let { (programme, among) ->
        if (programme in lines) return@let programme
        val at = among.indexOf(programme)
        if (at < 0) null else (among.drop(at + 1) + among.take(at).asReversed()).firstOrNull { it in lines }
    } ?: lines.firstOrNull()
}

/** The same for the channels. */
fun <P : Any, C : Any> SearchState<P, C>.channelIn(finds: SearchFinds<P, C>): C? = channel?.takeIf { it in finds.channels } ?: finds.channels.firstOrNull()

/** The sheet of [programme], opened without the remote by what reads the screen: the remote is on it once the sheet is closed. */
fun <P : Any, C : Any> SearchState<P, C>.openedOn(finds: SearchFinds<P, C>, programme: P): SearchState<P, C> {
    val tab = finds.tabs.indexOfFirst { programme in it }
    val on = if (tab < 0) this else inTab(tab, programme, finds.tabs[tab])
    return on.copy(sheet = programme, sheetButton = 0)
}

/** Into the list of [tab], on the line it had. */
private fun <P : Any, C : Any> SearchState<P, C>.into(finds: SearchFinds<P, C>, tab: Int?): SearchState<P, C> {
    if (tab == null) return this
    val at = copy(tab = tab)
    return at.inTab(tab, checkNotNull(at.programmeIn(finds)), finds.tabs[tab])
}

private fun <P : Any, C : Any> SearchState<P, C>.inTab(tab: Int, programme: P, lines: List<P>) =
    copy(focus = SearchFocus.PROGRAMMES, tab = tab, chosen = chosen + (tab to ChosenProgramme(programme, lines)))

/** Back on the text, the first tab with something is shown, as Down would come to it, and as another text would open. */
private fun <P : Any, C : Any> SearchState<P, C>.toText() = copy(focus = SearchFocus.TEXT, tab = null)

private fun SearchFinds<*, *>.firstTab(): Int? = tabs.indexOfFirst { it.isNotEmpty() }.takeIf { it >= 0 }

private fun SearchFinds<*, *>.first(): SearchFocus? = when {
    programmes.isNotEmpty() -> SearchFocus.PROGRAMMES
    channels.isNotEmpty() -> SearchFocus.CHANNELS
    else -> null
}

private fun <P : Any, C : Any, T : Any> SearchState<P, C>.onColumn(key: SearchKey, items: List<T>, selected: T, to: SearchState<P, C>.(T) -> SearchState<P, C>): SearchStep<P, C> {
    val at = items.indexOf(selected)
    return when (key) {
        SearchKey.UP -> SearchStep(if (at == 0) toText() else to(items[at - 1]))
        SearchKey.DOWN -> SearchStep(to(items[(at + 1).coerceAtMost(items.lastIndex)]))
        SearchKey.BACK -> SearchStep(toText())
        else -> SearchStep(this)
    }
}
