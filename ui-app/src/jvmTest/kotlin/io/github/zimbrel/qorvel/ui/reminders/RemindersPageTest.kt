package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.resources.reminder_failed
import io.github.zimbrel.qorvel.resources.reminder_not_removed
import io.github.zimbrel.qorvel.resources.reminders_absent
import io.github.zimbrel.qorvel.resources.reminders_deleted
import io.github.zimbrel.qorvel.resources.reminders_none
import io.github.zimbrel.qorvel.resources.reminders_unnamed
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** The page of the reminders: what a touch takes off, and gives back. Every title is made up. */
@OptIn(ExperimentalComposeUiApi::class)
class RemindersPageTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val sample = SampleGuide()

    private fun reminder(channel: Channel, title: String, inHours: Int) = SampleReminders.onAir(channel, sample.now + inHours.hours, title)

    private val first = reminder(sample.channel(0), "Night Film", 1)
    private val second = reminder(sample.channel(1), "Evening News", 2)
    private val third = reminder(sample.channel(2), "Weather", 3)
    private val reminders = SampleReminders(first, second, third)
    private val scene by lazy {
        ImageComposeScene(400, 700, density = Density(1f), coroutineContext = loop) { UiAppTheme { RemindersPage(reminders.source, { flowOf(sample.list) }, onClose = {}) } }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun Hands.lines() = nodes().map { it.says() }.filter { said -> listOf("Night Film", "Evening News", "Weather").any { it in said } }

    private fun Hands.touchLine(title: String) = touch(lines().single { title in it })

    @Test
    fun oneTakenOffStaysStruckInItsPlaceAndComesBackWithAnotherTouch() = hands.run {
        until("Evening News")
        touchLine("Evening News")
        assertEquals(listOf(first, third), reminders.all.value)
        val struck = lines()
        assertEquals(listOf("Night Film", "Evening News", "Weather"), struck.map { line -> listOf("Night Film", "Evening News", "Weather").single { it in line } })
        assertTrue(said(Res.string.reminders_deleted) in struck[1] && said(Res.string.organize_undo_action) in struck[1])
        assertFalse(shows(Res.string.reminders_none))
        touchLine("Evening News")
        assertEquals(setOf(first, second, third), reminders.all.value.toSet())
        assertFalse(shows(Res.string.reminders_deleted))
    }

    /** As on the TV, whether the list shows the numbers or not. */
    @Test
    fun eachIsOfAChannelToldByItsNumberAndItsName() = hands.run {
        until("Night Film")
        assertTrue(lines().first().contains("1 · " + providerName("Hexa")))
    }

    @Test
    fun itsLineGoesOnceAnotherOneIsTouched() = hands.run {
        until("Night Film")
        touchLine("Night Film")
        touchLine("Weather")
        assertEquals(listOf(second), reminders.all.value)
        assertEquals(2, lines().size)
        assertFalse(shows("Night Film"))
    }

    /** Whatever was taken off before it, and whether that one is gone by then or not. */
    @Test
    fun eachIsStruckWhereItWas() = hands.run {
        until("Night Film")
        touchLine("Night Film")
        touchLine("Evening News")
        assertEquals(listOf("Evening News", "Weather"), lines().map { line -> listOf("Evening News", "Weather").single { it in line } })
        assertTrue(said(Res.string.reminders_deleted) in lines()[0])
        touchLine("Weather")
        assertTrue(said(Res.string.reminders_deleted) in lines().single())
    }

    @Test
    fun whatCouldNotBeTakenOffIsThereStillAndIsSaid() = hands.run {
        until("Night Film")
        reminders.isStuck = true
        touchLine("Night Film")
        until(Res.string.reminder_not_removed)
        assertFalse(shows(Res.string.reminders_deleted))
        reminders.isStuck = false
        touchLine("Night Film")
        assertFalse(shows(Res.string.reminder_not_removed), "told until the next touch")
        reminders.end = ReminderEnd.FAILED
        touchLine("Night Film")
        until(Res.string.reminder_failed)
        assertTrue(shows(Res.string.reminders_deleted), "it can be tried again")
    }

    /** A channel the list lacks, of which no name is known, may be an adult one. */
    @Test
    fun oneOfAChannelThatMayNotBeNamedTellsNothingOfItself() = hands.run {
        val gone = Channel("other", "9")
        reminders.all.value = listOf(
            reminder(gone, "Night Film", 1).copy(state = ReminderState.REPLACED, wantedTitle = "Secret Film"),
            reminder(Channel("other", "8"), "Weather", 2).copy(channelName = "Old Channel"),
        )
        until(Res.string.reminders_unnamed)
        assertFalse(shows("Night Film") || shows("Secret Film"))
        assertTrue(shows("Weather") && shows(Res.string.reminders_absent, providerName("Old Channel")))
    }

    @Test
    fun withoutAnyItSaysSo() = hands.run {
        reminders.all.value = emptyList<ShownReminder>()
        until(Res.string.reminders_none)
    }
}
