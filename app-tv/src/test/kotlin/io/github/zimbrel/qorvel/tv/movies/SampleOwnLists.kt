package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The favourites and the playlists of a fictive profile, kept in memory. */
internal class SampleOwnLists(favourites: List<MovieEntry> = emptyList(), vararg playlists: Pair<String, List<MovieEntry>>) : OwnLists {
    override val all = MutableStateFlow(
        listOf(OwnList(OwnLine.Favourites, "", favourites)) + playlists.mapIndexed { index, (name, titles) -> OwnList(OwnLine.Playlist("$index"), name, titles) },
    )
    val written = mutableListOf<String>()

    /** What the next writes end with. */
    var end: GestureEnd = GestureEnd.Done
    private var before = all.value

    val told: String get() = all.value.joinToString { list -> "${list.name}[${list.titles.joinToString(" ") { it.name }}]" }

    private fun write(what: String, change: (List<OwnList>) -> List<OwnList>): GestureEnd {
        written += what
        if (end == GestureEnd.Done) {
            before = all.value
            all.update(change)
        }
        return end
    }

    private fun List<OwnList>.with(line: OwnLine, change: (List<MovieEntry>) -> List<MovieEntry>) = map { if (it.line == line) it.copy(titles = change(it.titles)) else it }

    private fun before(line: OwnLine) = before.first { it.line == line }

    override suspend fun setFavourite(title: MovieEntry, isFavourite: Boolean) =
        write("favourite ${title.name} $isFavourite") { all -> all.with(OwnLine.Favourites) { if (isFavourite) it + title else it - title } }

    override suspend fun make(name: String, first: MovieEntry?): MadePlaylist {
        val line = OwnLine.Playlist(name)
        return MadePlaylist(line, write("make $name ${first?.name}") { it + OwnList(line, name, listOfNotNull(first)) })
    }

    override suspend fun rename(playlist: OwnLine.Playlist, name: String): GestureEnd {
        val deleted = before
        return write("rename ${playlist.id} $name") { all -> if (all.any { it.line == playlist }) all.map { if (it.line == playlist) it.copy(name = name) else it } else deleted }
    }

    override suspend fun delete(playlist: OwnLine.Playlist) = write("delete ${playlist.id}") { all -> all.filter { it.line != playlist } }
    override suspend fun add(playlist: OwnLine.Playlist, title: MovieEntry) = write("add ${playlist.id} ${title.name}") { all -> all.with(playlist) { it + title } }
    override suspend fun remove(playlist: OwnLine.Playlist, title: MovieEntry) = write("remove ${playlist.id} ${title.name}") { all -> all.with(playlist) { it - title } }
    override suspend fun putBack(playlist: OwnLine.Playlist, title: MovieEntry) = before(playlist).titles.let { titles -> write("put back ${playlist.id} ${title.name}") { all -> all.with(playlist) { titles } } }
}
