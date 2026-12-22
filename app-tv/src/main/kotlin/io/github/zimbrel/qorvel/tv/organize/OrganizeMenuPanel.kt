package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_group
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.menu_choose_engine
import io.github.zimbrel.qorvel.resources.menu_delete_group
import io.github.zimbrel.qorvel.resources.menu_engine_automatic
import io.github.zimbrel.qorvel.resources.menu_engine_libvlc
import io.github.zimbrel.qorvel.resources.menu_engine_media3
import io.github.zimbrel.qorvel.resources.menu_hidden_items
import io.github.zimbrel.qorvel.resources.menu_hide_channel
import io.github.zimbrel.qorvel.resources.menu_hide_country
import io.github.zimbrel.qorvel.resources.menu_hide_group
import io.github.zimbrel.qorvel.resources.menu_hide_theme
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_regroup_variants
import io.github.zimbrel.qorvel.resources.menu_remove_from_group
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.menu_separate_variant
import io.github.zimbrel.qorvel.resources.menu_select_many
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.channels.windowOf
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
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
    Entry(menu.label(entry, ranked, lists), entry == menu.selected, entry in HIDING, level, line)
}

/**
 * What goes over the list: a [title], then [count] lines of [lineHeight], those around the [selected] one when they do not all fit.
 * The heights are those of texts of the usual size, times [heightScale].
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
    line: @Composable (index: Int, Modifier) -> Unit,
) = BoxWithConstraints(modifier) {
    val height = lineHeight * heightScale
    val titleHeight = TITLE_HEIGHT * heightScale
    val shown = ((maxHeight - titleHeight - RULE_HEIGHT - PADDING * 2) / height).toInt().coerceAtLeast(1)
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
        for (index in windowOf(count, selected, shown)) line(index, Modifier.height(height))
    }
}

/** A line of a menu: [label], under the remote when [isSelected], in the colour of what takes something out of the list when [isHiding]. */
@Composable
internal fun Entry(label: String, isSelected: Boolean, isHiding: Boolean, level: RenderLevel, modifier: Modifier) {
    val colors = cadranFocusColors()
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    Box(
        modifier
            .fillMaxWidth()
            .then(if (isSelected) Modifier.testTag(MENU_CURSOR_TAG).background(colors.focusedContainer, corner) else Modifier)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            color = when {
                isSelected -> colors.focusedContent
                isHiding -> MaterialTheme.colorScheme.error
                else -> CadranColors.Text
            },
            style = cadranText(12.5.sp).copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** What the menu is of. */
@Composable
private fun OrganizeMenu<Channel>.title(ranked: RankedList, lists: ChannelLists): String =
    if (channel == null) ranked.titleOf(group.key) else lists.channels[channel]?.name.orEmpty()

/** What [entry] does, in the words of the user. */
@Composable
internal fun OrganizeMenu<Channel>.label(entry: MenuEntry, ranked: RankedList, lists: ChannelLists): String = when (entry) {
    is AddToGroup -> stringResource(Res.string.menu_add_to_group, ranked.titleOf(entry.group))
    is SeparateVariant -> lists.channels[channel]?.variants?.firstOrNull { it.channel == entry.channel }?.name.orEmpty()
    is UseEngine -> engineName(entry.engine)
    MenuAction.CHOOSE_ENGINE -> stringResource(Res.string.menu_choose_engine)
    MenuAction.SEPARATE_VARIANT -> stringResource(Res.string.menu_separate_variant)
    MenuAction.REGROUP_VARIANTS -> stringResource(Res.string.menu_regroup_variants)
    MenuAction.ADD_FAVOURITE -> stringResource(Res.string.menu_add_favourite)
    MenuAction.REMOVE_FAVOURITE -> stringResource(Res.string.menu_remove_favourite)
    MenuAction.REMOVE_FROM_GROUP -> stringResource(Res.string.menu_remove_from_group)
    MenuAction.RENAME, MenuAction.RENAME_GROUP -> stringResource(Res.string.menu_rename)
    MenuAction.CHANGE_LOGO -> stringResource(Res.string.menu_change_logo)
    MenuAction.MOVE -> stringResource(Res.string.menu_move)
    MenuAction.DELETE_GROUP -> stringResource(Res.string.menu_delete_group, ranked.titleOf(group.key))
    MenuAction.NEW_GROUP -> stringResource(if (channel == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel)
    MenuAction.HIDDEN_ITEMS -> stringResource(Res.string.menu_hidden_items)
    MenuAction.HIDE_CHANNEL -> stringResource(Res.string.menu_hide_channel, title(ranked, lists))
    MenuAction.HIDE_GROUP -> stringResource(Res.string.menu_hide_group, ranked.titleOf(group.key))
    MenuAction.HIDE_COUNTRY -> stringResource(Res.string.menu_hide_country, groupTitle(Country(lists.channels[channel]?.place?.country), name = null))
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
private val HIDING = setOf(MenuAction.HIDE_CHANNEL, MenuAction.HIDE_GROUP, MenuAction.HIDE_COUNTRY, MenuAction.HIDE_THEME, MenuAction.DELETE_GROUP)

private val TITLE_HEIGHT = 30.dp
private val RULE_HEIGHT = 6.dp
internal val ENTRY_HEIGHT = 27.dp
private val PADDING = 8.dp

internal const val MENU_TAG = "organize-menu"

/** On the entry the remote is on. */
internal const val MENU_CURSOR_TAG = "organize-menu-cursor"
