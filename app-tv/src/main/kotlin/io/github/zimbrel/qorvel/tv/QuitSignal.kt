package io.github.zimbrel.qorvel.tv

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the viewer chose to quit, in the activity that was asked to: another activity of the app is not told. */
class QuitSignal {
    private val asked = MutableStateFlow(false)
    val isAsked: StateFlow<Boolean> = asked

    fun ask() {
        asked.value = true
    }
}

/** None by default: a default would be one for the whole process, and a quit asked in one screen tree would stop what plays in the next. */
val LocalQuitSignal = staticCompositionLocalOf<QuitSignal?> { null }

/**
 * Runs [whileInFront] for as long as the activity is in front and the viewer did not choose to quit, and [whenBehind] once it is not or did, the first
 * cancelled before the second runs: the engine stopped under a player that still runs would be opened again by it.
 */
internal suspend fun playsInFront(
    inFront: Flow<Boolean>,
    quit: QuitSignal,
    whenBehind: () -> Unit,
    whileInFront: suspend CoroutineScope.() -> Unit,
) {
    combine(inFront, quit.isAsked) { isFront, isAsked -> isFront && !isAsked }.distinctUntilChanged().collectLatest { isFront ->
        if (isFront) coroutineScope { whileInFront() } else whenBehind()
    }
}

/** The signal of the activity, or the one of this composition where no activity gave one. */
@androidx.compose.runtime.Composable
fun currentQuitSignal(): QuitSignal = LocalQuitSignal.current ?: androidx.compose.runtime.remember { QuitSignal() }
