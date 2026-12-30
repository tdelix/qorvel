package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_quality_and_count
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.hidden_items_channel
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_gone
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.hidden_items_none
import io.github.zimbrel.qorvel.resources.hidden_items_show_action
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.profiles_delete
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.Named
import io.github.zimbrel.qorvel.ui.live.PinAsked
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/** [HiddenItemsScreen] over what [editing] carries out, and tells. From a child's profile the PIN is asked for once, as long as it is open. */
@Composable
internal fun HiddenItems(items: List<HiddenItem>, editing: ListEditing, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    val edits = editing.edits
    DisposableEffect(edits) { onDispose(edits::forgetPin) }
    PinAsked(editing, isKept = true)
    HiddenItemsScreen(
        items, onShow = { edits.make(OrganizeGesture.Show(it.item), Named(channel = it.name, isGone = it.isGone)) }, onClose, Modifier.weight(1f),
        actionOf = { stringResource(if (it.isGone) Res.string.profiles_delete else Res.string.hidden_items_show_action) },
    )
    EditTold(edits)
}

/**
 * What the profile hid, in the order it is listed: what each is, and its name. A touch on a line has [onShow] show it again, or delete one
 * that is gone from its source, of which nothing else is left; [actionOf] says which.
 */
@Composable
internal fun HiddenItemsScreen(items: List<HiddenItem>, onShow: (HiddenItem) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier, actionOf: @Composable (HiddenItem) -> String) {
    Column(modifier.fillMaxSize()) {
        Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.CenterStart) { BackLabel() }
        BasicText(
            stringResource(Res.string.hidden_items_title), style = text(22, CadranColors.Text, FontWeight.ExtraBold),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        if (items.isEmpty()) BasicText(stringResource(Res.string.hidden_items_none), style = text(15, CadranColors.TextSecondary), modifier = Modifier.padding(16.dp))
        else LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(items, key = { it.item.encode() }) { hidden ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onShow(hidden) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        BasicText(hidden.title(), style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val kind = hidden.kind()
                        BasicText(if (hidden.isGone) "$kind · ${stringResource(Res.string.hidden_items_gone)}" else kind, style = text(13, CadranColors.TextSecondary))
                    }
                    BasicText(actionOf(hidden), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold), modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun HiddenItem.kind(): String = stringResource(
    when (item) {
        is Channel -> Res.string.hidden_items_channel
        is Country -> Res.string.hidden_items_country
        is Theme -> Res.string.hidden_items_theme
        else -> Res.string.hidden_items_group
    },
)

@Composable
internal fun HiddenItem.title(): String = when (val item = item) {
    is ProviderGroup -> name.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) }
    is OrderContainer -> fullTitle(item, name)
    else -> if (qualities > 1) stringResource(Res.string.channel_quality_and_count, providerName(name.orEmpty()), LocalUiFormats.current.number(qualities)) else name.orEmpty()
}
