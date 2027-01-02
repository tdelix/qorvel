package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.MadePlaylist
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** The favourites and the playlists of a viewer that does not exist, kept as long as this is. */
internal class SampleOwnTitles(favourites: List<MovieTitle> = emptyList(), vararg playlists: Pair<String, List<MovieTitle>>) : OwnTitles {
    /** Null for a profile that is shown none. */
    val now = MutableStateFlow<List<OwnTitleList>?>(
        listOf(OwnTitleList(OwnLine.Favourites, "", favourites)) + playlists.mapIndexed { index, (name, titles) -> OwnTitleList(OwnLine.Playlist("$index"), name, titles) },
    )

    /** Done once they are read, which is at once unless a test holds it. */
    var reading = CompletableDeferred(Unit)
    override val all: Flow<List<OwnTitleList>?> = flow { reading.await(); emitAll(now) }

    /** How the next gestures end: nothing is written unless they are done. */
    var end: GestureEnd = GestureEnd.Done

    /** Where a title just removed was. */
    private val places = HashMap<Pair<OwnLine, MovieTitle>, Int>()
    private val deleted = HashMap<OwnLine, OwnTitleList>()

    fun titles(line: OwnLine): List<MovieTitle>? = now.value?.firstOrNull { it.line == line }?.titles

    private fun write(change: (List<OwnTitleList>) -> List<OwnTitleList>): GestureEnd = end.also { if (it == GestureEnd.Done) now.update { all -> all?.let(change) } }

    private fun change(line: OwnLine, title: (List<MovieTitle>) -> List<MovieTitle>) = write { all -> all.map { if (it.line == line) it.copy(titles = title(it.titles)) else it } }

    override suspend fun setFavourite(title: MovieTitle, isFavourite: Boolean) = change(OwnLine.Favourites) { if (isFavourite) it - title + title else it - title }

    override suspend fun make(name: String, first: MovieTitle?): MadePlaylist {
        val line = OwnLine.Playlist("made ${now.value.orEmpty().size}")
        return MadePlaylist(line, write { it + OwnTitleList(line, name, listOfNotNull(first)) })
    }

    override suspend fun rename(playlist: OwnLine.Playlist, name: String) = write { all ->
        if (all.any { it.line == playlist }) all.map { if (it.line == playlist) it.copy(name = name) else it } else all + listOfNotNull(deleted[playlist]?.copy(name = name))
    }

    override suspend fun delete(playlist: OwnLine.Playlist) = write { all -> all.firstOrNull { it.line == playlist }?.let { deleted[playlist] = it }; all.filter { it.line != playlist } }
    override suspend fun add(playlist: OwnLine.Playlist, title: MovieTitle) = change(playlist) { it + title }
    override suspend fun remove(playlist: OwnLine.Playlist, title: MovieTitle) = change(playlist) { places[playlist to title] = it.indexOf(title); it - title }
    override suspend fun putBack(playlist: OwnLine.Playlist, title: MovieTitle) = change(playlist) { it.toMutableList().apply { add(places.getValue(playlist to title), title) } }
}

/** What arranges the categories of the source [sourceId] among those [shown]. */
internal class SampleOrganizer(private val shown: MutableStateFlow<MoviesShown>, private val sourceId: String) : CategoryOrganizer {
    var end: GestureEnd = GestureEnd.Done

    /** The category moved, and those it was put between. */
    val moved = CopyOnWriteArrayList<Triple<String, String?, String?>>()
    private val before = shown.value.categories
    private val hidden = MutableStateFlow(emptySet<String>())

    private fun write(): GestureEnd = end.also { if (it == GestureEnd.Done) shown.update { now -> now.copy(categories = before.filter { one -> if (one.sourceId == sourceId) one.key !in hidden.value else one in now.categories }) } }

    override suspend fun hidesSome() = hidden.value.isNotEmpty()

    override suspend fun hide(names: Map<String, String>): GestureEnd {
        if (end == GestureEnd.Done) hidden.update { it + names.keys }
        return write()
    }

    override suspend fun show(keys: Set<String>): GestureEnd {
        if (end == GestureEnd.Done) hidden.update { it - keys }
        return write()
    }

    override suspend fun move(key: String, after: String?, before: String?): GestureEnd {
        moved += Triple(key, after, before)
        return end
    }
}
