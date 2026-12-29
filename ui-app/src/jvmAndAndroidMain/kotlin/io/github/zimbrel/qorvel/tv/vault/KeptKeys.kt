package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The keys of the vault that was just made, for it to go on a storage without its words being typed: in memory alone, from the last word that was typed back until
 * [forget], and for [LONGEST] at most. Whoever holds them forgets them as the way from the one to the other is left, and as the app is.
 *
 * @param elapsed a clock that goes on during sleep, never the device's hour.
 * @param scope that of the screen: its thread is the only one that comes here.
 */
@Stable
class KeptKeys(private val scope: CoroutineScope, private val elapsed: () -> Duration) {
    private var held: FreshKeys? by mutableStateOf(null)
    private var end = Duration.ZERO
    private var ending: Job? = null
    private var isInUse = false

    val areHere: Boolean get() = held != null

    fun keep(keys: FreshKeys?) {
        forget()
        if (keys == null) return
        held = keys
        isInUse = false
        end = elapsed() + LONGEST
        ending = scope.launch {
            // In short waits: they may stand still while the device sleeps, unlike the time.
            while (held === keys) {
                delay(LOOK_EVERY)
                forgetIfOver()
            }
        }
    }

    /** For one try, that has them to its end though their time is over meanwhile; null when they are gone. [release] follows. */
    fun use(): FreshKeys? {
        forgetIfOver()
        return held?.also { isInUse = true }
    }

    fun release() {
        isInUse = false
        forgetIfOver()
    }

    private fun forgetIfOver() {
        if (held != null && !isInUse && elapsed() >= end) forget()
    }

    fun forget() {
        held?.close()
        held = null
        ending?.cancel()
        ending = null
    }

    /** Never the keys. */
    override fun toString(): String = "KeptKeys(hidden)"

    companion object {
        val LONGEST = 10.minutes
        val LOOK_EVERY = 10.seconds
    }
}
