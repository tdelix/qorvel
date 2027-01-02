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
import io.github.zimbrel.qorvel.tv.channels.MovedItems
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS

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
