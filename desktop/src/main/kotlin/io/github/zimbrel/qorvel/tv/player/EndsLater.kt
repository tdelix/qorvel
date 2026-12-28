package io.github.zimbrel.qorvel.tv.player

import kotlin.time.Duration

/** An engine whose native part goes on for a moment once it was released: the process is not to end under it. */
interface EndsLater {
    /** Waits for it, for [atMost]; whether nothing of the engine runs any more. From any thread but that of the engine. */
    fun awaitEnd(atMost: Duration): Boolean
}
