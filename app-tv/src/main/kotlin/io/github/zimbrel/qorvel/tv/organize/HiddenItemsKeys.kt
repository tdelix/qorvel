package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey

/** What is [ticked] of the hidden items, to be shown again at once; [panel] is that of [OrganizeMode.Selecting], and [asks] what waits for an answer. */
data class HiddenTicks(val ticked: Set<ListItem>, val panel: MenuEntry? = null, val asks: Question? = null) {
    /** Asked of several alone. */
    enum class Question {
        /** Whether to give up what is ticked. */
        LEAVE,

        /** Whether to show it again: nothing hides it all at once afterwards. */
        SHOW,
    }
}

/** What a key leads to over the hidden items: null once they are closed, with what is to be written. */
internal class HiddenItemsStep(val mode: OrganizeMode.HiddenItems?, val gesture: OrganizeGesture<Nothing>? = null)

/**
 * The ticks among the [hidden] items, null when OK shows one again. They are over once nothing of what was ticked is hidden any more: what is
 * not written, or waits for the PIN, stays ticked.
 */
internal fun OrganizeMode.HiddenItems.ticksIn(hidden: List<ListItem>): HiddenTicks? =
    ticks?.takeIf { its -> its.ticked.isEmpty() || hidden.any { it in its.ticked } }

/** What the panel of the actions offers on what is ticked among the [hidden] items. */
internal fun HiddenTicks.entriesIn(hidden: List<ListItem>): List<SelectionEntry> {
    val count = hidden.count { it in ticked }
    return listOfNotNull(
        SelectionEntry.SHOW_AGAIN.takeIf { count > 0 },
        SelectionEntry.SELECT_ALL.takeIf { count < hidden.size },
        SelectionEntry.UNSELECT_ALL.takeIf { count > 0 },
        SelectionEntry.END_SELECTION,
    )
}

/** The entry of the panel the remote is on, null while it is closed. */
internal fun HiddenTicks.entryIn(hidden: List<ListItem>): MenuEntry? = panel?.let { on -> entriesIn(hidden).let { if (on in it) on else it.first() } }

/** The keys of the [hidden] items, over the list as over the settings: OK shows one again, or ticks it from a long one to Back. */
internal fun OrganizeMode.HiddenItems.step(hidden: List<ListItem>, key: ChannelListKey): HiddenItemsStep {
    val index = indexIn(hidden)
    val its = ticksIn(hidden)
    fun on(index: Int, ticks: HiddenTicks? = its) = HiddenItemsStep(OrganizeMode.HiddenItems(hidden.getOrNull(index), index.coerceAtLeast(0), ticks))
    if (its?.panel != null) return onPanel(hidden, its, key) { on(index, it) }
    // The question answers its keys itself; Back is to go on.
    if (its?.asks != null) return on(index, if (key == ChannelListKey.BACK) its.copy(asks = null) else its)
    val item = hidden.getOrNull(index)
    return when (key) {
        ChannelListKey.UP -> on((index - 1).coerceAtLeast(0))
        ChannelListKey.DOWN -> on((index + 1).coerceAtMost(hidden.lastIndex))
        ChannelListKey.OK -> when {
            item == null -> on(index)
            its == null -> HiddenItemsStep(on(index).mode, OrganizeGesture.Show(item))
            else -> on(index, its.copy(ticked = its.ticked.toggled(item)))
        }
        ChannelListKey.MENU -> on(index, if (item == null) null else its?.copy(panel = its.entriesIn(hidden).first()) ?: HiddenTicks(setOf(item)))
        ChannelListKey.BACK -> when {
            its == null -> HiddenItemsStep(null)
            hidden.count { it in its.ticked } >= 2 -> on(index, its.copy(asks = HiddenTicks.Question.LEAVE))
            else -> on(index, ticks = null)
        }
        else -> on(index)
    }
}

private fun onPanel(hidden: List<ListItem>, ticks: HiddenTicks, key: ChannelListKey, to: (HiddenTicks?) -> HiddenItemsStep): HiddenItemsStep {
    val entries = ticks.entriesIn(hidden)
    val entry = ticks.entryIn(hidden)
    val closed = ticks.copy(panel = null)
    fun by(step: Int) = to(ticks.copy(panel = entries[(entries.indexOf(entry) + step).coerceIn(entries.indices)]))
    return when (key) {
        ChannelListKey.UP -> by(-1)
        ChannelListKey.DOWN -> by(1)
        ChannelListKey.BACK, ChannelListKey.LEFT -> to(closed)
        ChannelListKey.OK -> when (entry) {
            SelectionEntry.SHOW_AGAIN -> ticks.shownAgain(hidden).let { if (it.items.size >= 2) to(closed.copy(asks = HiddenTicks.Question.SHOW)) else HiddenItemsStep(to(closed).mode, it) }
            SelectionEntry.SELECT_ALL -> to(closed.copy(ticked = hidden.toSet()))
            SelectionEntry.UNSELECT_ALL -> to(closed.copy(ticked = emptySet()))
            else -> to(null)
        }
        else -> to(ticks)
    }
}

private fun HiddenTicks.shownAgain(hidden: List<ListItem>) = OrganizeGesture.ShowAll(hidden.filterTo(LinkedHashSet()) { it in ticked })

/** The answer to what is asked of those ticked among the [hidden] items. */
internal fun OrganizeMode.HiddenItems.answer(hidden: List<ListItem>, isYes: Boolean): HiddenItemsStep {
    val asked = ticks?.asks ?: return HiddenItemsStep(this)
    val answered = copy(ticks = ticks.copy(asks = null))
    return when {
        !isYes -> HiddenItemsStep(answered)
        asked == HiddenTicks.Question.LEAVE -> HiddenItemsStep(copy(ticks = null))
        // Nothing is left of them once they were shown again elsewhere.
        else -> HiddenItemsStep(answered, ticks.shownAgain(hidden).takeIf { it.items.isNotEmpty() })
    }
}
