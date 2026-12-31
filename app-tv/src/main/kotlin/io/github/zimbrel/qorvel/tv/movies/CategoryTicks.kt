package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.selection_categories_ticked
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_entered
import io.github.zimbrel.qorvel.resources.selection_hide
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.resources.selection_tick_all_items
import io.github.zimbrel.qorvel.resources.selection_untick_all
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.channels.Tick
import io.github.zimbrel.qorvel.tv.organize.LeaveSelectionDialog
import io.github.zimbrel.qorvel.tv.organize.SelectionBar
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The categories to be hidden at once, as the groups of the list are: OK ticks the one the remote is on, a long OK opens what can be done to
 * those ticked, and Back ends it, after a question from two of them on.
 */
@Stable
internal class CategoryTicks {
    /** Their keys, null while OK opens the categories. One that leaves the column stays ticked: it counts again once it is back. */
    private var ticked by mutableStateOf<Set<String>?>(null)

    /** Until the first tick. */
    var isNew by mutableStateOf(false)
        private set

    /** Whether Back asks to give them up. */
    var isLeaving by mutableStateOf(false)
        private set

    val isOn: Boolean get() = ticked != null

    fun start(category: MovieCategory) {
        resume(setOfNotNull(category.key))
        isNew = true
    }

    /** With what was ticked before. */
    fun resume(keys: Set<String>) {
        ticked = keys
        isNew = false
        isLeaving = false
    }

    fun end() {
        ticked = null
        isLeaving = false
    }

    fun stay() {
        isLeaving = false
    }

    /** Ticks [category], or unticks it: a line that is none of the provider cannot be hidden. */
    fun toggle(category: MovieCategory) {
        val key = category.key?.takeIf { category.isArranged } ?: return
        ticked = ticked?.let { if (key in it) it - key else it + key }
        isNew = false
    }

    fun tickOf(category: MovieCategory): Tick? = ticked?.takeIf { category.isArranged }?.let { if (category.key in it) Tick.ALL else Tick.NONE }

    /** Those of [categories] that are ticked. */
    fun among(categories: List<MovieCategory>): List<MovieCategory> = ticked?.let { its -> categories.filter { it.isArranged && it.key in its } }.orEmpty()

    /** False when there is none to end. */
    fun onBack(categories: List<MovieCategory>): Boolean {
        if (!isOn) return false
        if (among(categories).size >= 2) isLeaving = true else end()
        return true
    }

    /** What a long OK opens on [categories]: to [hide] those ticked, the ticks, then the way out, always last. */
    fun menu(categories: List<MovieCategory>, hide: (List<MovieCategory>) -> Unit): TitlesMenu {
        val all = categories.filter { it.isArranged }
        val those = among(all)
        return TitlesMenu(
            Said { ticksTold(those.size) },
            listOfNotNull(
                TitlesMenuLine(Said(Res.string.selection_hide), isHiding = true) { hide(those) }.takeIf { those.isNotEmpty() },
                TitlesMenuLine(Said(Res.string.selection_tick_all_items), isHiding = false) { resume(all.mapNotNullTo(HashSet()) { it.key }) }.takeIf { those.size < all.size },
                TitlesMenuLine(Said(Res.string.selection_untick_all), isHiding = false) { resume(emptySet()) }.takeIf { those.isNotEmpty() },
                TitlesMenuLine(Said(Res.string.selection_end), isHiding = false, onChosen = ::end),
            ),
            TitlesMenuSide.BESIDE_THE_BAND,
        )
    }

    /** How many of [categories] are ticked, above the keys and never over their column, and the question before giving them up. */
    @Composable
    fun Content(categories: List<MovieCategory>) {
        if (!isOn) return
        val count = among(categories).size
        WithBoundedText {
            Box(Modifier.fillMaxSize()) {
                SelectionBar(ticksTold(count), if (count > 0) stringResource(Res.string.selection_hide) else null, Modifier.align(Alignment.BottomStart).padding(start = ScreenBand.WIDTH + MENU_GAP, end = 28.dp, bottom = 40.dp))
            }
        }
        if (isNew) {
            val told = stringResource(Res.string.selection_entered)
            Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = told })
        }
        if (isLeaving) LeaveSelectionDialog(count, onLeave = ::end, onStay = ::stay)
    }
}

@Composable
private fun ticksTold(count: Int): String =
    if (count == 0) stringResource(Res.string.selection_none) else pluralStringResource(Res.plurals.selection_categories_ticked, count, LocalFormats.current.number(count))
