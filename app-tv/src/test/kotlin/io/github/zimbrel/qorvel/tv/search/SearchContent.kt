package io.github.zimbrel.qorvel.tv.search

import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.NOTHING_CHANGES
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.MovieSearch
import io.github.zimbrel.qorvel.tv.movies.MoviesFound
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/** A guide that has [programmesOf] each channel, looked through as the real one is: those on, the past of those that replay, those to come. */
internal fun searchSource(
    level: RenderLevel = RenderLevel.STANDARD,
    clock: Clock = object : Clock { override fun now() = SAMPLE_TIME },
    samples: List<ListedSample> = GuideSamples.channels,
    summary: String? = GuideSamples.SUMMARY,
    asked: suspend (List<String>) -> Unit = {},
    reminders: ReminderSource = ReminderSource.NONE,
    levels: Flow<RenderLevel> = flowOf(level),
    logos: suspend () -> LogoLoader = { FakeLogoLoader() },
    organizer: ListOrganizer = NOTHING_CHANGES,
    categories: (ListedProgramme) -> List<String> = { emptyList() },
    movies: MovieSearch = MovieSearch.None,
    series: MovieSearch = MovieSearch.None,
    searching: CoroutineContext = EmptyCoroutineContext,
    history: SearchHistory = SearchHistory.NONE,
    programmesOf: (ListedSample) -> List<ListedProgramme> = { GuideSamples.programmesOf(it.channel) },
) = SearchSource(
    programmes = { query, _, count ->
        asked(query.words)
        val found = samples.flatMap { sample -> programmesOf(sample).map { sample to it } }
            .filter { (_, programme) -> programme.title?.let { answers(it, query) } == true }
            .groupBy({ it.second }, { it.first })
        fun of(kept: Map<ListedProgramme, List<ListedSample>>) = kept.map { (it, on) -> FoundProgramme(on.map(ListedSample::channel), it.start, it.stop, it.title.orEmpty()) }
        val now = clock.now()
        FoundProgrammes(
            onAir = of(found.filterKeys { it.start <= now && it.stop > now }).sortedBy { it.start }.take(count),
            past = of(found.filterKeys { it.stop <= now }.mapValues { (_, on) -> on.filter { it.replayDays != null } }.filterValues { it.isNotEmpty() })
                .sortedByDescending { it.start }.take(count),
            coming = of(found.filterKeys { it.start > now }).sortedBy { it.start }.take(count),
        )
    },
    programme = { channel, start, _ ->
        samples.single { it.channel == channel }.let(programmesOf).firstOrNull { it.start == start }?.let { ShownProgramme(it.start, it.stop, it.title, summary, categories(it)) }
    },
    logoUrl = { null }, logos, clock, renderLevel = levels, organizer,
    searching = searching, reminders, movies, series, history,
)

/** A catalogue of the movies, or of the series, [names], in one category; null, one that was never read. The profile keeps some in [lists]. */
internal class FakeMovieSearch(var names: List<String>?, override val lists: OwnLists? = null) : MovieSearch {
    override suspend fun isThere() = true
    override suspend fun prepare() = Unit
    override suspend fun find(query: SearchQuery, count: Int) = MoviesFound(
        names.orEmpty().filter { answers(it, query) }.take(count).map { ShelvedMovie(foundTitle(it), "Aventure") },
        isRead = names != null,
    )
}

/** Last searches kept in memory, [asked] being what the screen did with them. */
internal class SampleSearches(vararg texts: String) {
    val kept = MutableStateFlow(texts.toList())
    val asked = CopyOnWriteArrayList<String>()
    val history = SearchHistory(
        kept,
        add = { text -> asked += "add $text"; kept.update { listOf(text) + (it - text) } },
        remove = { text -> asked += "remove $text"; kept.update { it - text } },
        clear = { asked += "clear"; kept.value = emptyList() },
    )
}

/** The one of a [FakeMovieSearch] that is called [name]. */
internal fun foundTitle(name: String) = MovieEntry(name, name, "21", "mkv")

/** Every word asked for begins one of [title]. */
private fun answers(title: String, query: SearchQuery): Boolean {
    val words = SearchQuery.of(title)?.words.orEmpty()
    return query.words.all { asked -> words.any { it.startsWith(asked) } }
}
