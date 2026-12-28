package io.github.zimbrel.qorvel.ui.profiles

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** A change of the device made from a child's profile, whose answer takes its time. */
@OptIn(ExperimentalComposeUiApi::class)
class PinnedChangesTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val departures = MutableStateFlow(0)
    private var asked = 0
    private val pin = PinSource({ PinAttempt.Wrong(Duration.ZERO) }, { asked++; Duration.ZERO })
    private val answer = CompletableDeferred<SettingEnd>()
    private val ends = mutableListOf<SettingEnd>()
    private lateinit var change: (write: (PinPass?) -> Deferred<SettingEnd>, onEnd: (SettingEnd) -> Unit) -> Unit
    private val loop = SceneLoop()
    private var nanos = 0L
    private val scene = lazy {
        ImageComposeScene(360, 640, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalDepartures provides departures) { UiAppTheme { change = rememberPinnedChanges(pin) } }
        }
    }

    @AfterTest
    fun stop() = scene.value.close()

    private fun frames() = repeat(10) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.value.render(nanos).close(); loop.run() }

    private fun answered(end: SettingEnd, isLeft: Boolean) {
        frames()
        change({ answer }, { ends += it })
        frames()
        if (isLeft) departures.value++
        answer.complete(end)
        frames()
    }

    @Test
    fun thePinIsAskedForWhereItLacks() {
        answered(SettingEnd.LOCKED, isLeft = false)
        assertTrue(asked > 0)
        assertEquals(emptyList(), ends)
    }

    /** Whoever is back would give the PIN for a change of the child. */
    @Test
    fun itIsNotOnceTheAppWasLeft() {
        answered(SettingEnd.LOCKED, isLeft = true)
        assertEquals(0, asked)
        assertEquals(emptyList(), ends)
    }

    @Test
    fun howItEndsIsToldToTheOneWhoAskedAlone() {
        answered(SettingEnd.DONE, isLeft = false)
        assertEquals(listOf(SettingEnd.DONE), ends)
    }
}
