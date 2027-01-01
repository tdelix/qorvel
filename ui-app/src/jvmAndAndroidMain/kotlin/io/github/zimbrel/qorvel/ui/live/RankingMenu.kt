package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_country_theme
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.list_ranked_by
import io.github.zimbrel.qorvel.resources.list_ranked_by_said
import io.github.zimbrel.qorvel.resources.settings_ranking
import io.github.zimbrel.qorvel.resources.settings_ranking_about
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val RANKINGS: Map<ListGrouping, StringResource> = linkedMapOf(
    ListGrouping.COUNTRY to Res.string.list_rank_country,
    ListGrouping.THEME to Res.string.list_rank_theme,
    ListGrouping.COUNTRY_THEME to Res.string.list_rank_country_theme,
    // As the providers sort them, in their own order.
    ListGrouping.PROVIDER to Res.string.groups_mode_provider,
)

/**
 * Tells how the channels of [held] are grouped, on one line whatever the texts, and opens the other ways. Where the whole does not fit, the name of the ranking
 * alone is there: the screen reader says it all. [isOpen] is held by what shows this, which may move it while the menu is open.
 */
@Composable
internal fun RankingLine(held: HeldChannelList, isOpen: MutableState<Boolean> = remember { mutableStateOf(false) }) {
    var opens by isOpen
    val inUse = held.state.ranking
    val accent = LocalUiAppColors.current.accent
    val name = stringResource(RANKINGS.getValue(inUse))
    val whole = stringResource(Res.string.list_ranked_by, name)
    val said = stringResource(Res.string.list_ranked_by_said, name)
    val style = text(14, accent, FontWeight.Bold)
    val measurer = rememberTextMeasurer(cacheSize = RANKINGS.size)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { opens = true }.semantics { contentDescription = said }.padding(horizontal = 16.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            val fits = measurer.measure(whole, style, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
            BasicText(if (fits) whole else name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SignImage(Sign.OPEN, accent, 18.sp)
    }
    if (opens) MenuSheet({ opens = false }) { sheet ->
        RankingPanel(inUse, sheet) { ranking ->
            opens = false
            if (ranking != held.state.ranking) {
                held.state = held.state.ranked(ranking)
                // Other groups: they are read from the first one.
                held.scroll.requestScrollToItem(0)
            }
        }
    }
}

/** The ways the channels are grouped, the one [inUse] marked. Opened by the keys, they are on it. */
@Composable
internal fun RankingPanel(inUse: ListGrouping, modifier: Modifier = Modifier, onChoose: (ListGrouping) -> Unit) {
    val first = remember { FocusRequester() }
    Column(
        modifier.keysFrom(first).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp).selectableGroup(),
    ) {
        BasicText(
            stringResource(Res.string.settings_ranking), Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp).semantics { heading() },
            style = text(17, CadranColors.Text, FontWeight.ExtraBold),
        )
        BasicText(stringResource(Res.string.settings_ranking_about), Modifier.padding(start = 20.dp, top = 2.dp, end = 20.dp, bottom = 8.dp), style = text(13, CadranColors.TextSecondary))
        for ((ranking, name) in RANKINGS) {
            ChoiceLine(stringResource(name), ranking == inUse, modifier = if (ranking == inUse) Modifier.focusRequester(first) else Modifier) { onChoose(ranking) }
        }
    }
}
