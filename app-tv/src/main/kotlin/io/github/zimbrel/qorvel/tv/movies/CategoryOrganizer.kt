package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.channels.MovedItems
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.end
import io.github.zimbrel.qorvel.tv.organize.unlocked
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS

/** Changes how a profile arranges the categories of one catalogue, each known by its key: on the device alone, as for the groups of channels. */
interface CategoryOrganizer {
    /** Whether the profile hid some of those that are there. */
    suspend fun hidesSome(): Boolean

    /** Hides those with the keys of [names], at once, each with the name its provider gives it. */
    suspend fun hide(names: Map<String, String>): GestureEnd

    /** Shows those with these [keys] again, at once. */
    suspend fun show(keys: Set<String>): GestureEnd

    /** Puts [key] between [after] and [before], as they show, null at the ends. */
    suspend fun move(key: String, after: String?, before: String?): GestureEnd
}

/** That of the categories of [kind] of [sourceId], [all] of them, for profile [profileId]. */
internal fun categoryOrganizer(graph: AppGraph, profileId: String, kind: TitleKind, sourceId: String, all: suspend () -> List<ReadCategory>): CategoryOrganizer = object : CategoryOrganizer {
    private fun category(key: String) = TitleCategory(kind, sourceId, key)

    private suspend fun arrangement() = graph.categoryArrangement(profileId, kind, sourceId)

    override suspend fun hidesSome() = graph.readingTitles("categories", false) { arrangement().hidden.let { hidden -> hidden.isNotEmpty() && all().any { it.key in hidden } } }

    override suspend fun hide(names: Map<String, String>) = graph.arrange(profileId) { hide(names.mapKeys { category(it.key) }).end() }

    override suspend fun show(keys: Set<String>) = graph.arrange(profileId) { show(keys.map(::category)).unlocked() }

    override suspend fun move(key: String, after: String?, before: String?) = graph.arrange(profileId) {
        // Next to one that is gone meanwhile, there is no place to take.
        arrangement().placesBetween(all(), key, after, before)
            ?.let { places -> place(OrderContainer.TitleCategories(kind), places.mapKeys { category(it.key) }).end() } ?: GestureEnd.Failed
    }
}

/** [category] on its way among [all] those that move, [to] where it would go. */
internal class CategoryMove(val category: MovieCategory, private val all: List<MovieCategory>, val to: Int) {
    private val from = all.indexOf(category)

    val count: Int get() = all.size

    val hasMoved: Boolean get() = to != from

    /** The categories as they show meanwhile. */
    val arranged: List<MovieCategory> = MovedItems(all, from, to)

    val after: MovieCategory? get() = arranged.getOrNull(to - 1)
    val before: MovieCategory? get() = arranged.getOrNull(to + 1)

    fun by(step: Int) = CategoryMove(category, all, (to + step).coerceIn(all.indices))
}

/** The categories that can be hidden and moved: neither the lines of the profile, which come first, nor that of the titles of no category, which comes last. */
internal val MovieCategory.isArranged: Boolean get() = key != null && isOfProvider

/** A category that the arrows move, until OK leaves it there or Back gives its place back. */
@Stable
internal class CategoryMover {
    var move by mutableStateOf<CategoryMove?>(null)
        private set

    /** OK went down since it started: it ends as it is let go, so that its release is not for the line under it. */
    private var isOkDown = false

    fun start(category: MovieCategory, among: List<MovieCategory>) {
        val all = among.filter { it.isArranged }
        isOkDown = false
        move = CategoryMove(category, all, all.indexOf(category)).takeIf { category in all }
    }

    /** False when there was none to give up. */
    fun cancel(): Boolean = (move != null).also { move = null }

    /** Leaves the category where it is; [end] as in [onKey]. */
    fun leave(end: (CategoryMove) -> Unit) {
        val its = move ?: return
        isOkDown = false
        move = null
        end(its)
    }

    /** [categories] as they show, with the one that moves where it is now. */
    fun arranged(categories: List<MovieCategory>): List<MovieCategory> = move?.let { its -> its.arranged + categories.filterNot { it.isArranged } } ?: categories

    /** True for a key while a category moves: they are all for it, but Back. [end] has the move that OK ends. */
    fun onKey(event: KeyEvent, end: (CategoryMove) -> Unit): Boolean {
        val its = move ?: return false
        // Its press ends elsewhere, by the system since Android 16.
        if (event.key == Key.Back) return false
        val isDown = event.type == KeyEventType.KeyDown
        when (event.key) {
            Key.DirectionUp -> if (isDown) move = its.by(-1)
            Key.DirectionDown -> if (isDown) move = its.by(1)
            in OK_KEYS -> if (isDown) {
                if (event.nativeKeyEvent.repeatCount == 0) isOkDown = true
            } else if (event.type == KeyEventType.KeyUp && isOkDown) {
                isOkDown = false
                if (!event.nativeKeyEvent.isCanceled) {
                    move = null
                    end(its)
                }
            }
        }
        return true
    }
}
