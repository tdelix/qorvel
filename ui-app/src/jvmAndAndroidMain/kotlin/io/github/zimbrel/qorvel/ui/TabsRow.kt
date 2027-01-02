package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text

/**
 * Side by side in a line that goes along, [all] of which one is [chosen]: it opens on that one, after the [before] ones ahead of it. [said] is what
 * the screen reader says of one in place of its [name]. [takesKeys] is asked as the chosen one shows: whether the keys go to it.
 */
@Composable
internal fun <T : Any> TabsRow(all: List<T>, chosen: T?, key: (T) -> Any, onChoose: (T) -> Unit, before: Int = 0, said: ((T) -> String)? = null, takesKeys: () -> Boolean = { false }, name: @Composable (T) -> String) {
    val at = all.indexOf(chosen).coerceAtLeast(0)
    val row = rememberLazyListState((at - before).coerceAtLeast(0))
    LaunchedEffect(at) { if (row.layoutInfo.visibleItemsInfo.none { it.index == at }) row.animateScrollToItem(at) }
    val accent = LocalUiAppColors.current.accent
    val shape = RoundedCornerShape(10.dp)
    LazyRow(
        Modifier.fillMaxWidth().background(LocalUiAppColors.current.background).selectableGroup(), row,
        PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(all, key = key) { one ->
            val isChosen = one == chosen
            val face = if (isChosen) Modifier.background(CadranColors.SurfaceActive, shape).border(1.dp, accent, shape) else Modifier.border(1.dp, CadranColors.HairlineStrong, shape)
            val words = said?.invoke(one)?.let { Modifier.semantics { contentDescription = it } } ?: Modifier
            val keys = remember { FocusRequester() }
            if (isChosen) LaunchedEffect(Unit) { if (takesKeys()) keys.requestFocus() }
            Box(Modifier.heightIn(min = 48.dp).then(face).focusRequester(keys).selectable(isChosen, role = Role.Tab) { onChoose(one) }.then(words).padding(horizontal = 14.dp), Alignment.Center) {
                BasicText(name(one), style = text(14, if (isChosen) accent else CadranColors.Text, FontWeight.Bold))
            }
        }
    }
}
