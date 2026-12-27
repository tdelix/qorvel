package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListPosition
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.GroupsColumnState
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.isInTheColumn
import io.github.zimbrel.qorvel.tv.channels.isOnCountryAt
import io.github.zimbrel.qorvel.tv.channels.onPlaylist
import io.github.zimbrel.qorvel.tv.channels.openCountryAt
import io.github.zimbrel.qorvel.tv.channels.positionIn
import io.github.zimbrel.qorvel.tv.channels.stepChannelList

/**
 * The column of the groups of the guide, and which group its grid shows: the same column as that of the list, whose keys it takes the
 * same way. The remote is in the grid while the state is on the channels.
 *
 * @param lists the list on the screen, which may be replaced at any time.
 * @param canMakePlaylists whether a playlist may be made from it.
 */
@Stable
internal class GuideColumn(
    initial: ChannelListState<Channel>,
    private val lists: State<ChannelLists>,
    private val canMakePlaylists: Boolean = false,
) : GroupsColumnState {
    var state: ChannelListState<Channel> by mutableStateOf(initial)
        private set

    override val focus: ChannelListFocus by derivedStateOf { state.focus }

    override val ranked: RankedList by derivedStateOf { lists.value.shown(state.ranking) }

    override val position: ChannelListPosition? by derivedStateOf { state.positionIn(ranked.groups) }

    override val openCountry: Country? by derivedStateOf { ranked.openCountryAt(focus, position) }

    override val isOnCountry: Boolean by derivedStateOf { ranked.isOnCountryAt(focus, position) }

    override val makesPlaylists: Boolean by derivedStateOf { canMakePlaylists && ranked.groups.isNotEmpty() }

    /** Nothing is moved from the guide. */
    override val isMoving: Boolean get() = false

    override val isOpen: Boolean by derivedStateOf { focus.isInTheColumn }

    /** The group whose grid shows, the first one while the list has no channel; null without any group. */
    val group: Int? by derivedStateOf { position?.group ?: 0.takeIf { ranked.groups.isNotEmpty() } }

    /** The group the remote is on in the column, null on a country folded, on what makes a playlist and anywhere else. */
    private val under by derivedStateOf { position?.takeIf { isOpen && !isOnCountry && !isOnNewPlaylist }?.let { ranked.groups[it.group] } }

    /** The key of the group the remote is on in the column, null on a country folded and anywhere else. */
    val groupUnder: String? by derivedStateOf { under?.key }

    /** The same of a playlist, null on any other group. */
    val playlist: String? by derivedStateOf { under?.takeIf { it.playlist }?.key }

    /** Takes a key as the column of the list does, [shown] being what the window plays, and says what it leads to beside the column. */
    fun press(key: ChannelListKey, shown: InsetShows<Channel>?, isHeld: Boolean = false): ChannelListOutcome<Channel>? {
        val step = stepChannelList(ranked.groups, state, key, now = 0, programmesOf = { null }, shown, isHeld, makesPlaylists)
        state = step.state
        return step.outcome
    }

    /** A number typed leads to [channel], in the group with the key [group]: its grid shows, the column folded. */
    fun goTo(channel: Channel, group: String) {
        val groups = ranked.groups
        val row = groups.firstOrNull { it.key == group }?.channels?.indexOf(channel)?.coerceAtLeast(0) ?: 0
        state = state.copy(focus = ChannelListFocus.CHANNELS, channel = channel, group = group, row = row, programmeStart = null)
    }

    /** The column is on the playlist with that [key], unless it is on one already; where it was if there is none any more. */
    fun toPlaylist(key: String) {
        if (playlist == null) state.onPlaylist(ranked.groups, key)?.let { state = it }
    }

    /** Where a menu of the list leaves the remote: on a group in the column, or on a channel of one, the column folded. */
    fun goTo(at: ChannelListState<Channel>) {
        state = at.copy(ranking = state.ranking, programmeStart = null)
    }

    /**
     * The remote is on [channel], at [line] of the grid of the group with the key [group]: the column is to go back to that group, and to
     * find it again in a list that changes.
     */
    fun follow(channel: Channel?, group: String?, line: Int) {
        if (channel != null && group != null && (channel != state.channel || group != state.group)) state = state.copy(channel = channel, group = group, row = line)
    }
}

/** What a key of the guide is to the column of the groups while the remote is in it, as the list takes it. */
internal fun columnKeyOf(key: GuideKey): ChannelListKey = when (key) {
    GuideKey.UP -> ChannelListKey.UP
    GuideKey.DOWN -> ChannelListKey.DOWN
    GuideKey.LEFT -> ChannelListKey.LEFT
    GuideKey.RIGHT -> ChannelListKey.RIGHT
    GuideKey.OK -> ChannelListKey.OK
    GuideKey.BACK -> ChannelListKey.BACK
    GuideKey.NEXT_GROUP -> ChannelListKey.NEXT_GROUP
    GuideKey.PREVIOUS_GROUP -> ChannelListKey.PREVIOUS_GROUP
}

/** What leaving the grid that way is to the column: from the channels of the list, Left leads to the column, Channel + / − to the next group. */
internal val GuideExit.columnKey: ChannelListKey
    get() = when (this) {
        GuideExit.COLUMN -> ChannelListKey.LEFT
        GuideExit.NEXT_GROUP -> ChannelListKey.NEXT_GROUP
        GuideExit.PREVIOUS_GROUP -> ChannelListKey.PREVIOUS_GROUP
    }
