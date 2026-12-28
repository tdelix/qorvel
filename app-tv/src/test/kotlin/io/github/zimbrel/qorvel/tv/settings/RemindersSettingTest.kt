package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class RemindersSettingTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val beta = Channel("s", "beta")
    private val start = Instant.parse("2027-01-08T20:00:00Z")
    private val film = reminderOf(beta, ListedProgramme(start, start + 1.hours, "Film"))
    private val notice = ListNotice()
    private var closed = 0

    private fun show(reminders: FakeReminders) = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
        QorvelTheme {
            RemindersSetting(
                reminders.all.collectAsState().value, mapOf(beta to EffectiveChannel("Beta", 5, CountryTheme("BE", "news"), hasReplay = false, replayDays = null)), reminders.source,
                RenderLevel.STANDARD, heightScale = 1f, notice, onClose = { closed++ }, Modifier.padding(20.dp),
            )
            notice.Content(onGone = {}, Modifier)
        }
    }

    private fun assertLine(vararg texts: String) = compose.onNode(texts.map { hasText(it, substring = true) }.reduce { found, text -> found.and(text) }).assertExists()

    @Test
    fun whatTheGuideChangedIsTold() {
        show(
            FakeReminders(
                film.copy(id = "1"),
                film.copy(id = "2", title = "Serial", state = ReminderState.MOVED, wantedStart = start - 1.hours),
                film.copy(id = "3", title = "Football", state = ReminderState.REPLACED, wantedTitle = "Opera"),
                film.copy(id = "4", title = "Debate", state = ReminderState.GONE),
                film.copy(id = "5", channel = Channel("s", "left"), title = "Circus", channelName = "Gamma"),
                film.copy(id = "6", channel = Channel("s", "night"), title = "Secret"),
            ),
        )
        assertLine("Film", "5 · Beta")
        assertLine("Serial", "prévu à ")
        assertLine("Football", "à la place de « Opera »")
        assertLine("Debate", "Plus au guide")
        assertLine("Circus", "Gamma (absente de la liste)")
        compose.onNode(hasText("Secret", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Chaîne absente de la liste", substring = true)).assertExists()
    }

    @Test
    fun oneThatCannotBeTakenOffIsSaid() {
        val reminders = FakeReminders(film).apply { end = ReminderEnd.FAILED }
        show(reminders)
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertLine("Le rappel n’a pas pu être retiré.")
        assertEquals(1, reminders.all.value.size)
    }

    /** What it leads to may be a question, which the release would answer. */
    @Test
    fun aLineActsOnceAsOkIsLetGo() {
        val reminders = FakeReminders(film)
        show(reminders)
        val panel = compose.onNode(isFocused())
        panel.performKeyInput { keyDown(Key.Enter); advanceEventTime(1_000) }
        compose.waitForIdle()
        assertEquals(1, reminders.all.value.size)
        panel.performKeyInput { keyUp(Key.Enter) }
        compose.waitForIdle()
        assertEquals(0, reminders.all.value.size)
    }

    /** On a press that began there, once it is let go: held from the screen before, or for long, it closes no more than one level. */
    @Test
    fun leftClosesItAsBackDoes() {
        show(FakeReminders(film))
        val panel = compose.onNode(isFocused())
        panel.performKeyInput { keyDown(Key.DirectionLeft); advanceEventTime(2_000) }
        compose.waitForIdle()
        assertEquals("still down", 0, closed)
        panel.performKeyInput { keyUp(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(1, closed)
        press(Key.DirectionRight)
        assertEquals("the other side does nothing", 1, closed)
    }

    /** The OK of gamepads. */
    @Test
    fun theButtonOfAGamepadActsAsOk() {
        val reminders = FakeReminders(film)
        show(reminders)
        press(Key.ButtonA)
        assertEquals(0, reminders.all.value.size)
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertNone(text: String) = compose.onNode(hasText(text, substring = true)).assertDoesNotExist()

    private fun assertOn(vararg texts: String) =
        compose.onNode(texts.fold(hasTestTag(PANEL_CURSOR_TAG)) { found, text -> found.and(hasText(text, substring = true)) }).assertExists()

    private val three = arrayOf(film.copy(id = "1"), film.copy(id = "2", title = "Serial", state = ReminderState.GONE), film.copy(id = "3", title = "Football"))

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun aLineActsForAScreenReader() {
        val reminders = FakeReminders(*three)
        show(reminders)
        // Not the line the remote is on.
        compose.onNode(hasText("Football")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertOn("Football", "Rappel supprimé")
        assertEquals(listOf("Film", "Serial"), reminders.all.value.map { it.title })
    }

    @Test
    fun okTakesItOffAtOnceAndOkAgainSetsItBack() {
        val reminders = FakeReminders(*three)
        show(reminders)
        press(Key.DirectionDown)
        assertOn("Serial", "Plus au guide", "OK : supprimer")
        press(Key.DirectionCenter)
        assertEquals("written at once", listOf("Film", "Football"), reminders.all.value.map { it.title })
        assertOn("Serial", "Rappel supprimé", "OK : annuler")
        // Nothing takes the line away but the remote.
        compose.mainClock.advanceTimeBy(60_000)
        assertOn("Serial", "Rappel supprimé", "OK : annuler")
        press(Key.DirectionCenter)
        assertOn("Serial", "Plus au guide", "OK : supprimer")
        assertNone("Rappel supprimé")
        assertEquals("as it was", three[1], reminders.all.value.last())
        press(Key.DirectionUp)
        assertOn("Film")
        assertEquals(listOf("remove beta Serial", "restore beta Serial"), reminders.written)
    }

    @Test
    fun itsLineGoesOnceTheRemoteLeavesIt() {
        val reminders = FakeReminders(*three)
        show(reminders)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        assertOn("Film", "Rappel supprimé")
        press(Key.DirectionDown)
        assertOn("Serial")
        assertNone("Film")
        press(Key.DirectionUp)
        assertOn("Serial", "Plus au guide")
        assertEquals(listOf("remove beta Film"), reminders.written)
    }

    @Test
    fun theLastOneLeavesItsLineToo() {
        val reminders = FakeReminders(film)
        show(reminders)
        press(Key.DirectionCenter)
        assertEquals(0, reminders.all.value.size)
        press(Key.DirectionDown)
        assertOn("Film", "Rappel supprimé", "OK : annuler")
        press(Key.DirectionCenter)
        assertEquals(listOf(film), reminders.all.value)
    }

    @Test
    fun oneThatCannotBeSetBackIsSaidAndMayBeTriedAgain() {
        val reminders = FakeReminders(*three)
        show(reminders)
        press(Key.DirectionCenter)
        reminders.end = ReminderEnd.FAILED
        press(Key.DirectionCenter)
        assertLine("Le rappel n’a pas pu être enregistré.")
        assertOn("Film", "Rappel supprimé", "OK : annuler")
        reminders.end = ReminderEnd.DONE
        press(Key.DirectionCenter)
        assertOn("Film", "OK : supprimer")
        assertEquals(3, reminders.all.value.size)
    }

    @Test
    fun withoutAnyItIsSaid() {
        show(FakeReminders())
        assertLine("Aucun rappel.")
    }
}
