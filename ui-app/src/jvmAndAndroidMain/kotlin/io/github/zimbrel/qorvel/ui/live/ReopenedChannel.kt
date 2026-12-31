package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.ui.lineOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the channel last watched again where no screen does, as long as it [isAwaited]: at once from the list there is, be it about to be made
 * again. [onHidden] is called where the list lacks it, or no longer has it once it is made again, or where there is none to tell after [LIST_WAIT].
 */
suspend fun LiveHolder<*>.reopenWhereListed(lists: Flow<EffectiveList?>, isAwaited: () -> Boolean, onHidden: () -> Unit) {
    val channel = last ?: return
    fun EffectiveList.has() = lineOf(channel) != null
    val list = withTimeoutOrNull(LIST_WAIT) { lists.filterNotNull().first { it.has() || it.isCurrent } }
    if (!isAwaited() || session != null || last != channel) return
    if (list == null || !list.has()) return onHidden()
    reopen()
    if (list.isCurrent) return
    val isListed = lists.filterNotNull().first { it.isCurrent }.has()
    if (!isListed && isAwaited() && last == channel) onHidden()
}

private val LIST_WAIT = 3.seconds
