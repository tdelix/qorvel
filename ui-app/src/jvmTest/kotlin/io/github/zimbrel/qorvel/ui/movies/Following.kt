package io.github.zimbrel.qorvel.ui.movies

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Runs [body] while [flow] is followed, once: its `until` waits for it to tell what is given to it, and gives that. */
internal suspend fun <T> following(flow: Flow<T>, body: suspend (until: suspend (matches: (T) -> Boolean) -> T) -> Unit) = coroutineScope {
    val told = Channel<T>(Channel.UNLIMITED)
    val reading = launch { flow.collect { told.send(it) } }
    body { matches ->
        var now = told.receive()
        while (!matches(now)) now = told.receive()
        now
    }
    reading.cancel()
}
