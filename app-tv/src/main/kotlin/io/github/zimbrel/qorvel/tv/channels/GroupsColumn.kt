package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.list_rank_by
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_country_theme
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.tv.organize.MovePlace
import io.github.zimbrel.qorvel.tv.organize.Selection
import io.github.zimbrel.qorvel.tv.ui.SearchSign
import io.github.zimbrel.qorvel.tv.ui.SettingsSign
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
    /** The groups of [ranking], as they show. */
    val ranked: RankedList
    val ranking: ChannelRanking
    val focus: ChannelListFocus

    /** The selected group and its channel, null when the list has no channel. */
    val position: ChannelListPosition?

    /** The country whose themes show, null at the level of the countries. */
    val openCountry: Country?

    /** Whether the remote is on a country folded. */
    val isOnCountry: Boolean

    /** Whether the keys move the selected group rather than the remote. */
    val isMoving: Boolean

    /** Whether the way to the settings shows under the groups. */
    val hasSettings: Boolean

    /** What is ticked, null where nothing can be: each line shows its own tick. */
    val ticked: Selection<*>? get() = null
}

/** The way to the search, how the channels are ranked, the groups that makes, and the way to the settings. */
@Composable
internal fun GroupsColumn(cursor: GroupsColumnState, level: RenderLevel, heightScale: Float, modifier: Modifier = Modifier) = Column(modifier) {
    OpeningLine(cursor, ChannelListFocus.SEARCH, Res.string.search_label, level, Modifier.padding(bottom = 4.dp).height(GROUP_HEIGHT * heightScale)) { SearchSign(it) }
    RankingSelector(cursor, level)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 7.dp)) {
        val height = GROUP_HEIGHT * heightScale
        val shown = (maxHeight / (height + GAP)).toInt().coerceAtLeast(1)
        val ranked = cursor.ranked
        val entries by remember(cursor) { derivedStateOf { cursor.ranked.entries(cursor.openCountry) } }
        val selected by remember(cursor) {
            derivedStateOf {
                val group = cursor.position?.group
                entries.indexOfFirst { it is GroupEntry.Group && it.index == group }.takeIf { it >= 0 }
                    ?: entries.indexOfFirst { it is GroupEntry.Country && group in it.themes }.coerceAtLeast(0)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
            for (index in windowOf(entries.size, selected, shown)) {
                val entry = entries[index]
                val first = if (entry is GroupEntry.Group) entry.index else (entry as GroupEntry.Country).themes.first()
                key(entry is GroupEntry.Group, ranked.groups[first].key) { Entry(entry, ranked, cursor, level, Modifier.height(height)) }
            }
        }
    }
    if (cursor.hasSettings) {
        OpeningLine(cursor, ChannelListFocus.SETTINGS, Res.string.settings_title, level, Modifier.padding(top = 4.dp).height(GROUP_HEIGHT * heightScale)) { SettingsSign(it) }
    }
}

@Composable
private fun Entry(entry: GroupEntry, ranked: RankedList, cursor: GroupsColumnState, level: RenderLevel, modifier: Modifier) = when (entry) {
    is GroupEntry.Country -> {
        val mark by remember(cursor, entry) {
            derivedStateOf {
                when {
                    entry.isOpen || cursor.position?.group !in entry.themes -> LineMark.NONE
                    cursor.isOnCountry -> LineMark.FOCUSED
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
            isOpen = entry.isOpen, tick = tick,
        )
    }
    is GroupEntry.Group -> {
        val mark by remember(cursor, entry) {
            derivedStateOf {
                when {
                    cursor.position?.group != entry.index -> LineMark.NONE
                    !cursor.focus.isInTheColumn -> LineMark.SELECTED
                    cursor.isMoving -> LineMark.MOVING
                    else -> LineMark.FOCUSED
                }
            }
        }
        val group = ranked.groups[entry.index]
        // Nothing is ticked among the favourites, nor the channels watched last.
        val tick by remember(cursor, group.key) {
            derivedStateOf { cursor.ticked?.takeUnless { group.isComposed }?.let { if (group.key in it.groups) Tick.ALL else Tick.NONE } }
        }
        EntryLine(
            groupTitle(ranked.container(entry.index), ranked.name(entry.index)), group.channels.size, mark, level,
            modifier.listCursor(mark).ticked(tick?.let { tickSpoken(it) }), isUnderCountry = entry.isUnderCountry, tick = tick,
        )
    }
}

@Composable
private fun EntryLine(
    title: String,
    channels: Int,
    mark: LineMark,
    level: RenderLevel,
    modifier: Modifier,
    isOpen: Boolean = false,
    isUnderCountry: Boolean = false,
    tick: Tick? = null,
) {
    val colors = cadranFocusColors()
    val isFocused = mark == LineMark.FOCUSED
    Row(
        modifier
            .fillMaxWidth()
            .then(
                when (mark) {
                    LineMark.FOCUSED -> Modifier.background(colors.focusedContainer, cornerOf(level))
                    LineMark.MOVING -> Modifier.background(CadranColors.SurfaceActive, cornerOf(level)).border(MOVING_EDGE, MaterialTheme.colorScheme.primary, cornerOf(level))
                    else -> Modifier
                },
            )
            .padding(start = if (isUnderCountry) 20.dp else 9.dp, end = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = when {
            isFocused -> colors.focusedContent
            mark != LineMark.NONE || isOpen -> MaterialTheme.colorScheme.primary
            else -> CadranColors.TagText
        }
        val style = cadranText(if (isUnderCountry) 11.sp else 12.sp).copy(fontWeight = FontWeight.Bold)
        tick?.let { TickBox(it, color, mark = if (isFocused) colors.focusedContainer else CadranColors.Surface) }
        Text(title, Modifier.weight(1f), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(LocalFormats.current.number(channels), color = if (isFocused) color else CadranColors.TextSecondary, style = style, maxLines = 1)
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

/** Leads to another screen: the remote is on it when the list is at [focus]. */
@Composable
private fun OpeningLine(cursor: GroupsColumnState, focus: ChannelListFocus, title: StringResource, level: RenderLevel, modifier: Modifier, sign: @Composable (Color) -> Unit) {
    val mark = if (cursor.focus == focus) LineMark.FOCUSED else LineMark.NONE
    val colors = cadranFocusColors()
    val color = if (mark == LineMark.FOCUSED) colors.focusedContent else CadranColors.TagText
    Row(
        modifier
            .fillMaxWidth()
            .listCursor(mark)
            .then(if (mark == LineMark.FOCUSED) Modifier.background(colors.focusedContainer, cornerOf(level)) else Modifier)
            .padding(horizontal = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sign(color)
        Text(
            stringResource(title), color = color, style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RankingSelector(cursor: GroupsColumnState, level: RenderLevel) {
    val mark = if (cursor.focus == ChannelListFocus.RANKING) LineMark.FOCUSED else LineMark.NONE
    val accent = MaterialTheme.colorScheme.primary
    val isFocused = mark == LineMark.FOCUSED
    Column(
        Modifier
            .fillMaxWidth()
            .listCursor(mark)
            .border(if (isFocused) 1.5.dp else 0.5.dp, if (isFocused) accent else CadranColors.HairlineStrong, cornerOf(level))
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(stringResource(Res.string.list_rank_by), color = CadranColors.TextSecondary, style = cadranText(10.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ChannelRanking.entries.forEach { ranking ->
                val isChosen = cursor.ranking == ranking
                Text(
                    rankingName(ranking),
                    Modifier
                        .background(if (isChosen) CadranColors.Hairline else Color.Transparent, RoundedCornerShape(3.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    color = if (isChosen) accent else CadranColors.TagText,
                    style = cadranText(10.sp).copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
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

private val GROUP_HEIGHT = 27.dp
private val GAP = 2.dp

/**
 * What the remote reaches in the column, as it is read aloud: the search, the ranking, a group or a country, the settings; null beside it.
 * [move] is where the selected group would go while the keys move it.
 */
@Composable
internal fun columnSpoken(column: GroupsColumnState, move: MovePlace? = null): String? = when (column.focus) {
    ChannelListFocus.SEARCH -> stringResource(Res.string.search_label)
    ChannelListFocus.SETTINGS -> stringResource(Res.string.settings_title)
    ChannelListFocus.RANKING -> stringResource(Res.string.list_rank_by) + " : " + rankingName(column.ranking)
    ChannelListFocus.COUNTRIES, ChannelListFocus.GROUPS -> column.position?.let { at ->
        val ranked = column.ranked
        val container = ranked.container(at.group)
        val title = groupTitle(container, ranked.name(at.group))
        val country = if (column.isOnCountry) ranked.entries(null).firstOrNull { it is GroupEntry.Country && at.group in it.themes } as GroupEntry.Country? else null
        val whole = if (container is CountryTheme) "${countryTitle(container.country)}, $title" else title
        when {
            country != null -> countrySpoken(country)
            move != null -> stringResource(Res.string.list_moving_at, whole, move.to + 1, move.count)
            // A theme is under its country, which was said when the remote reached it.
            container is CountryTheme && at.channel != null -> {
                val channels = ranked.groups[at.group].channels.size
                "$title, ${pluralStringResource(Res.plurals.list_group_channels, channels, LocalFormats.current.number(channels))}"
            }
            at.channel == null -> "$whole. ${stringResource(Res.string.list_group_empty)}. ${stringResource(Res.string.list_help_group_empty)}"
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
