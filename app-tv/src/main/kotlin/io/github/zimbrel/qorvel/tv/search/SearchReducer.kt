package io.github.zimbrel.qorvel.tv.search

/** Keys the search reacts to; the screen translates those of the remote into them. */
enum class SearchKey {
    UP, DOWN, LEFT, RIGHT, OK, BACK,

    /** Not a key of the remote: the text was ended, and what it finds is there. It goes further than Down would, to the first programme. */
    FOUND,
}

/**
 * What the keys act on: the text, above what it finds; the tabs of the programmes, above them; the programmes, the movies or the series, beside the channels.
 * Without any text, the last searches take the place of all of them, the line that forgets them being the last one.
 */
enum class SearchFocus { TEXT, TABS, PROGRAMMES, CHANNELS, RECENT, CLEAR }

/**
 * What is found, in the order shown: the programmes in their [tabs], an empty one included, which keeps its place. A channel is known by its
 * [keyOf], whatever else of it changes, as its name.
 *
 * @param opens the lines OK leaves the search for at once, in place of a sheet: a movie, a series.
 * @param offers the tabs whose line was not found but offers something, by their places: what was found goes before them.
 * @param recent the last searches, the latest first, where there is no text to find anything for.
 */
data class SearchFinds<P : Any, C : Any>(
    val tabs: List<List<P>>,
    val channels: List<C>,
    val keyOf: (C) -> Any = { it },
    val opens: (P) -> Boolean = { false },
    val offers: Set<Int> = emptySet(),
    val recent: List<String> = emptyList(),
) {
    val programmes: List<P> = tabs.flatten()
    val isEmpty: Boolean get() = programmes.isEmpty() && channels.isEmpty()
}

/** What was chosen in a list, with that list as it was then: one of its neighbours there takes its place once it is gone. */
data class Chosen<T : Any>(val item: T, val among: List<T>)

/**
 * Where the search stands. What is selected is known by itself, not by its place: what is found may change under the remote. Read it
 * through [focusIn], [tabIn], [programmeIn], [channelIn] and [recentIn].
 */
data class SearchState<P : Any, C : Any>(
    val focus: SearchFocus = SearchFocus.TEXT,
    /** By its place among all the tabs, empty ones included; null for the one gone to first. */
    val tab: Int? = null,
    /** The programme of each tab, by its place; none for the first one, chosen by itself as soon as the remote comes to it. */
    val chosen: Map<Int, Chosen<P>> = emptyMap(),
    val channel: Chosen<C>? = null,
    val recent: Chosen<String>? = null,
    /** The programme whose sheet is open, whatever becomes of the rest: it has the keys. */
    val sheet: P? = null,
    /** Which of its buttons has the remote, from 0. */
    val sheetButton: Int = 0,
)

sealed interface SearchOutcome<out P : Any, out C : Any> {
    /** Nothing is above in the search: it is for the app to go further up. */
    data object Top : SearchOutcome<Nothing, Nothing>

    /** The on-screen keyboard is asked for. */
    data object Type : SearchOutcome<Nothing, Nothing>
    data class Watch<C : Any>(val channel: C) : SearchOutcome<Nothing, C>

    /** OK on a line that opens by itself: the search is to be there again as it is, the remote on it. */
    data class Open<P : Any>(val item: P) : SearchOutcome<P, Nothing>

    /** OK on the button [button] of the sheet of [programme], which is closed. */
    data class Act<P : Any>(val programme: P, val button: Int = 0) : SearchOutcome<P, Nothing>

    /** One of the last searches is to be done again: [text] takes the place of none. */
    data class Again(val text: String) : SearchOutcome<Nothing, Nothing>

    /** All of them are to be forgotten, once that is confirmed. */
    data object ClearAll : SearchOutcome<Nothing, Nothing>
}

data class SearchStep<P : Any, C : Any>(val state: SearchState<P, C>, val outcome: SearchOutcome<P, C>? = null)

/**
 * An open sheet has the keys, which go through its [sheetButtons]. Back goes up one level at a time: from a sheet to what was found, from there to the
 * tabs, then to the text. Left goes back to the edge: from the channels to the programmes, from a tab to the one before, from a button to the one
 * before, the first one closing the sheet. Above the text and past the edge, [SearchOutcome.Top] asks the app to go further up. [isHeld]: the key
 * is down since an earlier step; Left then stops at the edge or on the first button. Nothing leads to an empty column nor to an empty tab. The last
 * searches are one column under the text.
 */
fun <P : Any, C : Any> stepSearch(finds: SearchFinds<P, C>, state: SearchState<P, C>, key: SearchKey, sheetButtons: Int = 1, isHeld: Boolean = false): SearchStep<P, C> {
    if (state.sheet != null) {
        return when (key) {
            SearchKey.OK -> SearchStep(state.copy(sheet = null), SearchOutcome.Act(state.sheet, state.sheetButton))
            SearchKey.LEFT -> SearchStep(if (state.sheetButton > 0) state.copy(sheetButton = state.sheetButton - 1) else if (isHeld) state else state.copy(sheet = null))
            SearchKey.RIGHT -> SearchStep(state.copy(sheetButton = (state.sheetButton + 1).coerceAtMost(sheetButtons - 1)))
            SearchKey.BACK -> SearchStep(state.copy(sheet = null))
            else -> SearchStep(state)
        }
    }
    val atTheEdge = SearchStep(state, SearchOutcome.Top.takeUnless { isHeld })
    return when (state.focusIn(finds)) {
        SearchFocus.TEXT -> when (key) {
            SearchKey.DOWN -> SearchStep(SearchState(if (finds.recent.isNotEmpty()) SearchFocus.RECENT else if (finds.programmes.isNotEmpty()) SearchFocus.TABS else finds.first() ?: SearchFocus.TEXT, tab = finds.firstTab()))
            SearchKey.FOUND -> SearchStep(SearchState<P, C>(finds.first() ?: SearchFocus.TEXT, tab = finds.firstTab()).let { if (it.focus == SearchFocus.PROGRAMMES) it.into(finds, it.tabIn(finds)) else it })
            SearchKey.OK -> SearchStep(state.copy(focus = SearchFocus.TEXT), SearchOutcome.Type)
            SearchKey.BACK -> SearchStep(state, SearchOutcome.Top)
            SearchKey.LEFT -> atTheEdge
            else -> SearchStep(state.copy(focus = SearchFocus.TEXT))
        }
        SearchFocus.TABS -> {
            val tab = checkNotNull(state.tabIn(finds))
            val full = finds.tabs.indices.filter { finds.tabs[it].isNotEmpty() }
            when (key) {
                SearchKey.LEFT -> full.lastOrNull { it < tab }?.let { SearchStep(state.copy(focus = SearchFocus.TABS, tab = it)) } ?: atTheEdge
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
            val chosen = state.chosen + (tab to Chosen(selected, lines))
            when (key) {
                SearchKey.OK -> if (finds.opens(selected)) SearchStep(state.copy(tab = tab, chosen = chosen), SearchOutcome.Open(selected)) else SearchStep(state.copy(tab = tab, chosen = chosen, sheet = selected, sheetButton = 0))
                SearchKey.RIGHT -> SearchStep(if (finds.channels.isEmpty()) state else state.copy(focus = SearchFocus.CHANNELS))
                SearchKey.LEFT -> atTheEdge
                SearchKey.BACK -> SearchStep(state.copy(focus = SearchFocus.TABS, tab = tab, chosen = chosen))
                // Above the first one, the tabs.
                SearchKey.UP -> SearchStep(if (lines.indexOf(selected) == 0) state.copy(focus = SearchFocus.TABS, tab = tab, chosen = chosen) else state.inTab(tab, lines[lines.indexOf(selected) - 1], lines))
                else -> state.onColumn(key, lines, selected) { inTab(tab, it, lines) }
            }
        }
        SearchFocus.CHANNELS -> {
            val selected = checkNotNull(state.channelIn(finds))
            when (key) {
                SearchKey.OK -> SearchStep(state, SearchOutcome.Watch(selected))
                SearchKey.LEFT -> if (finds.programmes.isEmpty()) atTheEdge else SearchStep(state.into(finds, state.tabIn(finds)))
                SearchKey.BACK -> SearchStep(if (finds.programmes.isEmpty()) state.toText() else state.copy(focus = SearchFocus.TABS, tab = state.tabIn(finds)))
                else -> state.onColumn(key, finds.channels, selected) { heldOn(finds, it) }
            }
        }
        SearchFocus.RECENT -> {
            val selected = checkNotNull(state.recentIn(finds))
            when (key) {
                SearchKey.OK -> SearchStep(SearchState(), SearchOutcome.Again(selected))
                SearchKey.LEFT -> atTheEdge
                SearchKey.BACK -> SearchStep(state.toText())
                SearchKey.DOWN -> if (selected == finds.recent.last()) SearchStep(state.copy(focus = SearchFocus.CLEAR)) else state.onColumn(key, finds.recent, selected) { onRecent(finds, it) }
                else -> state.onColumn(key, finds.recent, selected) { onRecent(finds, it) }
            }
        }
        SearchFocus.CLEAR -> when (key) {
            SearchKey.OK -> SearchStep(state, SearchOutcome.ClearAll)
            SearchKey.LEFT -> atTheEdge
            SearchKey.BACK -> SearchStep(state.toText())
            SearchKey.UP -> SearchStep(state.onRecent(finds, finds.recent.last()))
            else -> SearchStep(state)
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
    SearchFocus.RECENT, SearchFocus.CLEAR -> if (finds.recent.isNotEmpty()) focus else SearchFocus.TEXT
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
    return chosen[tab]?.isIn(lines) { it } ?: lines.firstOrNull()
}

/** The same for the channels. */
fun <P : Any, C : Any> SearchState<P, C>.channelIn(finds: SearchFinds<P, C>): C? =
    channel?.isIn(finds.channels, finds.keyOf) ?: finds.channels.firstOrNull()

/** The same for the last searches: the line that forgets them all never takes the place of one that goes. */
fun <P : Any, C : Any> SearchState<P, C>.recentIn(finds: SearchFinds<P, C>): String? = recent?.isIn(finds.recent) { it } ?: finds.recent.firstOrNull()

/** The remote on [text], one of the last searches; gone, its neighbour takes its place. */
fun <P : Any, C : Any> SearchState<P, C>.onRecent(finds: SearchFinds<P, C>, text: String): SearchState<P, C> = copy(focus = SearchFocus.RECENT, recent = Chosen(text, finds.recent))

/** The channel under the remote is what the next keys are about, whatever becomes of it: gone, its neighbour takes its place; back, it has it again. */
fun <P : Any, C : Any> SearchState<P, C>.heldOn(finds: SearchFinds<P, C>, channel: C): SearchState<P, C> =
    copy(focus = SearchFocus.CHANNELS, channel = Chosen(channel, finds.channels))

/** What it is in [items] now: itself, or else the one that followed it and is still there, or else the one before; null without any. */
private fun <T : Any> Chosen<T>.isIn(items: List<T>, keyOf: (T) -> Any): T? {
    val now = items.associateBy(keyOf)
    now[keyOf(item)]?.let { return it }
    val at = among.indexOfFirst { keyOf(it) == keyOf(item) }
    return if (at < 0) null else (among.drop(at + 1) + among.take(at).asReversed()).firstNotNullOfOrNull { now[keyOf(it)] }
}

/** The sheet of [programme], opened without the remote by what reads the screen: the remote is on it once the sheet is closed. */
fun <P : Any, C : Any> SearchState<P, C>.openedOn(finds: SearchFinds<P, C>, programme: P): SearchState<P, C> = reachedOn(finds, programme).copy(sheet = programme, sheetButton = 0)

/** The remote on [item], brought there without a key. */
fun <P : Any, C : Any> SearchState<P, C>.reachedOn(finds: SearchFinds<P, C>, item: P): SearchState<P, C> {
    val tab = finds.tabs.indexOfFirst { item in it }
    return if (tab < 0) this else inTab(tab, item, finds.tabs[tab])
}

/** Into the list of [tab], on the line it had. */
private fun <P : Any, C : Any> SearchState<P, C>.into(finds: SearchFinds<P, C>, tab: Int?): SearchState<P, C> {
    if (tab == null) return this
    val at = copy(tab = tab)
    return at.inTab(tab, checkNotNull(at.programmeIn(finds)), finds.tabs[tab])
}

private fun <P : Any, C : Any> SearchState<P, C>.inTab(tab: Int, programme: P, lines: List<P>) =
    copy(focus = SearchFocus.PROGRAMMES, tab = tab, chosen = chosen + (tab to Chosen(programme, lines)))

/** Back on the text, the first tab with something is shown, as Down would come to it, and as another text would open. */
private fun <P : Any, C : Any> SearchState<P, C>.toText() = copy(focus = SearchFocus.TEXT, tab = null)

private fun SearchFinds<*, *>.firstTab(): Int? {
    val full = tabs.indices.filter { tabs[it].isNotEmpty() }
    val found = full.filter { it !in offers }
    return found.firstOrNull() ?: full.firstOrNull()
}

private fun SearchFinds<*, *>.first(): SearchFocus? = when (firstTab()) {
    null, in offers -> if (channels.isNotEmpty()) SearchFocus.CHANNELS else SearchFocus.PROGRAMMES.takeIf { programmes.isNotEmpty() }
    else -> SearchFocus.PROGRAMMES
}

private fun <P : Any, C : Any, T : Any> SearchState<P, C>.onColumn(key: SearchKey, items: List<T>, selected: T, to: SearchState<P, C>.(T) -> SearchState<P, C>): SearchStep<P, C> {
    val at = items.indexOf(selected)
    return when (key) {
        SearchKey.UP -> SearchStep(if (at == 0) toText() else to(items[at - 1]))
        SearchKey.DOWN -> SearchStep(to(items[(at + 1).coerceAtMost(items.lastIndex)]))
        else -> SearchStep(this)
    }
}
