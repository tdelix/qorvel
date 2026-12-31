package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.receivedNames
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_group_channels
import io.github.zimbrel.qorvel.resources.live_quality_unmarked
import io.github.zimbrel.qorvel.resources.menu_add_channel_to
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_group
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_also_at
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.menu_choose_engine
import io.github.zimbrel.qorvel.resources.menu_delete_group
import io.github.zimbrel.qorvel.resources.menu_delete_playlist
import io.github.zimbrel.qorvel.resources.menu_engine_automatic
import io.github.zimbrel.qorvel.resources.menu_engine_libvlc
import io.github.zimbrel.qorvel.resources.menu_engine_media3
import io.github.zimbrel.qorvel.resources.menu_first_number
import io.github.zimbrel.qorvel.resources.menu_hidden_items
import io.github.zimbrel.qorvel.resources.menu_hide
import io.github.zimbrel.qorvel.resources.menu_hide_channel
import io.github.zimbrel.qorvel.resources.menu_hide_country
import io.github.zimbrel.qorvel.resources.menu_hide_group
import io.github.zimbrel.qorvel.resources.menu_hide_theme
import io.github.zimbrel.qorvel.resources.menu_in_playlist
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.menu_move_in_playlist
import io.github.zimbrel.qorvel.resources.menu_move_playlist
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_regroup_variants
import io.github.zimbrel.qorvel.resources.menu_remove_from_group
import io.github.zimbrel.qorvel.resources.menu_remove_from_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.menu_rename_playlist
import io.github.zimbrel.qorvel.resources.menu_separate_variant
import io.github.zimbrel.qorvel.resources.menu_select_many
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.channels.shownName
import io.github.zimbrel.qorvel.tv.channels.windowOf
import io.github.zimbrel.qorvel.tv.live.qualityNames
import io.github.zimbrel.qorvel.tv.ui.actsAt
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** [menu] over the list: the name of what it is of, then its entries, those around the selected one when they do not all fit. */
@Composable
internal fun OrganizeMenuPanel(
    menu: OrganizeMenu<Channel>,
    ranked: RankedList,
    lists: ChannelLists,
    level: RenderLevel,
    heightScale: Float,
    modifier: Modifier = Modifier,
) = OrganizePanel(menu.title(ranked, lists), menu.entries.size, menu.entries.indexOf(menu.selected), ENTRY_HEIGHT, level, heightScale, modifier.testTag(MENU_TAG)) { index, line ->
    val entry = menu.entries[index]
    Entry(menu.label(entry, ranked, lists), entry == menu.selected, entry in HIDING, level, line, menu.aside(entry, lists), isAsideLong = entry is SeparateVariant)
}

/**
 * What goes over the list: a [title], then [count] lines of [lineHeight], those around the [selected] one when they do not all fit.
 * The heights are those of texts of the usual size, times [heightScale]; the selected line takes [selectedHeight] if that is more, given the width
 * of the lines. A line [acts] for a screen reader as OK does, and [isHeldToo] as OK held down does.
 */
@Composable
internal fun OrganizePanel(
    title: String,
    count: Int,
    selected: Int,
    lineHeight: Dp,
    level: RenderLevel,
    heightScale: Float,
    modifier: Modifier = Modifier,
    selectedHeight: @Composable (width: Dp) -> Dp = { 0.dp },
    acts: Boolean = true,
    isHeldToo: Boolean = false,
    line: @Composable (index: Int, Modifier) -> Unit,
) = BoxWithConstraints(modifier) {
    val height = lineHeight * heightScale
    val titleHeight = TITLE_HEIGHT * heightScale
    val tall = selectedHeight(maxWidth - PADDING * 2).coerceAtLeast(height)
    val shown = ((maxHeight - titleHeight - RULE_HEIGHT - PADDING * 2 - (tall - height)) / height).toInt().coerceAtLeast(1)
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.Card)
    Column(
        Modifier
            .fillMaxWidth()
            .background(CadranColors.Surface, shape)
            .border(1.dp, MaterialTheme.colorScheme.primary, shape)
            .padding(PADDING),
    ) {
        Box(Modifier.height(titleHeight).padding(horizontal = 8.dp), Alignment.CenterStart) {
            Text(title, color = CadranColors.Text, style = cadranTitle(15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.padding(bottom = RULE_HEIGHT - 1.dp).fillMaxWidth().height(1.dp).background(CadranColors.HairlineStrong))
        for (index in windowOf(count, selected, shown)) {
            val place = Modifier.height(if (index == selected) tall else height)
            line(index, if (acts) place.actsAt(index - selected, isHeldToo) else place)
        }
    }
}

/**
 * A line of a menu: [label], under the remote when [isSelected], in the colour of what takes something out of the list when [isHiding], with what is
 * to be known of it [aside], at its end, on two lines when it [isAsideLong].
 */
@Composable
internal fun Entry(label: String, isSelected: Boolean, isHiding: Boolean, level: RenderLevel, modifier: Modifier, aside: String? = null, isAsideLong: Boolean = false) {
    val colors = cadranFocusColors()
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    Row(
        modifier
            .fillMaxWidth()
            .then(if (isSelected) Modifier.testTag(MENU_CURSOR_TAG).background(colors.focusedContainer, corner) else Modifier)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .padding(horizontal = 8.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            color = when {
                isSelected -> colors.focusedContent
                isHiding -> MaterialTheme.colorScheme.error
                else -> CadranColors.Text
            },
            style = cadranText(12.5.sp).copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val asideColor = if (isSelected) colors.focusedContent else CadranColors.TextSecondary
        if (aside != null && isAsideLong) Text(
            aside, Modifier.widthIn(max = LONG_ASIDE * LocalDensity.current.fontScale), asideColor, style = cadranText(10.sp).copy(lineHeight = 1.15.em, textAlign = TextAlign.End), maxLines = 2, overflow = TextOverflow.Ellipsis,
        ) else aside?.let { Text(it, color = asideColor, style = cadranText(10.sp), maxLines = 1, softWrap = false) }
    }
}

/** What the menu is of. */
@Composable
private fun OrganizeMenu<Channel>.title(ranked: RankedList, lists: ChannelLists): String =
    if (country != null) {
        countryTitle(country.code)
    } else if (channel == null) {
        lists.playlistOf(group.key)?.name ?: ranked.titleOf(group.key)
    } else {
        val name = lists.channels[channel]?.name ?: lists.playlistOf(group.key)?.channels?.firstOrNull { it.channel == channel }?.shownName().orEmpty()
        if (isOfPlaylists) stringResource(Res.string.menu_add_channel_to, name) else name
    }

/** What tells a playlist from the others, and a quality where its mark does not say all; null for any other entry. */
@Composable
private fun OrganizeMenu<Channel>.aside(entry: MenuEntry, lists: ChannelLists): String? = when (entry) {
    is AddToPlaylist -> lists.playlistOf(entry.playlist)?.let { its -> its.aside(hasAll = its.channels.any { it.channel == channel }) }
    is SeparateVariant -> qualitiesOf(lists).let { all -> receivedNames(all).getOrNull(all.indexOfFirst { it.channel == entry.channel }) }
    else -> null
}

private fun OrganizeMenu<Channel>.qualitiesOf(lists: ChannelLists): List<Variant> = lists.channels[channel]?.variants.orEmpty()

/** That it has what is to be added already, or how many channels it has. */
@Composable
internal fun EffectivePlaylist.aside(hasAll: Boolean): String =
    if (hasAll) stringResource(Res.string.menu_in_playlist) else pluralStringResource(Res.plurals.list_group_channels, channels.size, LocalFormats.current.number(channels.size))

/** [entry] as it is to be read aloud. */
@Composable
internal fun OrganizeMenu<Channel>.spoken(entry: MenuEntry, ranked: RankedList, lists: ChannelLists): String =
    listOfNotNull(label(entry, ranked, lists), aside(entry, lists)).joinToString(", ")

/** What [entry] does, in the words of the user. */
@Composable
internal fun OrganizeMenu<Channel>.label(entry: MenuEntry, ranked: RankedList, lists: ChannelLists): String = when (entry) {
    is AddToGroup -> stringResource(Res.string.menu_add_to_group, ranked.titleOf(entry.group))
    is AddToPlaylist -> lists.playlistOf(entry.playlist)?.name.orEmpty()
    // The simple names part the mark from the name: by name, they would all be the same.
    is SeparateVariant -> qualitiesOf(lists).let { all ->
        qualityNames(all, stringResource(Res.string.live_quality_unmarked)).getOrNull(all.indexOfFirst { it.channel == entry.channel }).orEmpty()
    }
    is AlsoAt -> stringResource(Res.string.menu_also_at, entry.sources)
    is UseEngine -> engineName(entry.engine)
    MenuAction.CHOOSE_ENGINE -> stringResource(Res.string.menu_choose_engine)
    MenuAction.SEPARATE_VARIANT -> stringResource(Res.string.menu_separate_variant)
    MenuAction.REGROUP_VARIANTS -> stringResource(Res.string.menu_regroup_variants)
    MenuAction.ADD_FAVOURITE -> stringResource(Res.string.menu_add_favourite)
    MenuAction.REMOVE_FAVOURITE -> stringResource(Res.string.menu_remove_favourite)
    MenuAction.REMOVE_FROM_RECENT -> stringResource(Res.string.menu_remove_recent)
    MenuAction.REMOVE_FROM_GROUP -> stringResource(Res.string.menu_remove_from_group)
    MenuAction.RENAME, MenuAction.RENAME_GROUP -> stringResource(Res.string.menu_rename)
    MenuAction.CHANGE_LOGO -> stringResource(Res.string.menu_change_logo)
    MenuAction.MOVE -> stringResource(if (!group.playlist) Res.string.menu_move else if (channel == null) Res.string.menu_move_playlist else Res.string.menu_move_in_playlist)
    MenuAction.ADD_TO_PLAYLIST -> stringResource(Res.string.menu_add_to_playlist)
    MenuAction.REMOVE_FROM_PLAYLIST -> stringResource(Res.string.menu_remove_from_playlist)
    MenuAction.NEW_PLAYLIST -> stringResource(Res.string.menu_new_playlist)
    MenuAction.RENAME_PLAYLIST -> stringResource(Res.string.menu_rename_playlist)
    MenuAction.FIRST_NUMBER -> stringResource(Res.string.menu_first_number, lists.playlistOf(group.key)?.firstNumber ?: 1)
    MenuAction.DELETE_PLAYLIST -> stringResource(Res.string.menu_delete_playlist)
    MenuAction.DELETE_GROUP -> stringResource(Res.string.menu_delete_group, ranked.titleOf(group.key))
    MenuAction.NEW_GROUP -> stringResource(if (channel == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel)
    MenuAction.HIDDEN_ITEMS -> stringResource(Res.string.menu_hidden_items)
    MenuAction.HIDE -> stringResource(Res.string.menu_hide)
    MenuAction.HIDE_CHANNEL -> stringResource(Res.string.menu_hide_channel, title(ranked, lists))
    MenuAction.HIDE_GROUP -> stringResource(Res.string.menu_hide_group, ranked.titleOf(group.key))
    MenuAction.HIDE_COUNTRY -> stringResource(Res.string.menu_hide_country, countryTitle(if (country != null) country.code else lists.channels[channel]?.place?.country))
    MenuAction.HIDE_THEME -> stringResource(Res.string.menu_hide_theme, groupTitle(Theme(lists.channels[channel]?.place?.theme), name = null))
    MenuAction.SELECT_MANY -> stringResource(Res.string.menu_select_many)
    is BatchAction, is SelectionEntry -> selectionLabel(entry)
}

@Composable
internal fun engineName(engine: EngineChoice): String = stringResource(
    when (engine) {
        EngineChoice.AUTOMATIC -> Res.string.menu_engine_automatic
        EngineChoice.MEDIA3 -> Res.string.menu_engine_media3
        EngineChoice.LIBVLC -> Res.string.menu_engine_libvlc
    },
)

@Composable
internal fun RankedList.titleOf(key: String): String = groups.indexOfFirst { it.key == key }.let { if (it < 0) "" else fullTitle(it) }

/** What takes something out of the list. */
private val HIDING = HIDINGS + setOf(MenuAction.HIDE, MenuAction.DELETE_GROUP, MenuAction.DELETE_PLAYLIST)

private val TITLE_HEIGHT = 30.dp
private val RULE_HEIGHT = 6.dp
internal val ENTRY_HEIGHT = 27.dp
private val PADDING = 8.dp

/** Leaves room for the longest name of what has one, in every language. */
private val LONG_ASIDE = 112.dp

internal const val MENU_TAG = "organize-menu"

/** On the entry the remote is on. */
internal const val MENU_CURSOR_TAG = "organize-menu-cursor"
