package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.search.ChannelSearch
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.GuideSource
import io.github.zimbrel.qorvel.ui.guide.ProgrammeKind
import io.github.zimbrel.qorvel.ui.guide.kindOf
import io.github.zimbrel.qorvel.ui.movies.FoundMovies
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.OwnTitles
import io.github.zimbrel.qorvel.ui.movies.TitleTold
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What the search reads: the channels of the list, and the programmes of the guides kept. Nothing of it asks a provider. */
class SearchSource(
    val guide: GuideSource,
    val programmes: suspend (query: SearchQuery, count: Int) -> FoundProgrammes,
    /** Where the names of the channels are looked through: never the main thread. */
    private val searching: CoroutineContext = Dispatchers.Default,
    /** The last searches of the viewer on this device. */
    internal val history: SearchHistory = SearchHistory.NONE,
) {
    constructor(data: AppData, language: String = Locale.getDefault().language) :
        this(GuideSource(data, language, list = data::effectiveList), programmes = { query, count -> data.foundProgrammes(query, language, count) }, history = data.searchHistory())

    /** The list to look through, its names made ready once for each. */
    internal val lists: Flow<SearchedList?> = guide.list(ListGrouping.COUNTRY).map { list -> list?.let { SearchedList(it, ChannelSearch(it)) } }.flowOn(searching)

    /** What [text] finds in [lists], once it rests; null when it is too short to look for. */
    internal suspend fun find(text: String, lists: SearchedList): Finds? {
        val query = queryOf(text) ?: return null
        delay(RESTS_AFTER)
        val programmes = programmes(query, MOST_IN_PART)
        return withContext(searching) { findsIn(lists.list, programmes, lists.search.find(query, MOST_CHANNELS)) }
    }

    private companion object {
        const val MOST_CHANNELS = 30
        const val MOST_IN_PART = 20
    }
}

/** Between two letters nothing is looked for. */
private val RESTS_AFTER = 300.milliseconds

/** What [text] looks for, null when it is too short to look for. */
internal fun queryOf(text: String): SearchQuery? = SearchQuery.ofEnough(text)

internal class SearchedList(val list: EffectiveList, val search: ChannelSearch)

/**
 * The movies of the search, or its series, where the viewer is shown some.
 *
 * @param search what a text finds of them, null when there is none to find.
 * @param onOpen the sheet of one is to be opened; [onOpenAll] their entry, which reads those never read.
 * @param lists the favourites and the playlists one may go to, null where there are none to make.
 */
class SearchMovies(
    private val search: suspend (query: SearchQuery, count: Int) -> FoundMovies?, internal val onOpen: (MovieTitle) -> Unit, internal val onOpenAll: () -> Unit, internal val lists: OwnTitles? = null,
) {
    /** As [SearchSource.find]. */
    internal suspend fun find(text: String): FoundMovies? {
        val query = queryOf(text) ?: return null
        delay(RESTS_AFTER)
        return search(query, MOST_MOVIES)
    }

    private companion object {
        /** There is no other text to look for one with. */
        const val MOST_MOVIES = 60
    }
}

/** What a text finds: the [channels] by their names, and the [programmes] by their titles, each on the first channel of the list that shows it. */
internal data class Finds(val channels: List<Channel>, val programmes: List<Airing>) {
    val isEmpty: Boolean get() = channels.isEmpty() && programmes.isEmpty()
}

/** What was found, as [list] has it: a channel that left it meanwhile, or that it hides, is not there. */
internal fun findsIn(list: EffectiveList, programmes: FoundProgrammes, channels: List<Channel>) = Finds(
    channels.filter { it in list.channels },
    (programmes.onAir + programmes.coming + programmes.past).mapNotNull { found ->
        found.channels.filter { it in list.channels }.minByOrNull { list.channels.getValue(it).number }?.let { Airing(it, ListedProgramme(found.start, found.stop, found.title)) }
    }.distinct(),
)

/** The programmes found, in the parts they are shown in at [now]: on air, to come, then to see again, the last one first. What is over is left out. */
internal fun Finds.partsAt(list: EffectiveList, now: Instant): Map<ProgrammeKind, List<Airing>> {
    val byKind = programmes.groupBy { kindOf(it.programme, list.channels[it.channel], now) }
    return listOf(ProgrammeKind.ON_AIR, ProgrammeKind.TO_COME, ProgrammeKind.REPLAYABLE).mapNotNull { kind ->
        val found = byKind[kind] ?: return@mapNotNull null
        kind to if (kind == ProgrammeKind.REPLAYABLE) found.sortedByDescending { it.programme.start } else found.sortedBy { it.programme.start }
    }.toMap()
}

/** Where the viewer is in the search, held by the screen around it: leaving it and turning the device give it back as it was. */
@Stable
class HeldSearch {
    internal val text = TextFieldState()

    /** What the text found, null before the first answer or while it is too short: what was found stays until the next answer. */
    internal var finds by mutableStateOf<Finds?>(null)

    /** The same of the movies, which come apart. */
    internal var movies by mutableStateOf<FoundMovies?>(null)

    /** And of the series. */
    internal var series by mutableStateOf<FoundMovies?>(null)

    /** The text each of the three was last found for, or not found: they answer one after the other. */
    internal var findsOf by mutableStateOf("")
    internal var moviesOf by mutableStateOf("")
    internal var seriesOf by mutableStateOf("")

    internal var chosen by mutableStateOf<Airing?>(null)

    /** What came of the last gesture on a movie, or on a series. */
    internal val told = mutableStateOf<TitleTold?>(null)

    internal val scroll = LazyListState()

    /** What [scroll] goes through. */
    internal var scrolled: Finds? = null

    /** The system's Back: the sheet of a programme goes first, then the search is left, which true says. */
    fun back(): Boolean {
        if (chosen == null) return true
        chosen = null
        return false
    }
}
