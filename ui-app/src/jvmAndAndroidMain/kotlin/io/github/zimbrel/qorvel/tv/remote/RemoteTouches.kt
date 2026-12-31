package io.github.zimbrel.qorvel.tv.remote

import androidx.compose.runtime.Stable
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Each key of the remote that reaches the app, whatever it does and whichever window has it: what tells whether somebody is still
 * there. [elapsed] is the time since the device started, sleep included, never its hour.
 */
@Stable
class RemoteTouches(val elapsed: () -> Duration) {
    private val count = MutableStateFlow(0L)

    /** How many keys went down so far. */
    val presses: StateFlow<Long> = count.asStateFlow()

    private val asking = MutableStateFlow(0L)

    /** How many of them asked something of the app: those of the volume do not. */
    val demands: StateFlow<Long> = asking.asStateFlow()

    /** When the last of them went down, in [elapsed] time; when they started to be counted before any. */
    @Volatile
    var lastAt: Duration = elapsed()
        private set

    fun touch(isForTheApp: Boolean = true) {
        lastAt = elapsed()
        count.update { it + 1 }
        if (isForTheApp) asking.update { it + 1 }
    }
}
