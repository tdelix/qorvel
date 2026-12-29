package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.titles_sort
import io.github.zimbrel.qorvel.resources.titles_sort_again
import io.github.zimbrel.qorvel.resources.titles_sort_by
import io.github.zimbrel.qorvel.resources.titles_sort_way
import io.github.zimbrel.qorvel.tv.ui.text.about
import io.github.zimbrel.qorvel.tv.ui.text.label
import io.github.zimbrel.qorvel.tv.ui.text.way
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrows
import io.github.zimbrel.qorvel.ui.live.ChoiceLine
import io.github.zimbrel.qorvel.ui.live.MenuSheet
import io.github.zimbrel.qorvel.ui.live.text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Tells the sort that is [shown], and opens the others; [onChosen] once another one is kept, [onFailed] when it could not be. */
@Composable
internal fun SortButton(shown: ShownSort, sorting: TitleSorting, onChosen: (TitleSort) -> Unit, onFailed: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var isOpen by remember { mutableStateOf(false) }
    val kind = LocalTitleWords.current.kind
    val order = stringResource(shown.inUse.order.label(kind))
    val told = shown.inUse.way?.let { stringResource(Res.string.titles_sort_way, order, stringResource(it)) } ?: order
    Row(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { isOpen = true }.padding(horizontal = 10.dp, vertical = 6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        BasicText(stringResource(Res.string.titles_sort_by, told), Modifier.weight(1f, fill = false), style = text(14, LocalUiAppColors.current.accent, FontWeight.Bold))
        SignImage(Sign.OPEN, LocalUiAppColors.current.accent, 18.sp)
    }
    if (isOpen) MenuSheet({ isOpen = false }) { sheet ->
        SortPanel(shown, sheet) { sort ->
            isOpen = false
            if (sort != shown.inUse) scope.launch { if (sorting.choose(sort)) onChosen(sort) else onFailed() }
        }
    }
}

/** The orders there are, the one in use marked with the way it goes. Opened by the keys, they are on it. */
@Composable
internal fun SortPanel(shown: ShownSort, modifier: Modifier = Modifier, onChoose: (TitleSort) -> Unit) {
    val aim = LocalKeyAim.current
    val inUse = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (aim.isOn) inUse.requestFocus() }
    val kind = LocalTitleWords.current.kind
    Column(
        modifier.arrows(LocalFocusManager.current).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp).selectableGroup(),
    ) {
        BasicText(
            stringResource(Res.string.titles_sort), Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
            style = text(17, CadranColors.Text, FontWeight.ExtraBold),
        )
        for (order in shown.offered) {
            val isInUse = order == shown.inUse.order
            ChoiceLine(stringResource(order.label(kind)), isInUse, shown.about(order, kind), if (isInUse) Modifier.focusRequester(inUse) else Modifier) { onChoose(shown.inUse.choosing(order)) }
        }
    }
}

/** The way [order] goes, and for the one in use what choosing it again leads to; for one that has a single way, what is to be known of it, or null. */
@Composable
private fun ShownSort.about(order: TitleOrder, kind: TitleKind): String? {
    val next = inUse.choosing(order).way?.let { stringResource(it) } ?: return order.about(kind)?.let { stringResource(it) }
    val now = inUse.takeIf { it.order == order }?.way?.let { stringResource(it) } ?: return next
    return stringResource(Res.string.titles_sort_again, now, next)
}
