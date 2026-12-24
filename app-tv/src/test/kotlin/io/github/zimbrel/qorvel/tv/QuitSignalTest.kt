package io.github.zimbrel.qorvel.tv

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Quitting goes through the screens: what plays is cancelled first, then the engine stops, so nothing starts the stream again. */
class QuitSignalTest {
    private val events = mutableListOf<String>()

    private fun kotlinx.coroutines.test.TestScope.plays(front: MutableStateFlow<Boolean>, quit: QuitSignal) = backgroundScope.launch {
        playsInFront(front, quit, whenBehind = { events += "engine stops" }) {
            events += "plays"
            try {
                awaitCancellation()
            } finally {
                events += "play cancelled"
            }
        }
    }

    @Test
    fun theViewerQuittingCancelsWhatPlaysBeforeTheEngineStops() = runTest {
        val quit = QuitSignal()
        plays(MutableStateFlow(true), quit)
        runCurrent()
        quit.ask()
        runCurrent()
        assertEquals(listOf("plays", "play cancelled", "engine stops"), events)
    }

    @Test
    fun anActivityThatWasNotAskedToQuitGoesOnPlaying() = runTest {
        plays(MutableStateFlow(true), QuitSignal())
        runCurrent()
        QuitSignal().ask()
        runCurrent()
        assertEquals(listOf("plays"), events)
    }

    @Test
    fun goingBehindStopsTheEngineAfterWhatPlaysWasCancelled() = runTest {
        val front = MutableStateFlow(true)
        plays(front, QuitSignal())
        runCurrent()
        front.value = false
        runCurrent()
        assertEquals(listOf("plays", "play cancelled", "engine stops"), events)
    }
}
