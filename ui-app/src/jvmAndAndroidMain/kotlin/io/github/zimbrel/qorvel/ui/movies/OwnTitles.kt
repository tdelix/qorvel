package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.tv.movies.MadePlaylist
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import kotlinx.coroutines.flow.Flow

/**
 * The titles of a profile's own that its [line] shows, of all its sources in one order.
 *
 * @param isAway there are some, and no catalogue has any of them now.
 */
data class OwnTitleList(val line: OwnLine, val name: String, val titles: List<MovieTitle>, val isAway: Boolean = false) {
    /** By its source too: another one may give its key to another title. */
    fun has(title: MovieTitle): Boolean = titles.any { it.sourceId == title.sourceId && it.entry.key == title.entry.key }
}

/**
 * The favourites and the playlists that a profile makes of the movies of all its sources, or of their series. A gesture ends with [GestureEnd.Failed], and nothing is
 * written, for a title whose source is gone, and for a profile that is no longer the one in use or is shown no title any more.
 */
interface OwnTitles {
    /**
     * The favourites, which the screen names, then the playlists in their order, each once, with those of their titles that are shown; then each time that changes.
     * Null while there is none to show: the profile is shown no title, be it since this is followed, is not the one in use, or its lists cannot be read yet.
     */
    val all: Flow<List<OwnTitleList>?>

    suspend fun setFavourite(title: MovieTitle, isFavourite: Boolean): GestureEnd

    /** Makes the playlist [name], of [first] if it is given. */
    suspend fun make(name: String, first: MovieTitle?): MadePlaylist

    /** Gives [playlist] the name [name]; one that was deleted is there again. */
    suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd
    suspend fun delete(playlist: OwnLine.Playlist): GestureEnd

    /** One that is there already keeps its place. */
    suspend fun add(playlist: OwnLine.Playlist, title: MovieTitle): GestureEnd
    suspend fun remove(playlist: OwnLine.Playlist, title: MovieTitle): GestureEnd

    /** Puts [title], just removed, back where it was. */
    suspend fun putBack(playlist: OwnLine.Playlist, title: MovieTitle): GestureEnd
}
