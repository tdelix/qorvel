package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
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

    private fun show(reminders: FakeReminders) = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
        QorvelTheme {
            RemindersSetting(
                reminders.all.collectAsState().value, mapOf(beta to EffectiveChannel("Beta", 5, CountryTheme("BE", "news"), hasReplay = false, replayDays = null)), reminders.source,
                RenderLevel.STANDARD, heightScale = 1f, notice, onClose = {}, Modifier.padding(20.dp),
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

    @Test
    fun withoutAnyItIsSaid() {
        show(FakeReminders())
        assertLine("Aucun rappel.")
    }
}
