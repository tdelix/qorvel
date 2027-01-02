package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.overlay.ProfileTitles
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.end

/** A line of the titles that the profile makes, among the categories of the provider. */
sealed interface OwnLine {
    data object Favourites : OwnLine

    data class Playlist(val id: String) : OwnLine

    /** Where OK makes another playlist: it has no titles. */
    data object NewPlaylist : OwnLine
}

/** A playlist just made; there is none unless [end] is [GestureEnd.Done]. */
class MadePlaylist(val line: OwnLine.Playlist, val end: GestureEnd)

/** A title to put in a list, with the [name] its provider gives it. */
data class ListedTitle(val title: Title, val name: String)

/**
 * Writes the favourites and the playlists that a profile makes of the titles of [kind], the same way whatever the screen: the favourites are free,
 * the playlists of a child wait for its PIN, as those of its channels do.
 *
 * @param arrange runs what it is given on the lists of the profile, after the gestures before it, and to its end.
 */
class TitleListWriter(private val kind: TitleKind, private val arrange: suspend (write: suspend ProfileTitles.() -> GestureEnd) -> GestureEnd) {

    suspend fun setFavourite(its: ListedTitle, isFavourite: Boolean): GestureEnd =
        arrange { (if (isFavourite) addFavourite(its.title, its.name) else removeFavourite(its.title)).end() }

    private suspend fun change(write: suspend ProfileTitles.() -> GestureEnd): GestureEnd = arrange { if (isLocked(pass = null)) GestureEnd.Locked else write() }

    /** Makes the playlist [name], of [first] if it is given. */
    suspend fun make(name: String, first: ListedTitle?): MadePlaylist {
        var id = ""
        val end = change { create(kind, name, first?.let { it.title to it.name }).also { id = it.id }.result.end() }
        return MadePlaylist(OwnLine.Playlist(id), end)
    }

    /** Gives [playlist] the name [name]; one that was deleted is there again. */
    suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd = change { rename(playlist.id, name).end() }
    suspend fun delete(playlist: OwnLine.Playlist): GestureEnd = change { delete(playlist.id).end() }
    suspend fun add(playlist: OwnLine.Playlist, its: ListedTitle): GestureEnd = change { add(playlist.id, its.title, its.name)?.end() ?: GestureEnd.Failed }
    suspend fun remove(playlist: OwnLine.Playlist, title: Title): GestureEnd = change { remove(playlist.id, title).end() }

    /** Puts [title], just removed, back where it was. */
    suspend fun putBack(playlist: OwnLine.Playlist, title: Title): GestureEnd = change { putBack(playlist.id, title).end() }
}
