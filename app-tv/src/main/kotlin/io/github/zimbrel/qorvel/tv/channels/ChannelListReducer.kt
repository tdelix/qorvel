package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.guide.GuideProgramme

/** Keys the channel list reacts to; the screen translates the resolved remote actions into them. [MENU] is a long OK. */
enum class ChannelListKey { UP, DOWN, LEFT, RIGHT, NEXT_GROUP, PREVIOUS_GROUP, OK, MENU, BACK }

/**
 * The part of the list the keys act on: the profile in use where it shows, the way to the search, then the ranking selector, top the column of
 * the groups; the way to the settings, where there is one, is under it, one Left from any line of the column. Where the groups are themes
 * of countries, the column first shows the countries alone, folded: [COUNTRIES] is on one of them, [GROUPS] on a theme of the country
 * open, or on a group of its own.
 */
enum class ChannelListFocus { PROFILE, SEARCH, RANKING, SETTINGS, COUNTRIES, GROUPS, CHANNELS, PROGRAMMES }

/**
 * A group of the list, its channels in the order they are shown: the reducer sorts nothing.
 * [key] is unique within a ranking; a channel may be in several groups, once in each.
 */
data class ChannelGroup<C : Any>(
    val key: String,
    val channels: List<C>,
    val favourites: Boolean = false,
    /** Made by the user: it follows the favourites, and may be empty. */
    val personal: Boolean = false,
    /** The country it is a theme of, where the groups have two levels: it stays under it. */
    val country: Country? = null,
    /** The channels watched last, the last first: their order is that of the time. */
    val recent: Boolean = false,
) {
    /** Made by the app from what the user did: neither moved, nor hidden, nor ticked as a group. */
    val isComposed: Boolean get() = favourites || recent
}

/**
 * What is known of a channel's programmes, by ascending start. Times are UTC milliseconds with the
 * guide and source offsets already applied, so that they compare with the clock.
 */
data class ChannelProgrammes(
    val programmes: List<GuideProgramme>,
    /** Start of the oldest programme that can be replayed, null without catch-up. */
    val replayFrom: Long?,
)

/**
 * Where the list stands. The row is known by its group and channel, not by an index: the list changes
 * while it is open (refresh, hidden channels). Read it through [positionIn].
 */
data class ChannelListState<C : Any>(
    val ranking: ChannelRanking,
    val focus: ChannelListFocus,
    /** Null only on a group without any channel. */
    val channel: C?,
    /** Null until a key is pressed: the group [homeOf] gives the channel. */
    val group: String? = null,
    /** Row in its group as of the last key; used only when the channel is gone from it. */
    val row: Int = 0,
    /** Start of the programme chosen in their column; null follows the one on air. */
    val programmeStart: Long? = null,
    /** The theme the remote last left for the countries: going back into its country leads to it again, as long as the list is open. */
    val left: String? = null,
)

/** Indexes of the selected group and of its selected channel, null where the group has none. */
data class ChannelListPosition(val group: Int, val channel: Int?)

sealed interface ChannelListOutcome<out C : Any> {
    /** Back from the top of the list, where nothing in it is left to go up to: what is above it is the app's. */
    data object Top : ChannelListOutcome<Nothing>
    data object Search : ChannelListOutcome<Nothing>

    /** The profiles, to change the one in use. */
    data object Profiles : ChannelListOutcome<Nothing>
    data object Settings : ChannelListOutcome<Nothing>

    /** The live of [channel], in the window above the list, or on the whole screen where the window shows it already. */
    data class Play<C : Any>(val channel: C, val fullScreen: Boolean = false) : ChannelListOutcome<C>

    /** The same for a [programme] of its past. */
    data class Replay<C : Any>(val channel: C, val programme: GuideProgramme, val fullScreen: Boolean = false) : ChannelListOutcome<C>

    /** The reminder of a programme to come is to be set, or taken off; the list stays. */
    data class Remind<C : Any>(val channel: C, val programme: GuideProgramme) : ChannelListOutcome<C>
}

/** What the window above a screen plays: the live of [channel], or the programme of its past that started at [replayStart]. */
data class InsetShows<C : Any>(val channel: C, val replayStart: Long?) {
    fun isLiveOf(other: C) = channel == other && replayStart == null

    fun isReplayOf(other: C, start: Long) = channel == other && replayStart == start
}

/** The state after a key, and what it leads to beside the list: a channel or a programme to play, another screen, what is above the list. */
data class ChannelListStep<C : Any>(val state: ChannelListState<C>, val outcome: ChannelListOutcome<C>? = null)

fun <C : Any> openChannelList(channel: C, ranking: ChannelRanking): ChannelListState<C> =
    ChannelListState(ranking, ChannelListFocus.CHANNELS, channel)

/**
 * The list's navigation; the menus are those of `stepOrganize`, and [ChannelListKey.MENU] does
 * nothing here. [groups] are those of the state's ranking, favourites first;
 * [programmesOf] gives what is known of a channel's programmes, null while they are not read yet.
 * Nothing leads to an empty place: Right stays on a channel without a guide, Channel + / − skip a group without
 * channels, and a hole in the guide selects the next programme. Back goes up one level at a time, from the programmes to the channel, its
 * group, then its country where it is folded under it; from the top, [ChannelListOutcome.Top] leaves it to the app to go further up.
 *
 * @param hasProfile whether the profile in use shows above the search, for Up to reach it.
 * @param hasSettings whether the way to the settings shows under the groups: Left from the edge of the column leads to it, from any
 *   group, country folded or the search, and it is one Left from the ranking selector.
 * @param shown what the window above the list plays, null where nothing does: OK on it gives it the whole screen, OK elsewhere puts in it.
 */
fun <C : Any> stepChannelList(
    groups: List<ChannelGroup<C>>,
    state: ChannelListState<C>,
    key: ChannelListKey,
    now: Long,
    programmesOf: (C) -> ChannelProgrammes?,
    hasProfile: Boolean = false,
    hasSettings: Boolean = false,
    shown: InsetShows<C>? = null,
): ChannelListStep<C> {
    val position = state.positionIn(groups)
    val current = position?.let { state.at(groups, it) } ?: state
    return when {
        key == ChannelListKey.NEXT_GROUP -> ChannelListStep(current.jump(groups, position, forward = true))
        key == ChannelListKey.PREVIOUS_GROUP -> ChannelListStep(current.jump(groups, position, forward = false))
        // Without a channel anywhere, nothing in the list is above anything else.
        position == null && key == ChannelListKey.BACK -> ChannelListStep(current, ChannelListOutcome.Top)
        // The list is empty or not read yet: the channel of the state is not on the screen.
        position == null && key == ChannelListKey.OK && !current.focus.isAroundTheGroups -> ChannelListStep(current)
        current.focus == ChannelListFocus.PROFILE -> current.onProfile(groups, key)
        current.focus == ChannelListFocus.SEARCH -> current.onSearch(groups, key, hasProfile, hasSettings)
        current.focus == ChannelListFocus.RANKING -> current.onRanking(groups, key, hasSettings)
        current.focus == ChannelListFocus.SETTINGS -> current.onSettings(groups, key)
        position != null && current.focus.isInTheColumn && groups[position.group].country != null ->
            if (current.focus == ChannelListFocus.COUNTRIES) current.onCountries(groups, position, key, hasSettings, shown?.channel) else current.onTheme(groups, position, key)
        current.focus.isInTheColumn -> current.onGroups(groups, position, key, hasSettings, shown?.channel)
        current.focus == ChannelListFocus.CHANNELS -> current.onChannels(groups, key, now, programmesOf, shown)
        else -> current.onProgrammes(key, now, programmesOf, shown)
    }
}

/**
 * The selected row, found again in a list that may have changed; null when no group has a channel. The remote stays in its group: a
 * channel gone from it leaves it at the same row there.
 */
fun <C : Any> ChannelListState<C>.positionIn(groups: List<ChannelGroup<C>>): ChannelListPosition? {
    val at = groups.indexOfFirst { it.key == group }
    if (at >= 0) {
        val channels = groups[at].channels
        val index = if (channel == null) 0 else channels.indexOf(channel)
        if (index in channels.indices) return ChannelListPosition(at, index)
        // The column of the groups keeps its group, whatever happened to the channel, and what is above or under it too.
        if (focus.isInTheColumn || focus.isAroundTheGroups) return ChannelListPosition(at, if (channels.isEmpty()) null else 0)
        if (channels.isNotEmpty()) return ChannelListPosition(at, row.coerceIn(channels.indices))
    }
    return channel?.let { groups.rowOf(it, null) } ?: groups.firstWithChannels()
        // Without a channel left anywhere, the groups of the user can still be reached in their column.
        ?: ChannelListPosition(0, null).takeIf { focus.isInTheColumn && groups.isNotEmpty() }
}

/** The row of [channel] in the group with the key [group] when it has it, else in the group [homeOf] gives it. */
internal fun <C : Any> List<ChannelGroup<C>>.rowOf(channel: C, group: String?): ChannelListPosition? {
    val at = indexOfFirst { it.key == group }.takeIf { it >= 0 && channel in this[it].channels } ?: homeOf(channel) ?: return null
    return ChannelListPosition(at, this[at].channels.indexOf(channel))
}

/** On [channel] in the group with the key [group], where a number typed leads: in the column of the channels, on what is on air. */
internal fun <C : Any> ChannelListState<C>.toNumbered(groups: List<ChannelGroup<C>>, channel: C, group: String): ChannelListState<C> {
    val position = groups.rowOf(channel, group) ?: return this
    return at(groups, position).copy(focus = ChannelListFocus.CHANNELS, programmeStart = null)
}

/**
 * The index of the group a channel goes with when it comes without one (found, reminded, typed, back to): the first that is neither
 * the favourites nor a group of the user, else the first that has it, never the channels watched last. The same as for a number typed.
 */
internal fun <C : Any> List<ChannelGroup<C>>.homeOf(channel: C): Int? =
    indexOfFirst { !it.favourites && !it.personal && !it.recent && channel in it.channels }.takeIf { it >= 0 }
        ?: indexOfFirst { !it.recent && channel in it.channels }.takeIf { it >= 0 }

/** The first channel of the first group that has one, but those watched last, which are all in another group too. */
internal fun List<ChannelGroup<*>>.firstWithChannels(): ChannelListPosition? =
    indexOfFirst { !it.recent && it.channels.isNotEmpty() }.takeIf { it >= 0 }?.let { ChannelListPosition(it, 0) }

/** A line of the column of the groups with the countries folded: a group of its own, or a country with all its [themes]. */
sealed interface GroupLine {
    data class Alone(val group: Int) : GroupLine

    data class OfCountry(val country: Country, val themes: List<Int>) : GroupLine
}

/** The lines of the groups with the countries folded, each country once where its first theme is, even when its themes are apart. */
fun List<ChannelGroup<*>>.groupLines(): List<GroupLine> {
    val themes = HashMap<Country, MutableList<Int>>()
    val lines = ArrayList<GroupLine>()
    forEachIndexed { index, group ->
        val country = group.country
        if (country == null) lines += GroupLine.Alone(index) else themes.getOrPut(country) { mutableListOf<Int>().also { lines += GroupLine.OfCountry(country, it) } } += index
    }
    return lines
}

/** The programmes shown for the focused channel, from three hours before [now] to four hours after. */
fun ChannelProgrammes.listed(now: Long): List<GuideProgramme> =
    programmes.filter { it.end > now - PAST_SHOWN_MS && it.start < now + FUTURE_SHOWN_MS }

/** The programme selected in [listed]: the chosen one, else the one on air, else the next one. */
fun ChannelProgrammes.selectedBy(state: ChannelListState<*>, now: Long): GuideProgramme? {
    val listed = listed(now)
    return listed.firstOrNull { it.start == state.programmeStart } ?: listed.unchosen(now)
}

/** Where programmes overlap, the latest start wins; a hole falls on the next programme. */
private fun List<GuideProgramme>.unchosen(now: Long): GuideProgramme? =
    lastOrNull { it.isOnAt(now) } ?: firstOrNull { it.start > now } ?: lastOrNull()

private const val PAST_SHOWN_MS = 3 * 60 * 60_000L
private const val FUTURE_SHOWN_MS = 4 * 60 * 60_000L

private val ChannelListFocus.isAroundTheGroups get() = this in AROUND_THE_GROUPS

private val AROUND_THE_GROUPS = setOf(ChannelListFocus.PROFILE, ChannelListFocus.SEARCH, ChannelListFocus.RANKING, ChannelListFocus.SETTINGS)

/** On a line of the column of the groups: a country folded, a theme, or a group of its own. */
internal val ChannelListFocus.isInTheColumn get() = this == ChannelListFocus.COUNTRIES || this == ChannelListFocus.GROUPS

/**
 * Into the column of the groups from beside it: on the group selected, or on its country folded, its theme being the one to go back
 * to in it.
 */
internal fun <C : Any> ChannelListState<C>.intoTheColumn(groups: List<ChannelGroup<C>>): ChannelListState<C> {
    val position = positionIn(groups)
    if (position == null || groups[position.group].country == null) return copy(focus = ChannelListFocus.GROUPS)
    return at(groups, position).copy(focus = ChannelListFocus.COUNTRIES, left = groups[position.group].key)
}

/** It shows above the channels: the column of the search and of the groups is on its left. */
private fun <C : Any> ChannelListState<C>.onProfile(groups: List<ChannelGroup<C>>, key: ChannelListKey): ChannelListStep<C> = when (key) {
    ChannelListKey.OK -> ChannelListStep(this, ChannelListOutcome.Profiles)
    ChannelListKey.DOWN, ChannelListKey.LEFT -> ChannelListStep(copy(focus = ChannelListFocus.SEARCH))
    ChannelListKey.RIGHT -> ChannelListStep(intoTheColumn(groups))
    ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
    else -> ChannelListStep(this)
}

private fun <C : Any> ChannelListState<C>.onSearch(
    groups: List<ChannelGroup<C>>,
    key: ChannelListKey,
    hasProfile: Boolean,
    hasSettings: Boolean,
): ChannelListStep<C> = when (key) {
    ChannelListKey.OK -> ChannelListStep(this, ChannelListOutcome.Search)
    ChannelListKey.UP -> ChannelListStep(if (hasProfile) copy(focus = ChannelListFocus.PROFILE) else this)
    ChannelListKey.LEFT -> ChannelListStep(if (hasSettings) copy(focus = ChannelListFocus.SETTINGS) else this)
    ChannelListKey.DOWN -> ChannelListStep(copy(focus = ChannelListFocus.RANKING))
    ChannelListKey.RIGHT -> ChannelListStep(intoTheColumn(groups))
    ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
    else -> ChannelListStep(this)
}

/** The selected group and its channel stay as they are, but in another ranking. */
private fun <C : Any> ChannelListState<C>.onRanking(groups: List<ChannelGroup<C>>, key: ChannelListKey, hasSettings: Boolean): ChannelListStep<C> = when (key) {
    ChannelListKey.OK -> ChannelListStep(copy(ranking = ranking.next(), group = null, row = 0, left = null))
    ChannelListKey.UP -> ChannelListStep(copy(focus = ChannelListFocus.SEARCH))
    ChannelListKey.DOWN, ChannelListKey.RIGHT -> ChannelListStep(intoTheColumn(groups))
    ChannelListKey.LEFT -> ChannelListStep(if (hasSettings) copy(focus = ChannelListFocus.SETTINGS) else this)
    ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
    else -> ChannelListStep(this)
}

/** The group stays selected, to go back to it. The ranking selector is one Left away, as the settings are from it. */
private fun <C : Any> ChannelListState<C>.onSettings(groups: List<ChannelGroup<C>>, key: ChannelListKey): ChannelListStep<C> = when (key) {
    ChannelListKey.OK -> ChannelListStep(this, ChannelListOutcome.Settings)
    ChannelListKey.UP, ChannelListKey.RIGHT -> ChannelListStep(intoTheColumn(groups))
    ChannelListKey.LEFT -> ChannelListStep(copy(focus = ChannelListFocus.RANKING))
    ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
    else -> ChannelListStep(this)
}

/** On a group of its own, or on any group where there are no countries: Up and Down go from line to line, a country folded being one. */
private fun <C : Any> ChannelListState<C>.onGroups(
    groups: List<ChannelGroup<C>>,
    position: ChannelListPosition?,
    key: ChannelListKey,
    hasSettings: Boolean,
    playing: C?,
): ChannelListStep<C> {
    val lines = groups.groupLines()
    val line = position?.let { lines.indexOfGroup(it.group) }
    return when (key) {
        ChannelListKey.UP -> ChannelListStep(if (line == null || line == 0) copy(focus = ChannelListFocus.RANKING) else toLine(groups, lines[line - 1], playing))
        ChannelListKey.DOWN -> ChannelListStep(
            when {
                hasSettings && (line == null || line == lines.lastIndex) -> copy(focus = ChannelListFocus.SETTINGS)
                line == null -> this
                else -> toLine(groups, lines[(line + 1).coerceAtMost(lines.lastIndex)], playing)
            },
        )
        ChannelListKey.RIGHT, ChannelListKey.OK ->
            ChannelListStep(if (position?.channel == null) this else copy(focus = ChannelListFocus.CHANNELS))
        ChannelListKey.LEFT -> ChannelListStep(copy(focus = leftOfTheColumn(hasSettings)))
        ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
        else -> ChannelListStep(this)
    }
}

/** On a country folded: Up and Down go from line to line, OK and Right open it, on the theme to come back to. */
private fun <C : Any> ChannelListState<C>.onCountries(
    groups: List<ChannelGroup<C>>,
    position: ChannelListPosition,
    key: ChannelListKey,
    hasSettings: Boolean,
    playing: C?,
): ChannelListStep<C> {
    val lines = groups.groupLines()
    val line = lines.indexOfGroup(position.group)
    return when (key) {
        ChannelListKey.UP -> ChannelListStep(if (line == 0) copy(focus = ChannelListFocus.RANKING) else toLine(groups, lines[line - 1], playing))
        ChannelListKey.DOWN -> ChannelListStep(
            when {
                line < lines.lastIndex -> toLine(groups, lines[line + 1], playing)
                hasSettings -> copy(focus = ChannelListFocus.SETTINGS)
                else -> this
            },
        )
        ChannelListKey.RIGHT, ChannelListKey.OK -> ChannelListStep(copy(focus = ChannelListFocus.GROUPS))
        ChannelListKey.LEFT -> ChannelListStep(copy(focus = leftOfTheColumn(hasSettings)))
        ChannelListKey.BACK -> ChannelListStep(this, ChannelListOutcome.Top)
        else -> ChannelListStep(this)
    }
}

/** On a theme of the country open: Up and Down stay among its themes, without going round; Left and Back fold it. */
private fun <C : Any> ChannelListState<C>.onTheme(groups: List<ChannelGroup<C>>, position: ChannelListPosition, key: ChannelListKey): ChannelListStep<C> {
    val themes = (groups.groupLines().first { it is GroupLine.OfCountry && position.group in it.themes } as GroupLine.OfCountry).themes
    val theme = themes.indexOf(position.group)
    return when (key) {
        ChannelListKey.UP -> ChannelListStep(themes.getOrNull(theme - 1)?.let { toGroup(groups, it) } ?: this)
        ChannelListKey.DOWN -> ChannelListStep(themes.getOrNull(theme + 1)?.let { toGroup(groups, it) } ?: this)
        ChannelListKey.RIGHT, ChannelListKey.OK -> ChannelListStep(if (position.channel == null) this else copy(focus = ChannelListFocus.CHANNELS))
        ChannelListKey.LEFT, ChannelListKey.BACK -> ChannelListStep(copy(focus = ChannelListFocus.COUNTRIES, left = groups[position.group].key))
        else -> ChannelListStep(this)
    }
}

/** Where Left from a line of the column leads: the settings, near whichever line, or the ranking selector where there are none. */
private fun leftOfTheColumn(hasSettings: Boolean) = if (hasSettings) ChannelListFocus.SETTINGS else ChannelListFocus.RANKING

/** The index of the line that has the group at [group]. */
internal fun List<GroupLine>.indexOfGroup(group: Int): Int =
    indexOfFirst { (it is GroupLine.Alone && it.group == group) || (it is GroupLine.OfCountry && group in it.themes) }

/** On [line]: a group of its own, or a country folded, on the theme [arrivalIn] gives, the channel [playing] in it. */
private fun <C : Any> ChannelListState<C>.toLine(groups: List<ChannelGroup<C>>, line: GroupLine, playing: C?): ChannelListState<C> = when (line) {
    is GroupLine.Alone -> toGroup(groups, line.group)
    is GroupLine.OfCountry -> onCountry(groups, arrivalIn(groups, line.themes, playing), playing)
}

/** On the country of the theme at [theme], folded, on [playing] where that theme has it. */
internal fun <C : Any> ChannelListState<C>.onCountry(groups: List<ChannelGroup<C>>, theme: Int, playing: C?): ChannelListState<C> {
    val channels = groups[theme].channels
    val row = playing?.let(channels::indexOf)?.takeIf { it >= 0 } ?: 0
    return at(groups, ChannelListPosition(theme, if (channels.isEmpty()) null else row)).copy(focus = ChannelListFocus.COUNTRIES, programmeStart = null)
}

/** The theme a country opens on: the one last left in it, else that of the channel [playing], else its first; among [themes] that [stays]. */
internal fun <C : Any> ChannelListState<C>.arrivalIn(
    groups: List<ChannelGroup<C>>,
    themes: List<Int>,
    playing: C?,
    stays: (Int) -> Boolean = { true },
): Int {
    val kept = themes.filter(stays)
    return kept.firstOrNull { groups[it].key == left } ?: playing?.let { kept.firstOrNull { theme -> playing in groups[theme].channels } } ?: kept.first()
}

private fun <C : Any> ChannelListState<C>.onChannels(
    groups: List<ChannelGroup<C>>,
    key: ChannelListKey,
    now: Long,
    programmesOf: (C) -> ChannelProgrammes?,
    shown: InsetShows<C>?,
): ChannelListStep<C> = when (key) {
    ChannelListKey.UP -> ChannelListStep(around(groups, -1))
    ChannelListKey.DOWN -> ChannelListStep(around(groups, 1))
    ChannelListKey.LEFT, ChannelListKey.BACK -> ChannelListStep(copy(focus = ChannelListFocus.GROUPS))
    ChannelListKey.RIGHT -> {
        // Not read yet is not empty: a key that waited for the guide would make the next ones act on the wrong column.
        val nothingToShow = channel == null || programmesOf(channel)?.listed(now)?.isEmpty() == true
        ChannelListStep(if (nothingToShow) this else copy(focus = ChannelListFocus.PROGRAMMES, programmeStart = null))
    }
    ChannelListKey.OK -> ChannelListStep(this, channel?.let { playOf(it, shown) })
    else -> ChannelListStep(this)
}

private fun <C : Any> ChannelListState<C>.onProgrammes(
    key: ChannelListKey,
    now: Long,
    programmesOf: (C) -> ChannelProgrammes?,
    shown: InsetShows<C>?,
): ChannelListStep<C> = when (key) {
    ChannelListKey.UP -> ChannelListStep(toProgramme(channel?.let(programmesOf), -1, now))
    ChannelListKey.DOWN -> ChannelListStep(toProgramme(channel?.let(programmesOf), 1, now))
    ChannelListKey.LEFT, ChannelListKey.BACK -> ChannelListStep(copy(focus = ChannelListFocus.CHANNELS, programmeStart = null))
    ChannelListKey.OK -> ChannelListStep(this, channel?.let { programmesOf(it)?.outcomeOn(it, this, now, shown) })
    else -> ChannelListStep(this)
}

private fun <C : Any> ChannelProgrammes.outcomeOn(channel: C, state: ChannelListState<C>, now: Long, shown: InsetShows<C>?): ChannelListOutcome<C>? {
    val selected = selectedBy(state, now) ?: return null
    return when {
        selected.isOnAt(now) -> playOf(channel, shown)
        selected.start > now -> ChannelListOutcome.Remind(channel, selected)
        selected.end <= now && replayFrom != null && selected.start >= replayFrom ->
            ChannelListOutcome.Replay(channel, selected, fullScreen = shown?.isReplayOf(channel, selected.start) == true)
        else -> null
    }
}

/** The live of [channel], in the window where it does not show it yet, else on the whole screen. */
fun <C : Any> playOf(channel: C, shown: InsetShows<C>?): ChannelListOutcome.Play<C> = ChannelListOutcome.Play(channel, fullScreen = shown?.isLiveOf(channel) == true)

private fun <C : Any> ChannelListState<C>.toProgramme(known: ChannelProgrammes?, offset: Int, now: Long): ChannelListState<C> {
    val selected = known?.selectedBy(this, now) ?: return this
    val listed = known.listed(now)
    val target = listed[(listed.indexOf(selected) + offset).coerceIn(listed.indices)]
    // Back on the one selected without a choice, the cursor follows the clock again.
    return copy(programmeStart = target.start.takeUnless { target == listed.unchosen(now) })
}

/** The first channel of the neighbouring group that has one, or of the current group at both ends. */
private fun <C : Any> ChannelListState<C>.jump(
    groups: List<ChannelGroup<C>>,
    from: ChannelListPosition?,
    forward: Boolean,
): ChannelListState<C> {
    if (from == null) return this
    val beyond = if (forward) from.group + 1..groups.lastIndex else from.group - 1 downTo 0
    val target = beyond.firstOrNull { groups[it].channels.isNotEmpty() } ?: from.group.takeIf { from.channel != null } ?: return this
    return toGroup(groups, target).copy(focus = ChannelListFocus.CHANNELS)
}

private fun <C : Any> ChannelListState<C>.toGroup(groups: List<ChannelGroup<C>>, index: Int): ChannelListState<C> =
    at(groups, ChannelListPosition(index, if (groups[index].channels.isEmpty()) null else 0))
        .copy(focus = ChannelListFocus.GROUPS, programmeStart = null)

/** The row [offset] rows away in the group of the state, going round it: only that group shows. */
private fun <C : Any> ChannelListState<C>.around(groups: List<ChannelGroup<C>>, offset: Int): ChannelListState<C> {
    val at = groups.indexOfFirst { it.key == group }
    val channels = groups.getOrNull(at)?.channels ?: return this
    val index = channels.indexOf(channel)
    if (index < 0 || channels.size < 2) return this
    return at(groups, ChannelListPosition(at, (index + offset).mod(channels.size)))
}

/** The state on the row at [position]. */
internal fun <C : Any> ChannelListState<C>.at(groups: List<ChannelGroup<C>>, position: ChannelListPosition): ChannelListState<C> {
    val on = groups[position.group]
    return copy(channel = position.channel?.let { on.channels[it] }, group = on.key, row = position.channel ?: 0)
}

private fun ChannelRanking.next(): ChannelRanking = ChannelRanking.entries[(ordinal + 1) % ChannelRanking.entries.size]

private fun GuideProgramme.isOnAt(time: Long): Boolean = time in start until end
