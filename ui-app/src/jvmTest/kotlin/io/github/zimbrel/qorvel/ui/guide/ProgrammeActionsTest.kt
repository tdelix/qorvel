package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.rules.TestRule

/** The buttons of the sheet of a programme that starts under the finger: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class ProgrammeActionsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val sample = SampleGuide()

    /** The first channel keeps its programmes. */
    private val airing = Airing(sample.channel(0), ListedProgramme(sample.now + 1.minutes, sample.now + 1.hours, "Marées hautes"))
    private var now by mutableStateOf(sample.now)
    private val done = mutableListOf<String>()
    private val loop = SceneLoop()
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(700, 60, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                Row { ProgrammeActions(airing, sample.list.channels[airing.channel], rememberProgrammeReminders(ReminderSource.NONE), now, { done += "watch" }, { _, _ -> done += "replay" }) }
            }
        }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    /** The whole row, a finger at a time. */
    private fun touchAll(): Set<String> {
        done.clear()
        for (x in 10..690 step 20) {
            listOf(PointerEventType.Press, PointerEventType.Release).forEach { scene.sendPointerEvent(it, Offset(x.toFloat(), 24f), timeMillis = nanos / 1_000_000, type = PointerType.Touch) }
            loop.run()
        }
        return done.toSet()
    }

    @Test
    fun itsBeginningPlaysNothingUnderAFingerThatIsOnItsWay() {
        frames(60)
        now = sample.now + 2.minutes
        frames(3)
        assertEquals(emptySet(), touchAll())
        frames(150)
        assertEquals(setOf("watch", "replay"), touchAll())
    }

    @Test
    fun norDoesItsEnd() {
        now = sample.now + 2.minutes
        frames(60)
        assertEquals(setOf("watch", "replay"), touchAll())
        now = sample.now + 2.hours
        frames(3)
        assertEquals(emptySet(), touchAll())
        frames(150)
        assertEquals(setOf("replay"), touchAll())
    }
}
