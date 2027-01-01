package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.live.MainFrame
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The reminders over the guide, in French: the programme that has one, its sheet, and what is told as it starts. */
class ReminderCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val sample = SampleGuide()

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
    }

    @AfterTest
    fun restore() {
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    /** What the second channel shows next. */
    private val next = runBlocking {
        var found: GuideRows? = null
        sample.source().windows(flowOf(GuideWindow(listOf(sample.channel(1)), sample.now, sample.now + 4.hours))).collect { found = it }
        Airing(sample.channel(1), found!!.rows.single().first { it.start > sample.now })
    }

    private fun shown(
        name: String, width: Int, height: Int, reminders: SampleReminders, isChosen: Boolean = false, isWide: Boolean = false, tells: Boolean = false,
        fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr,
    ) = capture(name, width, height, fontScale, direction) {
        val held = HeldGuide().also { it.show(Country("FR").encode()); if (isChosen) it.touched(next, isWide) }
        Box(Modifier.fillMaxSize()) {
            MainFrame(MainEntry.GUIDE, {}, entries = WITHOUT_TITLES) {
                GuideScreen(sample.source(reminders = reminders.source), held, ListGrouping.COUNTRY, null, { _, _ -> }, { _, _, _ -> }, gaps = {})
            }
            if (tells) DueReminders(reminders.source, ToldReminders(), { flowOf(sample.list) }, null, { _, _ -> })
        }
    }

    private fun set() = SampleReminders(SampleReminders.reminder(next.channel, next.programme))

    private fun due(state: ReminderState = ReminderState.KEPT): SampleReminders {
        val told: ShownReminder = SampleReminders.onAir(sample.channel(3), sample.now)
        return SampleReminders(told.copy(state = state, wantedStart = told.start - 20.minutes))
    }

    @Test fun marked360() = shown("reminder-set-360", 360, 740, set())

    @Test fun toCome360() = shown("reminder-sheet-360", 360, 740, SampleReminders(), isChosen = true)

    @Test fun forget360() = shown("reminder-sheet-set-360", 360, 740, set(), isChosen = true)

    @Test fun beside960() = shown("reminder-set-960x600", 960, 600, set(), isChosen = true, isWide = true)

    @Test fun due360() = shown("reminder-due-360", 360, 740, due(), tells = true)

    @Test fun dueMoved600() = shown("reminder-due-moved-600", 600, 960, due(ReminderState.MOVED), tells = true)

    @Test fun dueSideways740() = shown("reminder-due-740x360", 740, 360, due(ReminderState.GONE), tells = true)

    @Test fun dueLargeText360() = shown("reminder-due-360-text130", 360, 740, due(ReminderState.GONE), tells = true, fontScale = 1.3f)

    /** One of each: as it was set, moved, replaced, gone, of a channel that left the list, and of one that is not to be named. */
    private val listed = listOf(
        SampleReminders.onAir(sample.channel(0), sample.now + 1.hours),
        SampleReminders.onAir(sample.channel(3), sample.now + 3.hours).let { it.copy(state = ReminderState.MOVED, wantedStart = it.start - 20.minutes) },
        SampleReminders.onAir(sample.channel(2), sample.now + 5.hours, "Marées hautes").copy(state = ReminderState.REPLACED, wantedTitle = "Rugby : le Tournoi"),
        SampleReminders.onAir(sample.channel(6), sample.now + 26.hours).copy(state = ReminderState.GONE),
        SampleReminders.onAir(Channel("gone", "1"), sample.now + 27.hours, "Météo").copy(channelName = "Canal Aurore"),
        SampleReminders.onAir(Channel("gone", "2"), sample.now + 28.hours),
    )

    private fun page(name: String, width: Int, height: Int, all: List<ShownReminder> = listed, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = capture(name, width, height, fontScale, direction) {
        RemindersPage(SampleReminders(*all.toTypedArray()).source, { flowOf(sample.list) }, onClose = {})
    }

    @Test fun page360() = page("reminders-360", 360, 740)

    @Test fun pageInTextsTwiceAsLarge() = page("reminders-360-text200", 360, 900, fontScale = 2f)

    @Test fun pageFromRightToLeft() = page("reminders-360-rtl", 360, 740, direction = LayoutDirection.Rtl)

    @Test fun pageOfAComputer() = page("reminders-1024", 1024, 640)

    @Test fun pageWithoutAny() = page("reminders-none-360", 360, 640, emptyList())

    @Test fun oneTakenOff() = capture("reminders-struck-360", 360, 300) {
        Column { listed.take(3).forEachIndexed { index, it -> ReminderLine(it, sample.list.channels[it.channel], isGone = index == 1) {} } }
    }

    @Test fun dueRightToLeft360() = shown("reminder-due-360-rtl", 360, 740, due(), tells = true, direction = LayoutDirection.Rtl)
}
