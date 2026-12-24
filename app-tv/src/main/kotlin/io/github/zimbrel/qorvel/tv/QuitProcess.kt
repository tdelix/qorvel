package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate

/**
 * What quitting does to the process. Android keeps it after the last screen is gone, which leaves open a connection to a provider that nobody
 * could tell closed (see [StreamGate.holdUnknown]): only when there is one, the process ends too, once [writesDone] returned.
 */
internal class QuitProcess(
    private val gate: StreamGate,
    @Suppress("UnusedPrivateProperty") private val isInFront: () -> Boolean = { false },
    @Suppress("UnusedPrivateProperty") private val guardMs: Long = GUARD_MS,
    private val end: () -> Unit,
) {
    private var isAsked = false

    suspend fun afterQuit(writesDone: suspend () -> Unit) {
        if (isAsked || !gate.hasUnknown) return
        isAsked = true
        writesDone()
        end()
    }
}

/** A little more than the engine is given to stop. */
internal const val GUARD_MS = 6_000L
