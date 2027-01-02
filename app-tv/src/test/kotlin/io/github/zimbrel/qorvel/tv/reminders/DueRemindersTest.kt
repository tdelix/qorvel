package io.github.zimbrel.qorvel.tv.reminders

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** What a reminder says when its programme starts, at 20:41, and what its buttons do. Fictive channels only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class DueRemindersTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val reminders = FakeReminders()
    private val screens = RemindedScreens().apply { lists = listsOf(GuideSamples.channels) }
    private val watched = mutableListOf<Channel>()
    private lateinit var app: ActivityController<ComponentActivity>
    private val hexa = GuideSamples.channel(11)
    private val quiz = reminderOf(hexa, listed(-11, 19, "Le Quiz du soir"))
    private val news = reminderOf(GuideSamples.channel(12), listed(-41, 19, "Le Journal"))

    private fun show(vararg due: ShownReminder, language: String = "fr") {
        reminders.due.value = due.toList()
        app = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        app.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme { DueReminders(reminders.source, object : Clock { override fun now() = SAMPLE_TIME }, screens, readLists = null, onWatch = { watched += it }) }
            }
        }
        compose.waitForIdle()
    }

    private fun rest(seconds: Int = 1) {
        compose.mainClock.advanceTimeBy(seconds * 1_000L)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun back() {
        ShadowDialog.getLatestDialog().onBackPressed()
        compose.waitForIdle()
    }

    private fun assertTold(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(REMINDER_TAG))).assertExists()

    private val banner get() = compose.onNodeWithTag(REMINDER_TAG)

    @Test
    fun itTellsWhatStartsAndWhereAndOkWatchesIt() {
        show(quiz)
        listOf("Rappel", "Le Quiz du soir", "20:30 – 21:00 · 11 · Hexa").forEach(::assertTold)
        compose.onNode(hasText("Regarder")).assertIsFocused()
        rest()
        press(Key.DirectionCenter)
        assertEquals(listOf(hexa), watched)
        assertEquals(listOf("remove 11 Le Quiz du soir"), reminders.written)
        banner.assertDoesNotExist()
    }

    /** With a list for each source, that of its channel may come after the one that shows: it is not taken for one that is hidden. */
    @Test
    fun itIsToldOnceTheListOfItsSourceIsThere() {
        val other = ListedSample(1, "Ailleurs", "FR", null, source = "other")
        val mine = listsOf(GuideSamples.channels)
        val shown = hexa.sourceId
        screens.lists = mine.among(shown, emptyMap(), awaited = setOf("other"))
        show(reminderOf(other.channel, listed(-11, 19, "Le Quiz du soir")))
        banner.assertDoesNotExist()
        assertEquals("it stays", emptyList<String>(), reminders.written)
        screens.lists = mine.among(shown, mapOf("other" to listsOf(listOf(other)).among("other", emptyMap())))
        compose.waitForIdle()
        listOf("Rappel", "Le Quiz du soir", "20:30 – 21:00 · 1 · Ailleurs").forEach(::assertTold)
        rest()
        press(Key.DirectionCenter)
        assertEquals(listOf(other.channel), watched)
    }

    /** An OK pressed for the screen under it must not change the channel. */
    @Test
    fun itTakesNoKeyAtOnce() {
        show(quiz)
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        ShadowDialog.getLatestDialog().onBackPressed()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        banner.assertExists()
        assertEquals(emptyList<Channel>(), watched)
    }

    @Test
    fun ignoredItGoesAsBackDoesAndTheNextOneComes() {
        show(news, quiz)
        assertTold("Le Journal")
        rest()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertTold("Le Quiz du soir")
        rest()
        back()
        banner.assertDoesNotExist()
        assertEquals(listOf("remove 12 Le Journal", "remove 11 Le Quiz du soir"), reminders.written)
        assertEquals(emptyList<Channel>(), watched)
    }

    /** From "Watch", on its left, Left ignores it; not at once, as no key does. */
    @Test
    fun leftPastTheAnswersIgnoresIt() {
        show(quiz)
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        banner.assertExists()
        rest()
        press(Key.DirectionRight)
        press(Key.DirectionLeft)
        compose.onNode(hasText("Regarder")).assertIsFocused()
        press(Key.DirectionLeft)
        banner.assertDoesNotExist()
        assertEquals(listOf("remove 11 Le Quiz du soir"), reminders.written)
        assertEquals(emptyList<Channel>(), watched)
    }

    /** Nobody answered: it is not taken off, as the list and the guide still have its sign. */
    @Test
    fun aMinuteWithoutAnAnswerAndItGoesForAsLongAsTheAppIsOpen() {
        show(quiz)
        rest(57)
        assertTold("Le Quiz du soir")
        rest(5)
        banner.assertDoesNotExist()
        assertEquals(emptyList<String>(), reminders.written)

        // Read again, as at each import.
        reminders.due.value = listOf(quiz.copy(stop = quiz.stop + 5.minutes))
        compose.waitForIdle()
        banner.assertDoesNotExist()
        app.pause().stop().start().resume()
        compose.waitForIdle()
        banner.assertDoesNotExist()
        // Nor when the guide moves it.
        reminders.due.value = listOf(quiz.copy(state = ReminderState.MOVED, start = quiz.start + 5.minutes))
        compose.waitForIdle()
        banner.assertDoesNotExist()
    }

    @Test
    fun eachHasItsMinuteAndNoneOutlastsItsProgramme() {
        show(news, quiz)
        rest(62)
        assertTold("Le Quiz du soir")
        rest(50)
        assertTold("Le Quiz du soir")
        reminders.due.value = listOf(news)
        compose.waitForIdle()
        banner.assertDoesNotExist()
    }

    @Test
    fun theTimeAwayFromTheAppIsNotOfItsMinute() {
        show(quiz)
        rest(40)
        app.pause().stop()
        rest(120)
        app.start().resume()
        compose.waitForIdle()
        assertTold("Le Quiz du soir")
        rest(15)
        assertTold("Le Quiz du soir")
        rest(8)
        banner.assertDoesNotExist()
    }

    @Test
    fun itTellsWhatTheGuideChanged() {
        show(quiz.copy(state = ReminderState.MOVED, wantedStart = quiz.start - 20.minutes))
        assertTold("Il devait commencer à 20:10.")
        reminders.due.value = listOf(news.copy(state = ReminderState.REPLACED, title = "Édition spéciale", wantedTitle = "Le Journal"))
        compose.waitForIdle()
        assertTold("Édition spéciale")
        assertTold("Il remplace « Le Journal » dans le guide.")
        reminders.due.value = listOf(quiz.copy(state = ReminderState.GONE))
        compose.waitForIdle()
        assertTold("Il n’est plus au guide à cette heure : il a pu être déplacé ou annulé.")
        assertTold("Le Quiz du soir")
    }

    /** A channel the list does not show is not named: it may be hidden on purpose. */
    @Test
    fun aChannelThatIsNotInTheListIsNotTold() {
        show(quiz.copy(id = "hidden", channel = Channel("s", "666"), title = "Secret"), news)
        assertTold("Le Journal")
        compose.onNodeWithText("Secret").assertDoesNotExist()
        reminders.due.value = reminders.due.value.take(1)
        compose.waitForIdle()
        banner.assertDoesNotExist()
        assertEquals("it stays for when the list has it", emptyList<String>(), reminders.written)
        screens.lists = listsOf(GuideSamples.channels + ListedSample(666, "Une autre", "FR", null))
        compose.waitForIdle()
        assertTold("Secret")
    }

    /** Set on what led its line then: that line is told and watched, by the quality that leads it now. */
    @Test
    fun aQualityThatNoLongerLeadsItsLineIsToldByThatLine() {
        val former = Channel("s", "former")
        screens.lists = listsOf(GuideSamples.channels) { all ->
            all + (hexa to all.getValue(hexa).copy(variants = listOf(hexa, former).map { Variant(it, "Hexa", 11, isProviderNumber = false, quality = null) }))
        }
        show(quiz.copy(channel = former))
        assertTold("Le Quiz du soir")
        rest()
        press(Key.DirectionCenter)
        assertEquals(listOf(hexa), watched)

        reminders.written.clear()
        screens.live = former
        reminders.due.value = listOf(quiz.copy(id = "other"))
        compose.waitForIdle()
        banner.assertDoesNotExist()
        assertEquals("it plays already", 1, reminders.written.size)
    }

    @Test
    fun theChannelThatPlaysNeedsNoReminderButOfWhatChanged() {
        screens.live = hexa
        show(quiz, news)
        assertTold("Le Journal")
        assertEquals(listOf("remove 11 Le Quiz du soir"), reminders.written)
        screens.live = news.channel
        compose.waitForIdle()
        banner.assertDoesNotExist()
        reminders.due.value = listOf(quiz.copy(id = "other", channel = news.channel, state = ReminderState.GONE))
        compose.waitForIdle()
        assertTold("Le Quiz du soir")
    }

    @Test
    fun itsTimesFollowTheClockOfTheDevice() {
        Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "12")
        show(quiz.copy(state = ReminderState.MOVED, wantedStart = quiz.start - 20.minutes), language = "en")
        compose.onNode(hasText("8:30", substring = true)).assertExists()
        compose.onNode(hasText("It was to start at 8:10", substring = true)).assertExists()
    }
}
