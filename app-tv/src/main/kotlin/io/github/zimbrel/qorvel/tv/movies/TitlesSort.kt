package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.resources.titles_sort
import io.github.zimbrel.qorvel.resources.titles_sort_by
import io.github.zimbrel.qorvel.resources.titles_sort_way
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.text.about
import io.github.zimbrel.qorvel.tv.ui.text.label
import io.github.zimbrel.qorvel.tv.ui.text.way
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.stringResource

/** How the titles of a category are sorted, and what sorts them by another order: from the button above them, or from the menu of one of them. */
internal class TitlesSorter(private val source: TitlesSource, private val place: MoviesPlace, private val menus: TitlesMenus, private val kind: TitleKind) {

    /** That of the titles that show, null where they are not to be sorted: there are none, or they are those of the profile. */
    val shown: ShownSort? get() {
        val titles = place.shown?.takeIf { it.of.isOfProvider && it.movies.isNotEmpty() } ?: return null
        val now = place.sort?.takeIf { source.sorting != null } ?: return null
        // They stay as they were read while the remote is among them.
        return titles.sort?.let { now.copy(inUse = it) } ?: now
    }

    fun openMenu(side: TitlesMenuSide = TitlesMenuSide.AT_THE_END) {
        val now = shown ?: return
        val lines = now.offered.map { order ->
            TitlesMenuLine(Said(order.label(kind)), isHiding = false, aside = now.aside(order), isAsideLong = order.about(kind) != null) { choose(now.inUse.choosing(order), now.inUse) }
        }
        menus.open(TitlesMenu(Said(Res.string.titles_sort), lines, side, first = now.offered.indexOf(now.inUse.order)))
    }

    /** What opens the orders from the menu of a title: from far down, the button is a long way up. */
    fun line(side: TitlesMenuSide): TitlesMenuLine? = shown?.let { now -> TitlesMenuLine(now.inUse.told(), isHiding = false) { openMenu(side) } }

    private fun choose(sort: TitleSort, inUse: TitleSort) {
        val sorting = source.sorting ?: return
        if (sort == inUse) return
        menus.write(sort.told()) {
            if (!sorting.choose(sort)) return@write TitlesChange(Said(Res.string.organize_failed))
            place.sortBy(sort)
            TitlesChange(failure = null)
        }
    }

    /** The way an order goes, or would go, or what is to be known of it. */
    private fun ShownSort.aside(order: TitleOrder): Said? {
        val isInUse = order == inUse.order
        val way = (if (isInUse) inUse else inUse.choosing(order)).way ?: order.about(kind)
        return when {
            !isInUse -> way?.let { Said(it) }
            way == null -> Said(Res.string.profiles_current)
            else -> Said { stringResource(Res.string.titles_sort_way, stringResource(Res.string.profiles_current), stringResource(way)) }
        }
    }

    fun TitleSort.told(): Said = Said { stringResource(Res.string.titles_sort_by, named()) }

    @Composable
    private fun TitleSort.named(): String {
        val name = stringResource(order.label(kind))
        return way?.let { stringResource(Res.string.titles_sort_way, name, stringResource(it)) } ?: name
    }
}

/** Above the titles, says how they are sorted; OK opens the orders. The remote goes there by the arrow up from the first row, and [onDown] back to them, however it came. */
@Composable
internal fun SortButton(sorter: TitlesSorter, shown: ShownSort, level: RenderLevel, focus: FocusRequester, onDown: () -> Unit, modifier: Modifier = Modifier) = WithBoundedText {
    val colors = cadranFocusColors()
    val stepBack = LocalStepBack.current
    var isFocused by remember { mutableStateOf(false) }
    val told = with(sorter) { shown.inUse.told() }.said()
    Box(
        modifier.testTag(MOVIES_SORT_TAG).focusRequester(focus)
            .onKeyEvent { event ->
                if (stepBack?.onKey(event, isAtTheStart = true) == true) return@onKeyEvent true
                if (event.key !in ARROW_KEYS) return@onKeyEvent false
                if (event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown) onDown()
                true
            }
            .onFocusChanged { isFocused = it.isFocused }
            // In touch mode too, as the titles.
            .focusProperties { canFocus = true }
            .clickable(interactionSource = null, indication = null, role = Role.Button) { sorter.openMenu() }
            .background(if (isFocused) colors.focusedContainer else colors.container, RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax))
            .heightIn(min = 28.dp).widthIn(max = 330.dp).padding(horizontal = 12.dp, vertical = 5.dp),
        Alignment.Center,
    ) {
        Text(
            told, color = if (isFocused) colors.focusedContent else colors.content, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = cadranText(13.sp).copy(lineHeight = 1.25.em, fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Normal),
        )
    }
}

private val ARROW_KEYS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

internal const val MOVIES_SORT_TAG = "movies-sort"
