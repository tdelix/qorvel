package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.live.LiveSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Has the channel stop while the viewer refreshes its source, or a guide of it, then play again by itself: an account may allow one
 * connection. A channel of another source plays on, and one asked for meanwhile plays at once unless it is of a source being refreshed.
 *
 * @param scope that of the main thread, where [session] lives.
 * @param closed waits until no stream is open.
 */
class AsideForRefresh(
    private val scope: CoroutineScope,
    private val session: () -> LiveSession<Channel>?,
    private val closed: suspend () -> Unit,
) {
    /** The sources being refreshed, each as many times as it is. */
    private val refreshed = MutableStateFlow(emptyList<String>())

    /** Runs [download], of these [sources] or of a guide of theirs. */
    suspend fun during(sources: Set<String>, download: suspend () -> Unit) {
        if (sources.isNotEmpty()) return download()
        try {
            val stopped = scope.async { session()?.takeIf { it.state.value.channel.sourceId in sources }?.restart() != null }.await()
            if (stopped) closed()
            download()
        } finally {
            refreshed.update { all -> sources.fold(all) { left, source -> left - source } }
        }
    }

    /** Before the address of [channel] is asked for. */
    suspend fun before(channel: Channel) {
        refreshed.first { channel.sourceId !in it }
    }
}
