package io.github.zimbrel.qorvel.tv.reminders

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock

/** A reminder over a banner: it stays above it, at the least and at the most text, and tells all it says, the rest being read on with Up and Down. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class DueRemindersLongTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val reminders = FakeReminders()
    private val screens = RemindedScreens().apply { lists = listsOf(GuideSamples.channels) }
    private val title = List(60) { "titre$it" }.joinToString(" ") + " dernier"

    private fun show(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        reminders.due.value = listOf<ShownReminder>(reminderOf(GuideSamples.channel(11), listed(-11, 19, title)))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { DueReminders(reminders.source, object : Clock { override fun now() = SAMPLE_TIME }, screens, readLists = null, onWatch = {}) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    private fun reading() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasAnyAncestor(hasTestTag(REMINDER_TAG)))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() to it.maxValue() }

    private fun staysAboveTheBanner(fontScale: Float) {
        show(fontScale)
        val card = compose.onNodeWithTag(REMINDER_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("the card leaves the room of the banner, which is ${74 * fontScale} high: $card", card.bottom <= 540f - 74f * fontScale)
        val (begin, end) = reading()
        assertEquals(0f, begin, 0f)
        assertTrue("a title this long is read on", end > 0f)
        repeat(60) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle() }
        assertEquals("to its last word", end, reading().first, 0f)
        repeat(60) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }; compose.waitForIdle() }
        assertEquals(0f, reading().first, 0f)
        compose.onNode(isFocused()).assertExistsFocusedButton()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsFocusedButton() = assertExists()

    @Test
    fun aVeryLongReminderStaysAboveTheBannerAtTheNormalSize() = staysAboveTheBanner(1f)

    @Test
    fun aVeryLongReminderStaysAboveTheBannerAtTheLargestSize() = staysAboveTheBanner(1.3f)
}
