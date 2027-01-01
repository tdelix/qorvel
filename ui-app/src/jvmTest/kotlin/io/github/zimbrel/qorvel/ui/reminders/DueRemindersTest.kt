package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.rules.TestRule

/** What is told of a programme that starts, over any screen: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class DueRemindersTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private var sample = SampleGuide()
    private val watched = mutableListOf<Pair<Channel, Int>>()
    private var isFront by mutableStateOf(true)
    private var live by mutableStateOf<Channel?>(null)
    private var listsRead = 0
    private var scene: ImageComposeScene? = null
    private val loop = SceneLoop()
    private var nanos = 0L

    private fun reminder(channel: Channel, state: ReminderState = ReminderState.KEPT) = SampleReminders.onAir(channel, sample.now).copy(state = state)

    private fun show(reminders: SampleReminders, held: ToldReminders = ToldReminders(readyAfter = Duration.ZERO), lists: Flow<EffectiveList?> = flow { listsRead++; emit(sample.list) }): ToldReminders {
        scene = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                if (isFront) DueReminders(reminders.source, held, { lists }, live, { channel, group -> watched += channel to group.size })
            }
        }
        frames(15)
        return held
    }

    @AfterTest
    fun stop() { scene?.close() }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene!!.render(nanos).close(); loop.run() }

    private fun tap(x: Float, y: Float) {
        for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
            scene!!.sendPointerEvent(type, Offset(x, y), timeMillis = nanos / 1_000_000, type = PointerType.Touch)
            frames(2)
        }
    }

    @Test
    fun watchingTakesTheReminderOffAndPlaysItsChannelAmongItsGroup() {
        val reminders = SampleReminders(reminder(sample.channel(4)))
        val held = show(reminders)
        assertEquals(reminders.due.value.single().id, held.telling)
        tap(60f, 124f)
        assertEquals(listOf(sample.channel(4) to SampleGuide.NAMES.size), watched.toList())
        assertEquals(emptyList(), reminders.due.value)
        assertNull(held.telling)
    }

    @Test
    fun aTouchJustAsItComesIsNoAnswer() {
        val reminders = SampleReminders(reminder(sample.channel(4)))
        val held = show(reminders, ToldReminders(readyAfter = 1.minutes))
        tap(60f, 124f)
        tap(170f, 124f)
        assertTrue(watched.isEmpty())
        assertEquals(reminders.due.value.single().id, held.telling)
    }

    @Test
    fun ignoringTakesItOffAndTellsTheNextOne() {
        val reminders = SampleReminders(reminder(sample.channel(0)), reminder(sample.channel(1)))
        val held = show(reminders)
        val second = reminders.due.value.last()
        tap(170f, 124f)
        assertEquals(listOf(second), reminders.due.value)
        assertEquals(second.id, held.telling)
        assertTrue(watched.isEmpty())
    }

    @Test
    fun aChannelTheListDoesNotHaveIsNeverTold() {
        // Adult or hidden: the list of the profile leaves both out.
        val reminders = SampleReminders(reminder(Channel("s", "left out")))
        assertNull(show(reminders).telling)
        reminders.due.value += reminder(sample.channel(2))
        frames(10)
        tap(60f, 400f)
        assertEquals(1, reminders.due.value.count { it.channel == Channel("s", "left out") }, "it is left as it is")
    }

    @Test
    fun whatIsWatchedAlreadyNeedsNoTelling() {
        live = sample.channel(0)
        val reminders = SampleReminders(reminder(sample.channel(0)))
        assertNull(show(reminders).telling)
        assertEquals(emptyList<ShownReminder>(), reminders.due.value)
    }

    /** With a list for each source, that of its channel may come after another one: it is not taken for one that is left out. */
    @Test
    fun aReminderIsToldOnceTheListThatHasItsChannelIsThere() {
        val lists = MutableStateFlow<EffectiveList?>(sample.list.run { EffectiveList(emptyList(), emptyMap(), isCurrent = false, readAt, showsNumbers) })
        val reminders = SampleReminders(reminder(sample.channel(4)))
        val held = show(reminders, lists = lists)
        assertNull(held.telling)
        assertEquals(1, reminders.due.value.size, "it stays")
        lists.value = sample.list
        frames(15)
        assertEquals(reminders.due.value.single().id, held.telling)
    }

    /** Set on it before another one led its line: the line is told, and plays by the quality that leads it now. */
    @Test
    fun aQualityThatLeadsItsLineNoMoreIsToldAndWatchedByTheOneThatDoes() {
        val former = Channel("s", "former")
        sample = SampleGuide(qualityOfTheSecond = former)
        val reminders = SampleReminders(reminder(former))
        assertEquals(reminders.due.value.single().id, show(reminders).telling)
        tap(60f, 124f)
        assertEquals(listOf(sample.channel(1) to 3), watched.toList(), "among the favourites, where the line is first")
        assertEquals(emptyList(), reminders.due.value)
    }

    /** Set before or after another quality led the line, on that which plays or not. */
    @Test
    fun theLineThatPlaysNeedsNoTellingWhicheverOfItsQualitiesDoes() {
        val former = Channel("s", "former")
        sample = SampleGuide(qualityOfTheSecond = former)
        for ((set, plays) in listOf(sample.channel(1) to former, former to sample.channel(1), former to former)) {
            live = plays
            val reminders = SampleReminders(reminder(set))
            assertNull(show(reminders).telling, "set on ${set.key} while ${plays.key} plays")
            assertEquals(emptyList<ShownReminder>(), reminders.due.value)
            scene?.close()
            scene = null
        }
    }

    @Test
    fun anotherProgrammeInItsPlaceIsToldEvenOnTheChannelWatched() {
        live = sample.channel(0)
        val reminders = SampleReminders(reminder(sample.channel(0), ReminderState.REPLACED))
        assertEquals(reminders.due.value.single().id, show(reminders).telling)
    }

    @Test
    fun withoutAnAnswerItGoesAndIsNotToldAgain() {
        val reminders = SampleReminders(reminder(sample.channel(0)))
        val held = show(reminders, ToldReminders(toldFor = 600.milliseconds))
        frames(45)
        assertNull(held.telling)
        assertEquals(1, reminders.due.value.size, "nobody answered: it stays until its programme is over")
        isFront = false
        frames(5)
        isFront = true
        frames(15)
        assertNull(held.telling)
    }

    @Test
    fun theListIsReadForAReminderAlone() {
        val reminders = SampleReminders()
        show(reminders)
        assertEquals(0, listsRead)
        reminders.due.value = listOf(reminder(sample.channel(0)))
        frames(15)
        assertEquals(1, listsRead)
    }
}
