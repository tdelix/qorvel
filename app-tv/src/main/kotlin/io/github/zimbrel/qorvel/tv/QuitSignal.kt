package io.github.zimbrel.qorvel.tv

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the viewer chose to quit, in the activity that was asked to: another activity of the app is not told. */
class QuitSignal {
    private val asked = MutableStateFlow(false)
    val isAsked: StateFlow<Boolean> = asked

    fun ask() {
        asked.value = true
    }
}

val LocalQuitSignal = staticCompositionLocalOf { QuitSignal() }

/**
 * Runs [whileInFront] for as long as the activity is in front, and [whenBehind] once it is not, the first cancelled before the second runs.
 */
internal suspend fun playsInFront(
    inFront: Flow<Boolean>,
    quit: QuitSignal,
    whenBehind: () -> Unit,
    whileInFront: suspend CoroutineScope.() -> Unit,
) {
    inFront.distinctUntilChanged().collectLatest { isFront ->
        if (isFront) coroutineScope { whileInFront() } else whenBehind()
    }
}
