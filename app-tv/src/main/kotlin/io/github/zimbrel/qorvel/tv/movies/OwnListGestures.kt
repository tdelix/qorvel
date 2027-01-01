package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_playlist_default
import io.github.zimbrel.qorvel.resources.ask_playlist_name
import io.github.zimbrel.qorvel.resources.list_favourites
import io.github.zimbrel.qorvel.resources.menu_add_channel_to
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_delete_playlist
import io.github.zimbrel.qorvel.resources.menu_in_playlist
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_remove_from_playlist
import io.github.zimbrel.qorvel.resources.menu_rename_playlist
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_playlist_deleted
import io.github.zimbrel.qorvel.resources.organize_playlist_has
import io.github.zimbrel.qorvel.resources.organize_playlist_made
import io.github.zimbrel.qorvel.resources.organize_playlist_renamed
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.Answer
import io.github.zimbrel.qorvel.tv.organize.DeletePlaylistDialog
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Question
import io.github.zimbrel.qorvel.tv.organize.QuestionDialog
import io.github.zimbrel.qorvel.tv.organize.freeName
import io.github.zimbrel.qorvel.tv.organize.playlistRefusal
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the menus do with the favourites and the playlists of the titles, as those of the channels: [lists] is null where the profile has none. */
@Stable
internal class OwnListGestures(private val lists: OwnLists?, private val place: MoviesPlace, private val menus: TitlesMenus) {

    /** What waits for an answer. */
    private sealed interface Asked {
        /** The name of a playlist to make, of [first] if there is one. */
        class New(val first: MovieEntry?) : Asked
        class Name(val of: OwnLine.Playlist, val now: String) : Asked
        class Deletion(val of: OwnLine.Playlist, val name: String) : Asked
    }

    private var asked by mutableStateOf<Asked?>(null)

    /** The profile has lists here: what is done with them shows. */
    val isOffered: Boolean get() = lists != null

    /** A menu is over the screen. */
    val isMenuOpen: Boolean get() = menus.isOpen

    private val playlists get() = place.own.orEmpty().filter { it.line is OwnLine.Playlist }

    private fun OwnList.has(title: MovieEntry) = titles.any { it.key == title.key }

    fun isFavourite(title: MovieEntry): Boolean = place.own.orEmpty().any { it.line == OwnLine.Favourites && it.has(title) }

    /** Puts [title] among the favourites, or takes it out of them; nothing until they are read. */
    fun turnFavourite(title: MovieEntry) {
        if (lists != null && place.own != null) setFavourite(lists, title, !isFavourite(title))
    }

    /** Opens the playlists [title] may go to; nothing until they are read. */
    fun openPlaylists(title: MovieEntry, side: TitlesMenuSide) {
        if (lists != null && place.own != null) menus.open(playlistsFor(lists, title, side))
    }

    /** The menu of [title] where nothing else is to be done with it, null where the profile has no lists, or until they are read. */
    fun menuOf(title: MovieEntry, side: TitlesMenuSide): TitlesMenu? =
        if (place.own == null) null else linesOf(title, side).takeIf { it.isNotEmpty() }?.let { TitlesMenu(Said { title.title }, it, side) }

    /** Asks for the name of a playlist to make, of [first] if it is given. */
    fun make(first: MovieEntry? = null) {
        asked = Asked.New(first)
    }

    /** The lines of the menu of [title], [side] being where it is. */
    fun linesOf(title: MovieEntry, side: TitlesMenuSide): List<TitlesMenuLine> {
        if (lists == null) return emptyList()
        val here = place.shown?.of
        val isFavourite = isFavourite(title)
        return listOfNotNull(
            (here?.own as? OwnLine.Playlist)?.let { playlist -> TitlesMenuLine(Said(Res.string.menu_remove_from_playlist), isHiding = true) { remove(lists, title, playlist, here.name) } },
            TitlesMenuLine(Said(if (isFavourite) Res.string.menu_remove_favourite else Res.string.menu_add_favourite), isHiding = isFavourite) { setFavourite(lists, title, !isFavourite) },
            TitlesMenuLine(Said(Res.string.menu_add_to_playlist), isHiding = false) { menus.open(playlistsFor(lists, title, side)) },
        )
    }

    private fun playlistsFor(lists: OwnLists, title: MovieEntry, side: TitlesMenuSide) = TitlesMenu(
        Said(Res.string.menu_add_channel_to, listOf(title.title)),
        playlists.map { its ->
            val count = its.titles.size
            val aside = if (its.has(title)) Said(Res.string.menu_in_playlist) else Said { pluralStringResource(LocalCatalogueWords.current.count, count, LocalFormats.current.number(count)) }
            TitlesMenuLine(Said { its.name }, isHiding = false, aside) { add(lists, title, its) }
        } + TitlesMenuLine(Said(Res.string.menu_new_playlist), isHiding = false) { make(title) },
        side,
    )

    /** The menu of the line [category], null when it is not a playlist. */
    fun menuOf(category: MovieCategory): TitlesMenu? {
        val playlist = category.own as? OwnLine.Playlist ?: return null
        return TitlesMenu(
            Said { category.name },
            listOf(
                TitlesMenuLine(Said(Res.string.menu_rename_playlist), isHiding = false) { asked = Asked.Name(playlist, category.name) },
                TitlesMenuLine(Said(Res.string.menu_delete_playlist), isHiding = true) { asked = Asked.Deletion(playlist, category.name) },
            ),
            TitlesMenuSide.BESIDE_THE_BAND,
        )
    }

    /** Says [done] once [change] is written, after what [then] does of it on the screen. */
    private fun write(done: Said, change: suspend () -> GestureEnd, takeBack: TakeBack? = null, then: () -> Unit = {}) = menus.write(done) {
        val end = change()
        if (end == GestureEnd.Done) TitlesChange(failure = null, takeBack).also { then() } else TitlesChange(end.said())
    }

    private fun setFavourite(lists: OwnLists, title: MovieEntry, isFavourite: Boolean) =
        write(Said(if (isFavourite) Res.string.organize_favourite_added else Res.string.organize_favourite_removed, listOf(title.title)), { lists.setFavourite(title, isFavourite) }) {
            if (!isFavourite) place.leave(OwnLine.Favourites, title)
        }

    private fun add(lists: OwnLists, title: MovieEntry, to: OwnList) {
        val isThere = to.has(title)
        write(
            Said(if (isThere) Res.string.organize_playlist_has else Res.string.organize_group_joined, listOf(to.name, title.title)),
            { if (isThere) GestureEnd.Done else lists.add(to.line as OwnLine.Playlist, title) },
        )
    }

    private fun remove(lists: OwnLists, title: MovieEntry, from: OwnLine.Playlist, name: String) {
        val index = place.shown?.movies.orEmpty().indexOfFirst { it.key == title.key }
        write(
            Said(Res.string.organize_group_left, listOf(name, title.title)), { lists.remove(from, title) },
            takeBack = {
                val spot = place.spot
                (lists.putBack(from, title) == GestureEnd.Done).also { if (it) place.comeBack(from, title, index, stayed = place.spot == spot) }
            },
        ) { place.leave(from, title) }
    }

    private fun made(lists: OwnLists, name: String, first: MovieEntry?) = menus.write(Said(Res.string.organize_playlist_made, listOf(name))) {
        val its = lists.make(name, first)
        if (its.end != GestureEnd.Done) return@write TitlesChange(its.end.said())
        // Made from a title, the remote stays on it.
        if (first == null) place.goTo(its.line)
        TitlesChange(failure = null)
    }

    private fun delete(lists: OwnLists, playlist: OwnLine.Playlist, name: String) = write(
        Said(Res.string.organize_playlist_deleted, listOf(name)), { lists.delete(playlist) },
        takeBack = { (lists.rename(playlist, name) == GestureEnd.Done).also { if (it) place.goTo(playlist) } },
    )

    /** The question that waits, if any, over the screen. */
    @Composable
    fun Content() {
        val lists = lists ?: return
        val its = asked ?: return
        val end = { asked = null }
        val names = playlists.map { it.name }
        when (its) {
            is Asked.New -> QuestionDialog(
                Question(
                    Res.string.menu_new_playlist, subject = its.first?.title, Res.string.ask_playlist_name,
                    proposed = freeName(Res.string.ask_playlist_default) { name -> names.none { it.equals(name, ignoreCase = true) } },
                    Answer.PLAYLIST, isToReplace = true, refusal = { playlistRefusal(it, names) },
                ),
                onSave = { name -> end(); if (name != null) made(lists, name, its.first) }, onCancel = end,
            )
            is Asked.Name -> QuestionDialog(
                Question(Res.string.menu_rename_playlist, subject = null, Res.string.ask_playlist_name, proposed = its.now, Answer.PLAYLIST, refusal = { playlistRefusal(it, names - its.now) }),
                onSave = { name -> end(); if (name != null) write(Said(Res.string.organize_playlist_renamed, listOf(name)), { lists.rename(its.of, name) }) }, onCancel = end,
            )
            is Asked.Deletion -> DeletePlaylistDialog(its.name, onDelete = { end(); delete(lists, its.of, its.name) }, onCancel = end, LocalCatalogueWords.current.deletedList)
        }
    }
}

/** What is done with [lists] away from the wall, over what was found or over the page of one title. */
@Composable
internal fun rememberListGestures(lists: OwnLists?, menus: TitlesMenus): OwnListGestures {
    val place = remember(lists) { MoviesPlace() }
    ReadLists(lists, place)
    return remember(lists, place, menus) { OwnListGestures(lists, place, menus) }
}

/** Keeps [place] on [lists] as they change. */
@Composable
internal fun ReadLists(lists: OwnLists?, place: MoviesPlace) {
    val favourites = stringResource(Res.string.list_favourites)
    LaunchedEffect(lists, place, favourites) { lists?.all?.collect { all -> place.follow(all.map { if (it.line == OwnLine.Favourites) it.copy(name = favourites) else it }) } }
}
