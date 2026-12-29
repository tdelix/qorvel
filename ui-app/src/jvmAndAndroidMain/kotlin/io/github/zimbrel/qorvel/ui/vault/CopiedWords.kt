package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.ui.SecretClipboard
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the app put in the [clipboard], taken out of it after [LONGEST], or once [forget] is asked for: only if it is still there, as anything else is the user's.
 * From behind another app nothing tells whether it is, and it is looked at once the app is back.
 * Nothing takes it out once the process is gone: on a computer, the copy stays there when the window is closed within [LONGEST].
 *
 * @param scope outlives the screens; its thread is the only one that comes here.
 * @param elapsed as [io.github.zimbrel.qorvel.tv.vault.KeptKeys] has it.
 */
internal class CopiedWords(private val scope: CoroutineScope, private val clipboard: SecretClipboard, private val inFront: Flow<Boolean>, private val elapsed: () -> Duration) {
    private var clearing: Job? = null

    /** Goes on to its end though whoever asks for it is gone: what is put there is always taken out. [onEnd] gets false when the system refuses it. */
    fun copy(text: String, onEnd: (isDone: Boolean) -> Unit) {
        scope.launch {
            val isDone = clipboard.put(text)
            if (isDone) {
                val end = elapsed() + LONGEST
                clearing?.cancel()
                clearing = scope.launch {
                    // In short waits: they may stand still while the device sleeps, unlike the time.
                    while (elapsed() < end) delay(LOOK_EVERY)
                    clear()
                }
            }
            onEnd(isDone)
        }
    }

    fun forget() {
        if (clearing?.isActive != true) return
        clearing?.cancel()
        clearing = scope.launch { clear() }
    }

    private suspend fun clear() {
        // Empty, it says as little as from behind another app: it is not asked for ever.
        repeat(TRIES) {
            when (clipboard.isOurs()) {
                true -> return clipboard.clear()
                false -> return
                null -> {
                    delay(LOOK_EVERY)
                    inFront.first { it }
                }
            }
        }
    }

    companion object {
        val LONGEST = 2.minutes
        val LOOK_EVERY = 5.seconds
        private const val TRIES = 12
    }
}
