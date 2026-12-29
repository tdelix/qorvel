package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.movies.MovieSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Has the channel, or the movie, stop while the viewer refreshes its source, or a guide of it, then play again by itself: an account may
 * allow one connection. A channel of another source plays on, and one asked for meanwhile plays at once unless it is of a source being refreshed.
 *
 * @param scope that of the main thread, where [session] lives.
 * @param lastStream the last stream asked for so far, each having a greater number than those before.
 * @param closed waits until no stream up to this one is open.
 * @param movie the one that plays, if any.
 */
class AsideForRefresh(
    private val scope: CoroutineScope,
    private val session: () -> LiveSession<Channel>?,
    private val lastStream: () -> Long,
    private val closed: suspend (upTo: Long) -> Unit,
    private val movie: () -> MovieSession? = { null },
) {
    /** The sources being refreshed, each as many times as it is. */
    private val refreshed = MutableStateFlow(emptyList<String>())

    /** The source of what was last asked for, and, of each one before, the last stream asked for as another took its place. On the main thread. */
    private var latest: String? = null
    private val left = HashMap<String, Long>()

    /** Whether the source [id], or a guide of it, is being refreshed: a channel of it asked for now would wait. */
    fun isRefreshing(id: String): Boolean = id in refreshed.value

    /** Runs [download], of these [sources] or of a guide of theirs. */
    suspend fun during(sources: Set<String>, download: suspend () -> Unit) {
        refreshed.update { it + sources }
        try {
            val last = scope.async {
                val channel = session()?.takeIf { it.state.value.played.sourceId in sources }?.restart()
                val film = movie()?.takeIf { it.movie.sourceId in sources }?.restart()
                // Its stream may still be closing, even with one of another source open since, which is not to be waited for.
                if (channel != null || film != null || latest in sources) lastStream() else sources.mapNotNull { left[it] }.maxOrNull()
            }.await()
            if (last != null) closed(last)
            download()
        } finally {
            refreshed.update { all -> sources.fold(all) { left, source -> left - source } }
        }
    }

    /** Before the address of [channel], or of a movie of its source, is asked for. */
    suspend fun before(channel: Channel) {
        latest?.takeIf { it != channel.sourceId }?.let { left[it] = lastStream() }
        latest = channel.sourceId
        refreshed.first { channel.sourceId !in it }
    }
}
