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

/** Reads the movies and the series the profiles kept; [io.github.zimbrel.qorvel.core.overlay.ProfileTitles] writes them. */
class TitleListStore(private val database: QorvelDatabase, private val ioContext: CoroutineContext) {

    /** The movies that [profileId] kept, as [sourceId] has them, then each time these or its categories may have changed, the same ones included. */
    fun movies(profileId: String, sourceId: String): Flow<TitleLists<MovieEntry>> =
        follow(profileId, TitleKind.MOVIES, sourceId, database.movieQueries.countBySource(sourceId), MovieEntry::key) {
            database.movieQueries.selectAmong(sourceId, it, ::MovieEntry).executeAsList()
        }

    /** The same for the series. */
    fun series(profileId: String, sourceId: String): Flow<TitleLists<SeriesEntry>> =
        follow(profileId, TitleKind.SERIES, sourceId, database.seriesQueries.countBySource(sourceId), SeriesEntry::key) {
            database.seriesQueries.selectAmong(sourceId, it, ::SeriesEntry).executeAsList()
        }

    private fun <T> follow(profileId: String, kind: TitleKind, sourceId: String, catalogue: Query<*>, keyOf: (T) -> String, read: (keys: List<String>) -> List<T>): Flow<TitleLists<T>> = merge(
        // Any record will do: whoever changes the overlay wakes all that listen to one of its queries.
        database.overlayFieldQueries.selectByRecord("").changes(),
        database.overlaySetQueries.selectElements("").changes(),
        catalogue.changes(),
    ).conflate().map {
        database.transactionWithResult {
            val favourites = database.favouriteTitlesOf(profileId).filter { it.kind == kind }
            val playlists = database.titlePlaylistsOf(profileId).filter { it.kind == kind }
            val there = (favourites + playlists.flatMap { it.titles }).filter { it.sourceId == sourceId }.map { it.key }.distinct()
                .chunked(ChannelStore.KEYS_AT_ONCE).flatMap(read).associateBy(keyOf)
            fun kept(titles: List<Title>): KeptTitles<T> {
                val here = titles.mapNotNull { title -> there[title.key]?.takeIf { title.sourceId == sourceId } }
                return KeptTitles(here, isAway = titles.isNotEmpty() && here.isEmpty())
            }
            TitleLists(kept(favourites), playlists.map { TitleLists.Playlist(it.id, it.name, kept(it.titles)) })
        }
    }.flowOn(ioContext)
}
