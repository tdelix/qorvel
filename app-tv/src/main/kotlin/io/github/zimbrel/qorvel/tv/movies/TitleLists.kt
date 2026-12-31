package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import kotlinx.coroutines.flow.Flow

/**
 * The titles of the profile's own that its [line] shows.
 *
 * @param isAway there are some, and the catalogue has none of them now.
 */
data class OwnList(val line: OwnLine, val name: String, val titles: List<MovieEntry>, val isAway: Boolean = false)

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
    private val writer = TitleListWriter(kind) { write -> graph.arrange(profileId) { titles.write() } }
    override val all = all

    private fun MovieEntry.item() = Title(kind, sourceId, key)
    private fun MovieEntry.listed() = ListedTitle(item(), name)

    override suspend fun setFavourite(title: MovieEntry, isFavourite: Boolean): GestureEnd = writer.setFavourite(title.listed(), isFavourite)
    override suspend fun make(name: String, first: MovieEntry?): MadePlaylist = writer.make(name, first?.listed())
    override suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd = writer.rename(playlist, name)
    override suspend fun delete(playlist: OwnLine.Playlist): GestureEnd = writer.delete(playlist)
    override suspend fun add(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = writer.add(playlist, title.listed())
    override suspend fun remove(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = writer.remove(playlist, title.item())
    override suspend fun putBack(playlist: OwnLine.Playlist, title: MovieEntry): GestureEnd = writer.putBack(playlist, title.item())
}

/** The lines of these lists, only the titles that [isShown] being in them. */
internal fun TitleLists<MovieEntry>.shown(isShown: (MovieEntry) -> Boolean): List<OwnList> =
    listOf(OwnList(OwnLine.Favourites, name = "", favourites.titles.filter(isShown), favourites.isAway)) +
        playlists.map { OwnList(OwnLine.Playlist(it.id), it.name, it.titles.titles.filter(isShown), it.titles.isAway) }
