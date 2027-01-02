package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_playlist_default
import io.github.zimbrel.qorvel.resources.ask_playlist_name
import io.github.zimbrel.qorvel.resources.list_favourites
import io.github.zimbrel.qorvel.resources.menu_add_channel_to
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_delete_playlist
import io.github.zimbrel.qorvel.resources.menu_in_playlist
import io.github.zimbrel.qorvel.resources.menu_leave_begun
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_remove_from_playlist
import io.github.zimbrel.qorvel.resources.menu_rename_playlist
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_playlist_deleted
import io.github.zimbrel.qorvel.resources.organize_playlist_has
import io.github.zimbrel.qorvel.resources.organize_playlist_made
import io.github.zimbrel.qorvel.resources.organize_playlist_renamed
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.resources.organize_wrong_time
import io.github.zimbrel.qorvel.resources.playlist_delete
import io.github.zimbrel.qorvel.resources.playlist_delete_ask
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.MenuOver
import io.github.zimbrel.qorvel.ui.live.MenuPanel
import io.github.zimbrel.qorvel.ui.live.NameQuestion
import io.github.zimbrel.qorvel.ui.live.NameSheet
import io.github.zimbrel.qorvel.ui.live.ToldLine
import io.github.zimbrel.qorvel.ui.live.Typed
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.settings.Question
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What is told of the last gesture, in its [words], for a while; [putBack] takes it back, null where nothing does. */
internal class TitleTold(val putBack: TakeBack? = null, val words: @Composable () -> String)

/** What a menu offers, each by its words. */
internal typealias MenuEntries = List<Pair<String, () -> Unit>>

/**
 * What the viewer does with the titles, from their menus, their sheet or what the search found: in their favourites and playlists, [lists], null where there are none
 * to make, and out of those begun by [leaveBegun], null where that is not offered.
 *
 * @param told what came of the last gesture, held by the screen around.
 * @param press where the mouse is, for the menus it opens.
 * @param onEnded the profile is shown no title any more: what it was doing with them ends.
 * @param onComing its lists were just read, and are about to show.
 * @param onMade a playlist was made, of nothing yet.
 */
@Stable
internal class TitleGestures(
    private val lists: OwnTitles?, private val leaveBegun: (suspend (MovieTitle) -> TakeBack?)?, private val scope: CoroutineScope, private val told: MutableState<TitleTold?>,
    val press: MousePress, private val onEnded: () -> Unit, private val onComing: () -> Unit, private val onMade: (OwnLine.Playlist) -> Unit,
) {
    private sealed interface Asked {
        /** The menu of [title], in the playlist [from] or among those begun. */
        class OfTitle(val title: MovieTitle, val from: OwnLine.Playlist?, val isBegun: Boolean, val at: Offset?) : Asked

        /** The playlists that [title] may go to. */
        class Playlists(val title: MovieTitle, val at: Offset?) : Asked
        class OfPlaylist(val of: OwnLine.Playlist, val name: String, val at: Offset?) : Asked

        /** The name of a playlist to make, of [first] if there is one. */
        class New(val first: MovieTitle?) : Asked
        class Name(val of: OwnLine.Playlist, val now: String) : Asked
        class Deletion(val of: OwnLine.Playlist, val name: String) : Asked
    }

    private var asked by mutableStateOf<Asked?>(null)

    /** The gesture that came last, the only one whose end is told. */
    private var last = 0

    /** Whether it is still being written. */
    var isWriting by mutableStateOf(false)
        private set

    /** The favourites and the playlists, null until they are read and while there are none to show. */
    var own by mutableStateOf<List<OwnTitleList>?>(null)
        private set

    /** Whether the lists were read, or there are none to read: where [own] is null then, the viewer is shown none. */
    var isRead by mutableStateOf(lists == null)
        private set

    /** Something can be done with the lists, and with what the profile is shown of the catalogues. */
    val isOffered: Boolean get() = own != null

    private val playlists: List<OwnTitleList> get() = own.orEmpty().filter { it.line is OwnLine.Playlist }

    fun isFavourite(title: MovieTitle): Boolean = own.orEmpty().any { it.line == OwnLine.Favourites && it.has(title) }

    suspend fun follow() {
        lists?.all?.collect { now ->
            if (now != null && own == null) onComing() else if (now == null && own != null) end()
            own = now
            isRead = true
        }
    }

    private fun end() {
        leave()
        onEnded()
    }

    /** Nothing is asked nor told any more, as the app is left: whoever comes back may not be the one who was asked, nor the one to take anything back. */
    fun leave() {
        asked = null
        told.value = null
        last++
        isWriting = false
    }

    /** What opens the menu of [title], in the playlist [from] or among those begun; null where there is nothing to do with it. */
    fun menuOf(title: MovieTitle, from: OwnLine.Playlist? = null, isBegun: Boolean = false): (() -> Unit)? =
        if (isOffered || isBegun && leaveBegun != null) ({ asked = Asked.OfTitle(title, from, isBegun, press.at) }) else null

    /** What opens the menu of [list], null where it is no playlist. */
    fun menuOf(list: OwnTitleList): (() -> Unit)? = (list.line as? OwnLine.Playlist)?.let { { asked = Asked.OfPlaylist(it, list.name, press.at) } }

    fun openPlaylists(title: MovieTitle) {
        if (isOffered) asked = Asked.Playlists(title, press.at)
    }

    /** Asks for the name of a playlist to make, of [first] if it is given. */
    fun make(first: MovieTitle? = null) {
        if (isOffered) asked = Asked.New(first)
    }

    fun turnFavourite(title: MovieTitle) {
        val lists = lists.takeIf { isOffered } ?: return
        val isAdded = !isFavourite(title)
        write(
            { stringResource(if (isAdded) Res.string.organize_favourite_added else Res.string.organize_favourite_removed, providerName(title.title)) },
            takeBack = if (isAdded) null else ({ lists.setFavourite(title, isFavourite = true) == GestureEnd.Done }),
        ) { lists.setFavourite(title, isAdded) }
    }

    /**
     * Says [done] once [change] is written, after what [then] does of it on the screen, and what it could not be done for otherwise. [takeBack] is offered as long as
     * it is told.
     */
    fun write(done: @Composable () -> String, takeBack: TakeBack? = null, then: () -> Unit = {}, change: suspend () -> GestureEnd) {
        val its = ++last
        told.value = null
        isWriting = true
        // At once: it is asked for even if the screen goes just after.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val end = change()
            if (its != last) return@launch
            isWriting = false
            if (end == GestureEnd.Done) then()
            told.value = if (end == GestureEnd.Done) TitleTold(takeBack, done) else refused(end)
        }
    }

    private fun refused(end: GestureEnd) = TitleTold { stringResource(if (end == GestureEnd.WrongTime) Res.string.organize_wrong_time else Res.string.organize_failed) }

    /** Tells that what was asked for was not done, nothing being written. */
    fun refuse() {
        told.value = refused(GestureEnd.Failed)
    }

    fun undo(of: TitleTold) {
        val putBack = of.putBack ?: return
        write({ stringResource(Res.string.organize_undone) }) { if (putBack()) GestureEnd.Done else GestureEnd.Failed }
    }

    private fun takeOutOfBegun(title: MovieTitle, leave: suspend (MovieTitle) -> TakeBack?) {
        var putBack: TakeBack? = null
        write(
            { stringResource(Res.string.organize_group_left, stringResource(Res.string.movies_begun), title.title) }, takeBack = { putBack?.invoke() == true },
        ) { putBack = leave(title); if (putBack == null) GestureEnd.Failed else GestureEnd.Done }
    }

    /** One that is there already keeps its place, and is told to be there. */
    private fun add(lists: OwnTitles, title: MovieTitle, to: OwnTitleList) {
        val playlist = to.line as? OwnLine.Playlist ?: return
        val isThere = to.has(title)
        write({ stringResource(if (isThere) Res.string.organize_playlist_has else Res.string.organize_group_joined, providerName(to.name), providerName(title.title)) }) {
            if (isThere) GestureEnd.Done else lists.add(playlist, title)
        }
    }

    private fun remove(lists: OwnTitles, title: MovieTitle, from: OwnLine.Playlist, name: String) = write(
        { stringResource(Res.string.organize_group_left, providerName(name), providerName(title.title)) }, takeBack = { lists.putBack(from, title) == GestureEnd.Done },
    ) { lists.remove(from, title) }

    private fun made(lists: OwnTitles, name: String, first: MovieTitle?) {
        var made: OwnLine.Playlist? = null
        write(
            { stringResource(Res.string.organize_playlist_made, providerName(name)) },
            // Made from a title, the viewer stays on it.
            then = { if (first == null) made?.let(onMade) },
        ) { lists.make(name, first).also { made = it.line }.end }
    }

    /** What is asked now over the screen: a menu, a name, or whether a playlist is to go. */
    @Composable
    fun Content() {
        val its = asked ?: return
        val close = { asked = null }
        key(its) {
            when (its) {
                is Asked.OfTitle -> Menu(its.at, its.title.title, entriesOf(its), close)
                is Asked.Playlists -> Playlists(its, close)
                is Asked.OfPlaylist -> Menu(
                    its.at, its.name,
                    listOf(
                        stringResource(Res.string.menu_rename_playlist) to { asked = Asked.Name(its.of, its.name) },
                        stringResource(Res.string.menu_delete_playlist) to { asked = Asked.Deletion(its.of, its.name) },
                    ),
                    close,
                )
                is Asked.New, is Asked.Name, is Asked.Deletion -> lists?.let { Questions(its, it, close) }
            }
        }
    }

    @Composable
    private fun entriesOf(menu: Asked.OfTitle): MenuEntries {
        val title = menu.title
        val begun = stringResource(Res.string.movies_begun)
        val lists = lists.takeIf { isOffered }
        // It may have left that one under the menu.
        val from = menu.from
        val its = playlists.firstOrNull { it.line == from && it.has(title) }
        return listOfNotNull(
            leaveBegun?.takeIf { menu.isBegun }?.let { leave -> stringResource(Res.string.menu_leave_begun, begun) to { asked = null; takeOutOfBegun(title, leave) } },
            if (lists == null || from == null || its == null) null else stringResource(Res.string.menu_remove_from_playlist) to { asked = null; remove(lists, title, from, its.name) },
            if (lists == null) null else stringResource(if (isFavourite(title)) Res.string.menu_remove_favourite else Res.string.menu_add_favourite) to { asked = null; turnFavourite(title) },
            if (lists == null) null else stringResource(Res.string.menu_add_to_playlist) to { asked = Asked.Playlists(title, menu.at) },
        )
    }

    @Composable
    private fun Playlists(menu: Asked.Playlists, onClose: () -> Unit) {
        val lists = lists ?: return
        val title = menu.title
        val its = playlists
        val told = its.map { if (it.has(title)) stringResource(Res.string.menu_in_playlist) else titlesCounted(it.titles.size) }
        val entries = its.map { playlist -> playlist.name to { asked = null; add(lists, title, playlist) } } + (stringResource(Res.string.menu_new_playlist) to { make(title) })
        Menu(menu.at, stringResource(Res.string.menu_add_channel_to, providerName(title.title)), entries, onClose) { told.getOrNull(it) }
    }

    @Composable
    private fun Questions(its: Asked, lists: OwnTitles, onEnd: () -> Unit) {
        val names = playlists.map { it.name }
        when (its) {
            is Asked.New -> NameSheet(
                NameQuestion(
                    stringResource(Res.string.menu_new_playlist), its.first?.let { providerName(it.title) }, stringResource(Res.string.ask_playlist_name), freeName(names), isToReplace = true,
                    typed = Typed.PLAYLIST, refusal = { PlaylistName.refusal(it, names) },
                ),
                onSave = { name -> onEnd(); if (name != null) made(lists, name, its.first) }, onCancel = onEnd,
            )
            is Asked.Name -> NameSheet(
                NameQuestion(
                    stringResource(Res.string.menu_rename_playlist), subject = null, stringResource(Res.string.ask_playlist_name), its.now,
                    typed = Typed.PLAYLIST, refusal = { PlaylistName.refusal(it, names - its.now) },
                ),
                onSave = { name ->
                    onEnd()
                    if (name != null) write({ stringResource(Res.string.organize_playlist_renamed, providerName(name)) }) { lists.rename(its.of, name) }
                },
                onCancel = onEnd,
            )
            is Asked.Deletion -> Question(
                stringResource(Res.string.playlist_delete_ask, providerName(its.name)), stringResource(LocalTitleWords.current.deletedList), stringResource(Res.string.playlist_delete), onCancel = onEnd,
            ) {
                onEnd()
                write(
                    { stringResource(Res.string.organize_playlist_deleted, providerName(its.name)) }, takeBack = { lists.rename(its.of, its.name) == GestureEnd.Done },
                ) { lists.delete(its.of) }
            }
            else -> Unit
        }
    }
}

/** [entries] where the mouse asked for them, [at], or else at the bottom of the window; with what [about] has to say of the one of an index. */
@Composable
internal fun Menu(at: Offset?, title: String, entries: MenuEntries, onClose: () -> Unit, about: (Int) -> String? = { null }) =
    MenuOver(at, onClose) { modifier, shape -> MenuPanel(title, entries, modifier, shape, about) }

/** The first of the names given to those that have none yet that is not taken. */
@Composable
private fun freeName(names: List<String>): String {
    var number = 1
    var name = stringResource(Res.string.ask_playlist_default, number)
    while (names.any { it.equals(name, ignoreCase = true) }) name = stringResource(Res.string.ask_playlist_default, ++number)
    return name
}

/** [count] movies, or series, in words. */
@Composable
internal fun titlesCounted(count: Int): String = pluralStringResource(LocalTitleWords.current.count, count, LocalUiFormats.current.number(count))

/** What the screen calls [list]: the favourites have no name of their own. */
@Composable
internal fun OwnTitleList.shownName(): String = if (line == OwnLine.Favourites) stringResource(Res.string.list_favourites) else name

/** The gestures of a screen on the [lists] of the viewer, followed as long as it is there; what they ask goes as the app is left, and [onDeparture] then. */
@Composable
internal fun rememberTitleGestures(
    lists: OwnTitles?, leaveBegun: (suspend (MovieTitle) -> TakeBack?)?, told: MutableState<TitleTold?>, press: MousePress,
    onEnded: () -> Unit = {}, onComing: () -> Unit = {}, onMade: (OwnLine.Playlist) -> Unit = {}, onDeparture: () -> Unit = {},
): TitleGestures {
    val scope = rememberCoroutineScope()
    val gestures = remember(lists, leaveBegun, told, press) { TitleGestures(lists, leaveBegun, scope, told, press, onEnded, onComing, onMade) }
    LaunchedEffect(gestures) { gestures.follow() }
    OnDeparture { gestures.leave(); onDeparture() }
    return gestures
}

/** What is [told] of the last gesture, with the way back, for a while, which goes on where it is not [isShown]. */
@Composable
internal fun Told(told: MutableState<TitleTold?>, gestures: TitleGestures, isShown: Boolean = true) {
    val shown = told.value ?: return
    LaunchedEffect(shown) {
        delay(ListEdits.TOLD_FOR)
        told.value = null
    }
    if (isShown) ToldLine(shown.words(), if (shown.putBack == null) null else ({ gestures.undo(shown) }))
}

/** On the sheet of [title], under what plays it: what puts it among the favourites or takes it out of them, and what adds it to a playlist. Nothing where the viewer has no lists. */
@Composable
internal fun OwnButtons(title: MovieTitle, gestures: TitleGestures) {
    if (!gestures.isOffered) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GuideButton(stringResource(if (gestures.isFavourite(title)) Res.string.menu_remove_favourite else Res.string.menu_add_favourite), isMain = false) { gestures.turnFavourite(title) }
        GuideButton(stringResource(Res.string.menu_add_to_playlist), isMain = false) { gestures.openPlaylists(title) }
    }
}
