package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.overlay.ProfileTitles
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.end
import kotlinx.coroutines.flow.Flow

/** A line of the column that the profile makes, among the categories of the provider. */
sealed interface OwnLine {
    data object Favourites : OwnLine

    data class Playlist(val id: String) : OwnLine

    /** Where OK makes another playlist: it has no titles. */
    data object NewPlaylist : OwnLine
}

/**
 * The titles of the profile's own that its [line] shows.
 *
 * @param isAway there are some, and the catalogue has none of them now.
 */
data class OwnList(val line: OwnLine, val name: String, val titles: List<MovieEntry>, val isAway: Boolean = false)

/** A playlist just made; there is none unless [end] is [GestureEnd.Done]. */
class MadePlaylist(val line: OwnLine.Playlist, val end: GestureEnd)

/** The favourites and the playlists of the profile in use, in one catalogue: on the device alone, as those of the channels. */
interface OwnLists {
    /** The favourites, which the screen names, then the playlists in their order, with those of their titles that are shown; then each time that changes. */
    val all: Flow<List<OwnList>>

    suspend fun setFavourite(title: MovieEntry, isFavourite: Boolean): GestureEnd

    /** Makes the playlist [name], of [first] if it is given. */
    suspend fun make(name: String, first: MovieEntry?): MadePlaylist

    /** Gives [playlist] the name [name]; one that was deleted is there again. */
    suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd
    suspend fun delete(playlist: OwnLine.Playlist): GestureEnd
    suspend fun add(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd
    suspend fun remove(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd

    /** Puts [title], just removed, back where it was. */
    suspend fun putBack(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd
}

/** Those of profile [profileId] among the titles of [kind] of [sourceId], [all] being read from them. */
internal fun ownLists(graph: AppGraph, profileId: String, kind: TitleKind, sourceId: String, all: Flow<List<OwnList>>): OwnLists = object : OwnLists {
    override val all = all

    private fun MovieEntry.item() = Title(kind, sourceId, key)

    override suspend fun setFavourite(title: MovieEntry, isFavourite: Boolean): GestureEnd =
        graph.arrange(profileId) { (if (isFavourite) titles.addFavourite(title.item(), title.name) else titles.removeFavourite(title.item())).end() }

    /** A child's lists wait for its PIN, as those of its channels do. */
    private suspend fun change(write: suspend ProfileTitles.() -> GestureEnd): GestureEnd =
        graph.arrange(profileId) { if (titles.isLocked(pass = null)) GestureEnd.Locked else titles.write() }

    override suspend fun make(name: String, first: MovieEntry?): MadePlaylist {
        var id = ""
        val end = change { create(kind, name, first?.let { it.item() to it.name }).also { id = it.id }.result.end() }
        return MadePlaylist(OwnLine.Playlist(id), end)
    }

    override suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd = change { rename(playlist.id, name).end() }
    override suspend fun delete(playlist: OwnLine.Playlist): GestureEnd = change { delete(playlist.id).end() }
    override suspend fun add(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = change { add(playlist.id, title.item(), title.name)?.end() ?: GestureEnd.Failed }
    override suspend fun remove(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = change { remove(playlist.id, title.item()).end() }
    override suspend fun putBack(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = change { putBack(playlist.id, title.item()).end() }
}

/** The lines of these lists, only the titles that [isShown] being in them. */
internal fun TitleLists<MovieEntry>.shown(isShown: (MovieEntry) -> Boolean): List<OwnList> =
    listOf(OwnList(OwnLine.Favourites, name = "", favourites.titles.filter(isShown), favourites.isAway)) +
        playlists.map { OwnList(OwnLine.Playlist(it.id), it.name, it.titles.titles.filter(isShown), it.titles.isAway) }
