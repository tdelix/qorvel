package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Instant

/** The last refresh of a source, asked for at [at], gave nothing, as did the [count] - 1 before it. */
data class FailedRefresh(val at: Instant, val count: Long)

/**
 * The sources whose last refresh gave nothing, whoever asked for it, by identifier: without them, a source that is refused stays late, and
 * would be asked for again each time the app comes back or a playback ends. One instance per process, and nothing is stored: another
 * process asks once more.
 */
class SourceFailures {
    private val kept = MutableStateFlow<Map<String, FailedRefresh>>(emptyMap())

    val all: StateFlow<Map<String, FailedRefresh>> = kept.asStateFlow()

    /** @param mayPass whether another try soon may do better; the source waits for its whole interval otherwise, as after [MOST_TRIES] of them. */
    internal fun add(sourceId: String, at: Instant, mayPass: Boolean) = kept.update {
        val count = (it[sourceId]?.count ?: 0) + 1
        it + (sourceId to FailedRefresh(at, if (mayPass && count <= MOST_TRIES) count else RefreshPlan.HOPELESS))
    }

    internal fun forget(sourceId: String) = kept.update { it - sourceId }

    internal companion object {
        /** As many as its task tries again by itself before it waits for its next period. */
        const val MOST_TRIES = 5
    }
}

/** Whether the provider, or the storage of a file, was not reached, or was in trouble. All else is an answer, which asking again would not change and may get the account blocked for. */
internal fun Exception.mayPassSoon() = when (this) {
    is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout, is NetException.Resting,
    is M3uException.FileUnavailable -> true
    is NetException.HttpStatus -> code >= SERVER_ERROR
    else -> false
}

private const val SERVER_ERROR = 500
