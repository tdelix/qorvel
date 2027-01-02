package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.favouriteTitlesOf
import io.github.zimbrel.qorvel.core.overlay.titlePlaylistsOf
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlin.coroutines.CoroutineContext

/** What a catalogue holds of the titles a profile kept: [isAway] when it kept some and none of them is there. */
data class KeptTitles<out T>(val titles: List<T>, val isAway: Boolean) {
    fun <R> mapped(change: (T) -> R) = KeptTitles(titles.map(change), isAway)
}

/** The favourites of a profile and the lists it made, as one catalogue of one source holds them, each list with its identifier and its name. */
data class TitleLists<out T>(val favourites: KeptTitles<T>, val playlists: List<Playlist<T>>) {
    data class Playlist<out T>(val id: String, val name: String, val titles: KeptTitles<T>)

    /** The same lists, [change] being made to each title. */
    fun <R> mapped(change: (T) -> R) = TitleLists(favourites.mapped(change), playlists.map { Playlist(it.id, it.name, it.titles.mapped(change)) })
}

/** A title with the source whose catalogue has it: two of them may give the same key to two titles. */
data class SourceTitle<out T>(val sourceId: String, val entry: T)

/** Reads the movies and the series the profiles kept; [io.github.zimbrel.qorvel.core.overlay.ProfileTitles] writes them. */
class TitleListStore(private val database: QorvelDatabase, private val ioContext: CoroutineContext) {

    /** The movies that [profileId] kept, as [sourceId] has them, then each time these or its categories may have changed, the same ones included. */
    fun movies(profileId: String, sourceId: String): Flow<TitleLists<MovieEntry>> = readMovies(profileId, sourceId).map { all -> all.mapped { it.entry } }.flowOn(ioContext)

    /** The same for the series. */
    fun series(profileId: String, sourceId: String): Flow<TitleLists<SeriesEntry>> = readSeries(profileId, sourceId).map { all -> all.mapped { it.entry } }.flowOn(ioContext)

    /** The movies that [profileId] kept in the catalogues of all its sources, in the one order it gave them, told as [movies] does: a list is away when none of them has any of its titles. */
    fun moviesOfAll(profileId: String): Flow<TitleLists<SourceTitle<MovieEntry>>> = readMovies(profileId, sourceId = null)

    /** The same for the series. */
    fun seriesOfAll(profileId: String): Flow<TitleLists<SourceTitle<SeriesEntry>>> = readSeries(profileId, sourceId = null)

    private fun readMovies(profileId: String, sourceId: String?) =
        follow(profileId, TitleKind.MOVIES, sourceId, database.movieQueries.countBySource(sourceId.orEmpty()), MovieEntry::key) { source, keys ->
            database.movieQueries.selectAmong(source, keys, ::MovieEntry).executeAsList()
        }

    private fun readSeries(profileId: String, sourceId: String?) =
        follow(profileId, TitleKind.SERIES, sourceId, database.seriesQueries.countBySource(sourceId.orEmpty()), SeriesEntry::key) { source, keys ->
            database.seriesQueries.selectAmong(source, keys, ::SeriesEntry).executeAsList()
        }

    /** Those of [sourceId], of all the sources when it is null. Any query of the [catalogue] will do, as of the overlay: each tells of every write to its table. */
    private fun <T> follow(
        profileId: String, kind: TitleKind, sourceId: String?, catalogue: Query<*>, keyOf: (T) -> String, read: (sourceId: String, keys: List<String>) -> List<T>,
    ): Flow<TitleLists<SourceTitle<T>>> = merge(
        // Any record will do: whoever changes the overlay wakes all that listen to one of its queries.
        database.overlayFieldQueries.selectByRecord("").changes(),
        database.overlaySetQueries.selectElements("").changes(),
        catalogue.changes(),
    ).conflate().map {
        database.transactionWithResult {
            val favourites = database.favouriteTitlesOf(profileId).filter { it.kind == kind }
            val playlists = database.titlePlaylistsOf(profileId).filter { it.kind == kind }
            val there = (favourites + playlists.flatMap { it.titles }).filter { sourceId == null || it.sourceId == sourceId }.distinct().groupBy({ it.sourceId }, { it.key })
                .flatMap { (source, keys) -> keys.chunked(ChannelStore.KEYS_AT_ONCE).flatMap { read(source, it) }.map { SourceTitle(source, it) } }
                .associateBy { Title(kind, it.sourceId, keyOf(it.entry)) }
            fun kept(titles: List<Title>): KeptTitles<SourceTitle<T>> {
                val here = titles.mapNotNull(there::get)
                return KeptTitles(here, isAway = titles.isNotEmpty() && here.isEmpty())
            }
            TitleLists(kept(favourites), playlists.map { TitleLists.Playlist(it.id, it.name, kept(it.titles)) })
        }
    }.flowOn(ioContext)
}
