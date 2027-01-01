package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_both_hidden
import io.github.zimbrel.qorvel.resources.batch_channels_hidden
import io.github.zimbrel.qorvel.resources.batch_countries_hidden
import io.github.zimbrel.qorvel.resources.batch_favourites_added
import io.github.zimbrel.qorvel.resources.batch_favourites_removed
import io.github.zimbrel.qorvel.resources.batch_recent_removed
import io.github.zimbrel.qorvel.resources.batch_group_joined
import io.github.zimbrel.qorvel.resources.batch_group_left
import io.github.zimbrel.qorvel.resources.batch_group_made
import io.github.zimbrel.qorvel.resources.batch_groups_hidden
import io.github.zimbrel.qorvel.resources.batch_items_shown
import io.github.zimbrel.qorvel.resources.batch_playlist_made
import io.github.zimbrel.qorvel.resources.organize_channel_hidden
import io.github.zimbrel.qorvel.resources.organize_country_hidden
import io.github.zimbrel.qorvel.resources.organize_engine_chosen
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_group_deleted
import io.github.zimbrel.qorvel.resources.organize_group_hidden
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_kept
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_group_made
import io.github.zimbrel.qorvel.resources.organize_group_renamed_elsewhere
import io.github.zimbrel.qorvel.resources.organize_logo_changed
import io.github.zimbrel.qorvel.resources.organize_moved
import io.github.zimbrel.qorvel.resources.organize_not_kept
import io.github.zimbrel.qorvel.resources.organize_playlist_deleted
import io.github.zimbrel.qorvel.resources.organize_playlist_has
import io.github.zimbrel.qorvel.resources.organize_playlist_has_all
import io.github.zimbrel.qorvel.resources.organize_playlist_made
import io.github.zimbrel.qorvel.resources.organize_playlist_renamed
import io.github.zimbrel.qorvel.resources.organize_playlist_renumbered
import io.github.zimbrel.qorvel.resources.organize_recent_removed
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.resources.organize_theme_hidden
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.resources.organize_wrong_time
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.resources.selection_groups
import io.github.zimbrel.qorvel.tv.channels.ChannelListCursor
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.channels.shownName
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The source whose list the screens under this show, null where there is one list of them all: what they ask for is written in that one alone. */
internal val LocalListShown = staticCompositionLocalOf<String?> { null }

/** [content] over the list of [sourceId]. It is made anew over another one: a menu, a name or a PIN asked for over the one before is not to be answered over the next one. */
@Composable
internal fun OverList(sourceId: String?, content: @Composable () -> Unit) = key(sourceId) { CompositionLocalProvider(LocalListShown provides sourceId, content = content) }

/**
 * How the gestures the keys of a list ask for are written, with what they still lack: a text, or the PIN of the profile. What came of each is said
 * by the notice of the screen, and told to the cursor, whose list is to be as before when nothing was written.
 */
@Stable
internal class GestureWriting(
    private val cursor: ChannelListCursor,
    private val organizer: ListOrganizer,
    private val lists: State<ChannelLists>,
    private val hidden: State<List<HiddenItem>>,
    private val notice: ListNotice,
    private val scope: CoroutineScope,
    private val sourceId: String?,
    private val sameOf: (Channel) -> SameChannel?,
    private val onWritten: (OrganizeGesture<Channel>) -> Unit,
) {
    private var asked by mutableStateOf<OrganizeGesture.Asking<Channel>?>(null)

    /** The playlist to delete once it is confirmed, and its name then. */
    private var deleting by mutableStateOf<Pair<PlaylistGesture.Delete, String>?>(null)

    /** The channel of several sources to answer about. */
    private var same by mutableStateOf<SameChannel?>(null)

    /** The gesture that waits for the PIN; once given, it holds for the hidden items as long as they and the app are there. */
    private var locked by mutableStateOf<OrganizeGesture<Channel>?>(null)
    private var pass by mutableStateOf<PinPass?>(null)

    /** Writes [gesture], or asks first for the text it lacks, or whether it is meant. */
    fun make(gesture: OrganizeGesture<Channel>) = when (gesture) {
        is OrganizeGesture.Asking -> asked = gesture
        is PlaylistGesture.Delete -> deleting = gesture to lists.value.playlistOf(gesture.playlist)?.name.orEmpty()
        is SameGesture.Ask -> same = sameOf(gesture.channel)
        else -> write(gesture, pass)
    }

    /** The hidden items are closed: the PIN no longer holds for them. */
    fun forgetPin() {
        pass = null
    }

    /** Nor is a PIN left in its field, for whoever comes back to the app to press OK. */
    fun onAppLeft() {
        pass = null
        locked = null
    }

    private fun write(gesture: OrganizeGesture<Channel>, given: PinPass?) {
        // Asked for here: a screen left at once would never start it.
        val end = organizer.write((given?.let { Unlocked(gesture, it) } ?: gesture).over(sourceId))
        // Named now: it may be gone from the list by then.
        val done = gesture.confirmation(lists.value, cursor.ranked, hidden.value)
        scope.launch {
            val ended = end.await()
            if (ended == GestureEnd.Locked) {
                cursor.onNotWritten(gesture)
                locked = gesture
                return@launch
            }
            val failure = ended.failure()
            if (failure == null) {
                cursor.onWritten(gesture)
                onWritten(gesture)
            } else {
                cursor.onNotWritten(gesture)
            }
            if (ended is GestureEnd.GroupMade && (gesture as? Given)?.gesture in EMPTY) cursor.onGroupMade(ended.group)
            // A key pressed meanwhile took the offer away.
            (failure ?: ended.kept() ?: done)?.let { notice.show(it, offersUndo = cursor.offersUndoOf(gesture)) }
        }
    }

    /** The windows over the list that ask for what a gesture lacks. */
    @Composable
    fun Questions() {
        asked?.let { gesture ->
            AskDialog(
                gesture, cursor.ranked, lists.value, organizer.corrections, onSave = { asked = null; write(Given(gesture, it), null) },
                // What was ticked comes back.
                onCancel = { asked = null; cursor.onNotWritten(gesture) },
            )
        }
        deleting?.let { (gesture, name) ->
            DeletePlaylistDialog(name, onDelete = { deleting = null; write(gesture, null) }, onCancel = { deleting = null; cursor.onNotWritten(gesture) })
        }
        same?.let { its -> SameDialog(its, onAnswer = { same = null; write(it, null) }, onCancel = { same = null }) }
        locked?.let { gesture ->
            PinDialog(
                organizer.pin,
                onRight = {
                    // The app may be left while it is looked at.
                    if (locked === gesture) {
                        locked = null
                        if (cursor.hiddenItems != null) pass = it
                        cursor.onAskedAgain(gesture)
                        write(gesture, it)
                    }
                },
                onCancel = { locked = null },
            )
        }
    }
}

/** The [GestureWriting] of the screen whose keys go to [cursor]; its questions are to be put over it. [onWritten] is told each gesture that was. */
@Composable
internal fun rememberGestureWriting(
    cursor: ChannelListCursor,
    organizer: ListOrganizer,
    lists: State<ChannelLists>,
    hidden: State<List<HiddenItem>>,
    notice: ListNotice,
    sameOf: (Channel) -> SameChannel? = { null },
    onWritten: (OrganizeGesture<Channel>) -> Unit = {},
): GestureWriting {
    val scope = rememberCoroutineScope()
    val sourceId = LocalListShown.current
    val currentOnWritten by rememberUpdatedState(onWritten)
    val currentSameOf by rememberUpdatedState(sameOf)
    val writing = remember(cursor, organizer, notice) { GestureWriting(cursor, organizer, lists, hidden, notice, scope, sourceId, { currentSameOf(it) }) { currentOnWritten(it) } }
    LaunchedEffect(cursor) { snapshotFlow { cursor.hiddenItems == null }.collect { if (it) writing.forgetPin() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { writing.onAppLeft() }
    return writing
}

/** What makes a group with nothing in it yet: the remote goes to it. */
private val EMPTY = setOf(OrganizeGesture.NewGroup<Channel>(null), PlaylistGesture.Make<Channel>(null))

/** Why a group just made is still there once its making was taken back, null for any other end. */
private fun GestureEnd.kept(): Said? = when (this) {
    GestureEnd.GroupKept -> Said(Res.string.organize_group_kept)
    GestureEnd.GroupRenamed -> Said(Res.string.organize_group_renamed_elsewhere)
    else -> null
}

/** What to say of a gesture that changed nothing, null for one that was written. */
internal fun GestureEnd.failure(): Said? = when (this) {
    GestureEnd.Done, is GestureEnd.GroupMade, GestureEnd.GroupKept, GestureEnd.GroupRenamed -> null
    GestureEnd.WrongTime -> Said(Res.string.organize_wrong_time)
    GestureEnd.NotKept -> Said(Res.string.organize_not_kept)
    // The PIN is asked for instead.
    GestureEnd.Locked -> null
    GestureEnd.Failed -> Said(Res.string.organize_failed)
}

/** What to say of a gesture once it is written, null for nothing: the others are not confirmed. */
private fun OrganizeGesture<Channel>.confirmation(lists: ChannelLists, ranked: RankedList, hidden: List<HiddenItem>): Said? {
    fun of(text: StringResource, channel: Channel, group: String? = null, named: String? = group?.let(ranked::nameOf)) = lists.channels[channel]?.let { Said(text, listOfNotNull(named, it.name)) }
    return when (this) {
        is OrganizeGesture.AddFavourite -> of(Res.string.organize_favourite_added, channel)
        is OrganizeGesture.RemoveFavourite -> of(Res.string.organize_favourite_removed, channel)
        is OrganizeGesture.ChooseEngine -> lists.channels[channels.first()]?.let { line -> Said(Res.string.organize_engine_chosen) { listOf(line.name, engineName(engine)) } }
        is OrganizeGesture.AddToGroup -> of(Res.string.organize_group_joined, channel, group)
        is OrganizeGesture.RemoveFromGroup -> of(Res.string.organize_group_left, channel, group)
        is OrganizeGesture.DeleteGroup -> ranked.nameOf(group)?.let { Said(Res.string.organize_group_deleted, listOf(it)) }
        is PlaylistGesture.Add -> lists.playlistOf(playlist)?.let { its ->
            of(if (its.channels.any { it.channel == channel }) Res.string.organize_playlist_has else Res.string.organize_group_joined, channel, named = its.name)
        }
        is PlaylistGesture.AddAll -> lists.playlistOf(playlist)?.let { its ->
            val there = its.channels.mapTo(HashSet()) { it.channel }
            val count = channels.count { it !in there }
            if (count == 0) Said(Res.string.organize_playlist_has_all, listOf(its.name)) else counted(Res.plurals.batch_group_joined, count, its.name)
        }
        is PlaylistGesture.Remove -> lists.playlistOf(playlist)?.let { its ->
            its.channels.firstOrNull { it.channel == channel }?.let { line -> Said(Res.string.organize_group_left) { listOf(its.name, line.shownName()) } }
        }
        is PlaylistGesture.Delete -> lists.playlistOf(playlist)?.let { Said(Res.string.organize_playlist_deleted, listOf(it.name)) }
        is Given -> when (val asked = gesture) {
            is PlaylistGesture.Make -> text?.let { Said(Res.string.organize_playlist_made, listOf(it)) }
            is PlaylistGesture.MakeOf -> text?.let { counted(Res.plurals.batch_playlist_made, asked.channels.size, it) }
            is PlaylistGesture.Rename -> text?.let { Said(Res.string.organize_playlist_renamed, listOf(it)) }
            is PlaylistGesture.Renumber -> text?.let { Said(Res.string.organize_playlist_renumbered, listOf(it)) }
            is OrganizeGesture.NewGroup -> text?.let { Said(Res.string.organize_group_made, listOf(it)) }
            is OrganizeGesture.NewGroupOf -> text?.let { counted(Res.plurals.batch_group_made, asked.channels.size, it) }
            // The image comes later, or not at all.
            is OrganizeGesture.ChangeLogo -> of(Res.string.organize_logo_changed, asked.channel)
            // The list shows the new name.
            is OrganizeGesture.RenameChannel, is OrganizeGesture.RenameGroup -> null
        }
        is OrganizeGesture.HideChannel -> of(Res.string.organize_channel_hidden, channel)
        is OrganizeGesture.HideGroup, is OrganizeGesture.HideCountry, is OrganizeGesture.HideTheme -> (hidden() as? OrderContainer)?.let {
            // A country hidden as the group it is in one ranking leaves the others too.
            Said(if (it is Country) Res.string.organize_country_hidden else if (it is Theme) Res.string.organize_theme_hidden else Res.string.organize_group_hidden) {
                listOf(fullTitle(it, name = null))
            }
        }
        is OrganizeGesture.Show -> hidden.firstOrNull { it.item == item }?.let {
            Said(if (it.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again) { listOf(it.title()) }
        }
        is OrganizeGesture.ShowAll -> shownAgain(items.size)
        is OrganizeGesture.HideAll -> Said {
            val formats = LocalFormats.current
            val (channels, groups) = channels.size to this.groups.size
            when {
                groups == 0 -> pluralStringResource(Res.plurals.batch_channels_hidden, channels, formats.number(channels))
                channels == 0 -> {
                    val areCountries = this.groups.all { OrderContainer.decode(it) is Country }
                    pluralStringResource(if (areCountries) Res.plurals.batch_countries_hidden else Res.plurals.batch_groups_hidden, groups, formats.number(groups))
                }
                else -> stringResource(
                    Res.string.batch_both_hidden,
                    pluralStringResource(Res.plurals.selection_channels, channels, formats.number(channels)),
                    pluralStringResource(Res.plurals.selection_groups, groups, formats.number(groups)),
                )
            }
        }
        // Those that were not, as they were asked for.
        is OrganizeGesture.AddFavourites -> counted(Res.plurals.batch_favourites_added, channels.size)
        is OrganizeGesture.RemoveFavourites -> counted(Res.plurals.batch_favourites_removed, channels.size)
        is OrganizeGesture.RemoveFromRecent -> channels.singleOrNull()?.let { of(Res.string.organize_recent_removed, it) } ?: counted(Res.plurals.batch_recent_removed, channels.size)
        is OrganizeGesture.AddAllToGroup -> ranked.groups.firstOrNull { it.key == group }?.let { personal ->
            counted(Res.plurals.batch_group_joined, channels.count { it !in personal.channels }, ranked.nameOf(group).orEmpty())
        }
        is OrganizeGesture.RemoveAllFromGroup -> counted(Res.plurals.batch_group_left, channels.size, ranked.nameOf(group).orEmpty())
        is OrganizeGesture.Move -> Said(Res.string.organize_moved)
        is OrganizeGesture.Undo -> Said(Res.string.organize_undone)
        is SameGesture -> said()
        else -> null
    }
}

/** What to say of [count] hidden items shown again at once. */
internal fun shownAgain(count: Int) = counted(Res.plurals.batch_items_shown, count)

/** [count] channels, or hidden items, then what [names] names. */
private fun counted(text: PluralStringResource, count: Int, vararg names: String) = Said { pluralStringResource(text, count, LocalFormats.current.number(count), *names) }
