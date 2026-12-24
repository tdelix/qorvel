package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.delay

/**
 * What quitting does to the process. Android keeps it after the last screen is gone, which leaves open a connection to a provider that nobody
 * could tell closed (see [StreamGate.holdUnknown]): only when there is one, the process ends too.
 *
 * The screens stop their players as the viewer chooses to quit ([QuitSignal]), not when the system tells the activity it stopped, which it does
 * when it likes. Their engines are then given their time to stop: [guardMs] is waited for, or less when every connection closed by then. Whether one stays open is known
 * only after that. The process ends once the writes are done, and only if the app is not in front again by then: whoever opened it again is not
 * to see it die.
 */
internal class QuitProcess(
    private val gate: StreamGate,
    private val isInFront: () -> Boolean = { false },
    private val guardMs: Long = GUARD_MS,
    private val end: () -> Unit,
) {
    private var isAsked = false

    suspend fun afterQuit(writesDone: suspend () -> Unit) {
        if (isAsked) return
        isAsked = true
        var waited = 0L
        while (gate.hasOpen && !gate.hasUnknown && waited < guardMs) {
            delay(STEP_MS)
            waited += STEP_MS
        }
        if (!gate.hasUnknown) return
        // A write started just before quitting may not have reached the database yet.
        delay(WRITES_PAUSE_MS)
        writesDone()
        if (!isInFront()) end()
    }
}

/** The five seconds an engine is given to stop, and a little more. */
internal const val GUARD_MS = 7_000L

private const val STEP_MS = 100L
private const val WRITES_PAUSE_MS = 300L
