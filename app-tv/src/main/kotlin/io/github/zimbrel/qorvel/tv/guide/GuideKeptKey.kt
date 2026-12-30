package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.snapshotFlow
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The last key pressed on a line still to be read, played once that line is. One alone is kept, for [LIMIT] at most: a channel that starts
 * long after its key would surprise. It is for the line it was pressed on: the remote being elsewhere by then, it is forgotten.
 */
internal class GuideKeptKey(private val cursor: GuideCursor, private val scope: CoroutineScope) {
    private data class Line(val channel: Channel?, val group: String?)

    private var waiting: Job? = null

    /** Whether [key] is to be kept: it would do something here, were the line read. */
    fun takes(key: GuideKey): Boolean = (key == GuideKey.OK || key == GuideKey.LEFT) && cursor.channel != null && !cursor.isRead

    /** Keeps a key in the place of the one kept until then. */
    fun keep(play: () -> Unit) {
        drop()
        val line = line()
        waiting = scope.launch {
            withTimeoutOrNull(LIMIT) { snapshotFlow { line() != line || cursor.isRead }.first { it } } ?: return@launch
            if (line() == line) play()
        }
    }

    fun drop() {
        waiting?.cancel()
        waiting = null
    }

    private fun line() = Line(cursor.channel, cursor.group)

    companion object {
        val LIMIT = 2.seconds
    }
}
