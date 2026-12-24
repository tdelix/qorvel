package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_country_themes
import io.github.zimbrel.qorvel.resources.list_group_channels
import io.github.zimbrel.qorvel.resources.list_group_empty
import io.github.zimbrel.qorvel.resources.list_help_group_empty
import io.github.zimbrel.qorvel.resources.list_help_playlist_empty
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.list_playlist_empty
import io.github.zimbrel.qorvel.resources.list_playlist_said
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_country_theme
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.tv.organize.MovePlace
import io.github.zimbrel.qorvel.tv.organize.Selection
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the column of the groups reads of where the remote is: the list and the guide show the same column. */
@Stable
interface GroupsColumnState {
    /** The groups, as they show. */
    val ranked: RankedList
    val focus: ChannelListFocus

    /** The selected group and its channel, null when the list has no channel. */
    val position: ChannelListPosition?

    /** The country whose themes show, null at the level of the countries. */
    val openCountry: Country?

    /** Whether the remote is in the column rather than beside it: only then does the guide show it, the list always does. */
    val isOpen: Boolean

    /** Whether the remote is on a country folded. */
    val isOnCountry: Boolean

    /** Whether the column has the line that makes a playlist. */
    val makesPlaylists: Boolean

    /** Whether the remote is on that line, [position] being the group it comes from, which still shows. */
    val isOnNewPlaylist: Boolean get() = makesPlaylists && focus == ChannelListFocus.NEW_PLAYLIST

    /** Whether the keys move the selected group rather than the remote. */
    val isMoving: Boolean

    /** What is ticked, null where nothing can be: each line shows its own tick. */
    val ticked: Selection<*>? get() = null
}

/**
 * The groups, those around the selected one where they do not all fit. Without [hasRemote], the one the remote comes back to is marked, not under
 * it; with [hasMenu], the one a menu is open on is outlined: the remote is in that menu. Where it [wrapsNames], those of the other lines have
 * two lines as well; elsewhere one, whose end may be missing.
 */
@Composable
internal fun GroupsColumn(cursor: GroupsColumnState, level: RenderLevel, heightScale: Float, hasRemote: Boolean, modifier: Modifier = Modifier, wrapsNames: Boolean = false, hasMenu: Boolean = false) = BoxWithConstraints(modifier.fillMaxSize()) {
    val row = GroupLineSize.HEIGHT * heightScale
    val ranked = cursor.ranked
    // Those of the profile come first.
    val playlists = ranked.groups.count { it.playlist }
    val hasEnd = playlists in 1..<ranked.groups.size
    val entries by remember(cursor) { derivedStateOf { cursor.ranked.run { if (cursor.makesPlaylists) entriesToMakeOne(cursor.openCountry) else entries(cursor.openCountry) } } }
    val selected by remember(cursor) {
        derivedStateOf {
            val group = cursor.position?.group
            entries.indexOf(GroupEntry.NewPlaylist).takeIf { it >= 0 && cursor.isOnNewPlaylist }
                ?: entries.indexOfFirst { it is GroupEntry.Group && it.index == group }.takeIf { it >= 0 }
                ?: entries.indexOfFirst { it is GroupEntry.Country && group in it.themes }.coerceAtLeast(0)
        }
    }
    // What is measured for the height of the selected line is what its layout is given.
    val names = remember { WholeNames() }
    val forLines = if (hasEnd) maxHeight - PLAYLISTS_END - GroupLineSize.GAP else maxHeight
    val near = windowOf(entries.size, selected, (forLines / (row + GroupLineSize.GAP)).toInt().coerceAtLeast(1))
    val density = LocalDensity.current
    val named = near.filter { wrapsNames || it == selected }.associateWith { key(it) { nameOf(entries[it], ranked, isTicking = cursor.ticked != null, maxWidth, names) } }
    val heightOf = { index: Int -> with(density) { (if (wrapsNames) named.getValue(index).restHeight.toDp() else row).coerceAtLeast(row) } }
    val whole = named[selected]?.let { with(density) { it.height.toDp() } }?.coerceAtLeast(row) ?: row
    val grows = if (selected in near) whole - heightOf(selected) else 0.dp
    val shown = linesAround(selected, entries.size, forLines.value, (row + GroupLineSize.GAP).value, grows.value) { (heightOf(it) + GroupLineSize.GAP).value }
    CompositionLocalProvider(LocalWholeNames provides names) {
        Column(verticalArrangement = Arrangement.spacedBy(GroupLineSize.GAP)) {
            // What a long name takes is taken from the end: the lines before it stay where they are.
            for (index in shown) {
                val entry = entries[index]
                val height = if (index == selected) whole else heightOf(index)
                val first = when (entry) {
                    is GroupEntry.Group -> entry.index
                    is GroupEntry.Country -> entry.themes.first()
                    GroupEntry.NewPlaylist -> null
                }
                key(entry is GroupEntry.Group, first?.let { ranked.groups[it].key }) { Entry(entry, ranked, cursor, level, hasRemote, hasMenu, wrapsNames, Modifier.height(height)) }
                if (hasEnd && index == (if (cursor.makesPlaylists) playlists else playlists - 1)) PlaylistsEnd()
            }
        }
    }
}

/** What the name of [entry] takes in a column of that [width], measured as [EntryLine] lays it out. */
@Composable
private fun nameOf(entry: GroupEntry, ranked: RankedList, isTicking: Boolean, width: Dp, names: WholeNames): WholeName {
    val measurer = rememberTextMeasurer()
    val group = (entry as? GroupEntry.Group)?.let { ranked.groups[it.index] }
    val isUnderCountry = entry is GroupEntry.Group && entry.isUnderCountry
    val title = when (entry) {
        is GroupEntry.Group -> groupTitle(ranked.container(entry.index), ranked.name(entry.index))
        is GroupEntry.Country -> countryTitle(entry.code)
        GroupEntry.NewPlaylist -> newPlaylistTitle()
    }
    val channels = (group?.channels?.size ?: (entry as? GroupEntry.Country)?.channels)?.let { LocalFormats.current.number(it) }.orEmpty()
    val style = nameStyle(isUnderCountry)
    val isTicked = isTicking && entry != GroupEntry.NewPlaylist && group?.let { it.isComposed || it.playlist } != true
    val spacing = with(LocalDensity.current) { SPACING.roundToPx() }
    // Each one is rounded by itself, as the layout does.
    val before = with(LocalDensity.current) {
        startOf(isUnderCountry).roundToPx() + GroupLineSize.END.roundToPx() + (if (group?.playlist == true) SIGN.roundToPx() + spacing else 0) + (if (isTicked) TICK_SIZE.roundToPx() + spacing else 0)
    }
    val room = with(LocalDensity.current) { width.roundToPx() } - before
    return names.of(measurer, title, channels, style, room, spacing, LocalDensity.current, LocalMeasured.current ?: {})
}

/**
 * The lines among [count] that [room] has whole, the [selected] one half-way down where there are enough on each side: each takes its [height], the space
 * after it counted, [usual] at least. What the selected line [grows] by for its whole name is taken from the last ones, for those before it to stay where they
 * are. They are among those [windowOf] gives for lines of the usual height.
 */
internal fun linesAround(selected: Int, count: Int, room: Float, usual: Float, grows: Float = 0f, height: (Int) -> Float): IntRange {
    val size = (room / usual).toInt().coerceAtLeast(1)
    val all = windowOf(count, selected, size)
    if (all.isEmpty()) return all
    var first = selected
    var above = 0f
    while (first > all.first && above + height(first - 1) <= size / 2 * usual + ROUNDED) above += height(--first)
    var last = selected
    var taken = above + height(selected)
    while (last < all.last && taken + height(last + 1) <= room + ROUNDED) taken += height(++last)
    // The column stays full at the end.
    if (last == count - 1) while (first > all.first && taken + height(first - 1) <= room + ROUNDED) taken += height(--first)
    taken += grows
    while (last > selected && taken > room + ROUNDED) taken -= height(last--)
    while (first < selected && taken > room + ROUNDED) taken -= height(first++)
    return first..last
}

/** What sums of heights may be off by. */
private const val ROUNDED = 0.01f

private fun startOf(isUnderCountry: Boolean) = if (isUnderCountry) 20.dp else GroupLineSize.START

@Composable
internal fun nameStyle(isUnderCountry: Boolean) = cadranText(if (isUnderCountry) 11.sp else 12.sp).copy(fontWeight = FontWeight.Bold)

@Composable
private fun Entry(entry: GroupEntry, ranked: RankedList, cursor: GroupsColumnState, level: RenderLevel, hasRemote: Boolean, hasMenu: Boolean, wrapsNames: Boolean, modifier: Modifier) = when (entry) {
    GroupEntry.NewPlaylist -> {
        val mark = if (cursor.isOnNewPlaylist) { if (hasRemote) LineMark.FOCUSED else LineMark.SELECTED } else LineMark.NONE
        EntryLine(newPlaylistTitle(), channels = null, mark, level, modifier.listCursor(mark), wrapsName = wrapsNames)
    }
    is GroupEntry.Country -> {
        val mark by remember(cursor, entry, hasRemote, hasMenu) {
            derivedStateOf {
                when {
                    entry.isOpen || cursor.position?.group !in entry.themes -> LineMark.NONE
                    cursor.isOnCountry && hasRemote -> if (hasMenu) LineMark.ORIGIN else LineMark.FOCUSED
                    else -> LineMark.SELECTED
                }
            }
        }
        val tick by remember(cursor, entry) {
            derivedStateOf {
                cursor.ticked?.let { ticked ->
                    if (Country(entry.code) in ticked.countries) Tick.ALL else Tick.of(entry.themes.count { ranked.groups[it].key in ticked.groups })
                }
            }
        }
        val spoken = listOfNotNull(countrySpoken(entry), tick?.let { tickSpoken(it) }).joinToString(", ")
        EntryLine(
            countryTitle(entry.code), entry.channels, mark, level, modifier.listCursor(mark).semantics { contentDescription = spoken }.ticked(tick?.let { tickSpoken(it) }),
            isOpen = entry.isOpen, tick = tick, wrapsName = wrapsNames,
        )
    }
    is GroupEntry.Group -> {
        val mark by remember(cursor, entry, hasRemote, hasMenu) {
            derivedStateOf {
                when {
                    cursor.position?.group != entry.index -> LineMark.NONE
                    !hasRemote || !cursor.focus.isInTheColumn || cursor.isOnNewPlaylist -> LineMark.SELECTED
                    cursor.isMoving -> LineMark.MOVING
                    hasMenu -> LineMark.ORIGIN
                    else -> LineMark.FOCUSED
                }
            }
        }
        val group = ranked.groups[entry.index]
        // Nothing is ticked among the favourites, nor the channels watched last, and no playlist is.
        val tick by remember(cursor, group.key) {
            derivedStateOf { cursor.ticked?.takeUnless { group.isComposed || group.playlist }?.let { if (group.key in it.groups) Tick.ALL else Tick.NONE } }
        }
        EntryLine(
            groupTitle(ranked.container(entry.index), ranked.name(entry.index)), group.channels.size, mark, level,
            modifier.listCursor(mark).ticked(tick?.let { tickSpoken(it) }), isUnderCountry = entry.isUnderCountry, tick = tick, isPlaylist = group.playlist, wrapsName = wrapsNames,
        )
    }
}

@Composable
private fun newPlaylistTitle() = "+ " + stringResource(Res.string.menu_new_playlist)

/** What the line of a group takes: a screen with a first level of its own shows it by the same lines. */
internal object GroupLineSize {
    val HEIGHT = 27.dp

    /** Between two of them. */
    val GAP = 2.dp

    /** On each side of what it says. */
    val START = 9.dp
    val END = 9.dp

    /** What a tick takes before its name. */
    val TICK = TICK_SIZE + SPACING
}

/** The line of a group, [channels] being how many it has, or null where that is not known. */
@Composable
internal fun EntryLine(
    title: String,
    channels: Int?,
    mark: LineMark,
    level: RenderLevel,
    modifier: Modifier,
    isOpen: Boolean = false,
    isUnderCountry: Boolean = false,
    tick: Tick? = null,
    isPlaylist: Boolean = false,
    wrapsName: Boolean = false,
) {
    val colors = cadranFocusColors()
    val isFocused = mark == LineMark.FOCUSED
    Row(
        modifier
            .fillMaxWidth()
            .then(
                when (mark) {
                    LineMark.FOCUSED -> Modifier.background(colors.focusedContainer, cornerOf(level))
                    LineMark.MOVING, LineMark.ORIGIN -> Modifier.background(CadranColors.SurfaceActive, cornerOf(level)).border(MOVING_EDGE, MaterialTheme.colorScheme.primary, cornerOf(level))
                    LineMark.SELECTED -> Modifier.background(CadranColors.SurfaceActive, cornerOf(level))
                    LineMark.NONE -> Modifier
                },
            )
            .padding(start = startOf(isUnderCountry), end = GroupLineSize.END),
        horizontalArrangement = Arrangement.spacedBy(SPACING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = when {
            isFocused -> colors.focusedContent
            mark != LineMark.NONE || isOpen -> MaterialTheme.colorScheme.primary
            else -> CadranColors.TagText
        }
        val style = nameStyle(isUnderCountry)
        tick?.let { TickBox(it, color, mark = if (isFocused) colors.focusedContainer else CadranColors.Surface) }
        if (isPlaylist) PlaylistSign(if (isFocused) color else MaterialTheme.colorScheme.primary, SIGN)
        val number = channels?.let { LocalFormats.current.number(it) }.orEmpty()
        val numberColor = if (isFocused) color else CadranColors.TextSecondary
        if (mark == LineMark.NONE && !wrapsName) {
            Text(title, Modifier.weight(1f), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(number, color = numberColor, style = style, maxLines = 1)
        } else {
            WholeNameLine(title, number, color, numberColor, style, SPACING, Modifier.weight(1f), if (mark == LineMark.NONE) REST_LINES else WHOLE_NAME_LINES)
        }
    }
}

/** A country as it is read aloud: folded, with the number of its themes and of their channels; open, above them, by its name alone. */
@Composable
internal fun countrySpoken(entry: GroupEntry.Country): String {
    val title = countryTitle(entry.code)
    if (entry.isOpen) return title
    val formats = LocalFormats.current
    return listOf(
        title,
        pluralStringResource(Res.plurals.list_country_themes, entry.themes.size, formats.number(entry.themes.size)),
        pluralStringResource(Res.plurals.list_group_channels, entry.channels, formats.number(entry.channels)),
    ).joinToString(", ")
}

@Composable
internal fun rankingName(ranking: ChannelRanking): String = stringResource(
    when (ranking) {
        ChannelRanking.COUNTRY -> Res.string.list_rank_country
        ChannelRanking.THEME -> Res.string.list_rank_theme
        ChannelRanking.COUNTRY_THEME -> Res.string.list_rank_country_theme
    },
)

private fun cornerOf(level: RenderLevel) = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMin)

private val SIGN = 13.dp
private val SPACING = 6.dp

/**
 * What the remote reaches in the column, as it is read aloud: a group or a country; null beside it.
 * [move] is where the selected group would go while the keys move it, [howToFill] what is said of a playlist without any channel, and
 * [howToFillGroup] of another group.
 */
@Composable
internal fun columnSpoken(
    column: GroupsColumnState,
    move: MovePlace? = null,
    howToFill: StringResource = Res.string.list_help_playlist_empty,
    howToFillGroup: StringResource = Res.string.list_help_group_empty,
): String? = when (column.focus) {
    ChannelListFocus.NEW_PLAYLIST -> stringResource(Res.string.menu_new_playlist)
    ChannelListFocus.COUNTRIES, ChannelListFocus.GROUPS -> column.position?.let { at ->
        val ranked = column.ranked
        val container = ranked.container(at.group)
        val title = groupTitle(container, ranked.name(at.group))
        val country = if (column.isOnCountry) ranked.entries(null).firstOrNull { it is GroupEntry.Country && at.group in it.themes } as GroupEntry.Country? else null
        val isPlaylist = ranked.groups[at.group].playlist
        val whole = when {
            container is CountryTheme -> "${countryTitle(container.country)}, $title"
            isPlaylist -> stringResource(Res.string.list_playlist_said, title)
            else -> title
        }
        when {
            country != null -> countrySpoken(country)
            move != null -> stringResource(Res.string.list_moving_at, whole, move.to + 1, move.count)
            // A theme is under its country, which was said when the remote reached it.
            container is CountryTheme && at.channel != null -> {
                val channels = ranked.groups[at.group].channels.size
                "$title, ${pluralStringResource(Res.plurals.list_group_channels, channels, LocalFormats.current.number(channels))}"
            }
            at.channel == null && isPlaylist -> "$whole. ${stringResource(Res.string.list_playlist_empty)}. ${stringResource(howToFill)}"
            at.channel == null -> "$whole. ${stringResource(Res.string.list_group_empty)}. ${stringResource(howToFillGroup)}"
            else -> whole
        }
    }
    else -> null
}

/** The country whose themes show in the column: that of the selected group, unless the remote is at the level of the countries. */
internal fun RankedList.openCountryAt(focus: ChannelListFocus, position: ChannelListPosition?): Country? =
    position?.takeIf { focus in OPEN_ON }?.let { groups[it.group].country }

/** Whether the remote is on a country folded. */
internal fun RankedList.isOnCountryAt(focus: ChannelListFocus, position: ChannelListPosition?): Boolean =
    focus == ChannelListFocus.COUNTRIES && position?.let { groups[it.group].country } != null

private val OPEN_ON = setOf(ChannelListFocus.GROUPS, ChannelListFocus.CHANNELS, ChannelListFocus.PROGRAMMES)
