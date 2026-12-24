package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.delay

/**
 * What quitting does to the process. Android keeps it after the last screen is gone, which leaves open a connection to a provider that nobody
 * could tell closed (see [StreamGate.holdUnknown]): only when there is one, the process ends too.
 *
 * The screen is left at once, and its engine is given its time to stop: [guardMs] is waited for, or less when every connection closed by then.
 * Whether one stays open is known only after that. The process ends once [afterQuit]'s writes are done, and only if the app is not in front
 * again by then: whoever opened it again is not to see it die.
 */
internal class QuitProcess(
    private val gate: StreamGate,
    private val isInFront: () -> Boolean = { false },
    @Suppress("UnusedPrivateProperty") private val stopPlayers: suspend () -> Unit = {},
    private val guardMs: Long = GUARD_MS,
    private val end: () -> Unit,
) {
    private var isAsked = false

    suspend fun afterQuit(writesDone: suspend () -> Unit) {
        if (isAsked) return
        var waited = 0L
        while (gate.hasOpen && !gate.hasUnknown && waited < guardMs) {
            delay(STEP_MS)
            waited += STEP_MS
        }
        if (!gate.hasUnknown) return
        isAsked = true
        writesDone()
        if (!isInFront()) end()
    }
}

/** A little more than the engine is given to stop. */
internal const val GUARD_MS = 6_000L

private const val STEP_MS = 100L
