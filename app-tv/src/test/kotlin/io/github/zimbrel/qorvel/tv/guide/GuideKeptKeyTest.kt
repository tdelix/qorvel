package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** OK and Left pressed while the guide is still read. The test itself says when a reading ends. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuideKeptKeyTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val led = mutableListOf<String>()
    private val isReadingOver = MutableStateFlow(false)
    private var lists by mutableStateOf(listsOf(GuideSamples.channels, favourites = listOf(12, 4)))
    private var hasRemote by mutableStateOf(true)
    private var shown by mutableStateOf<InsetShows<Channel>?>(null)
    private lateinit var activity: ActivityController<ComponentActivity>

    /** @param isHeldBack which readings wait for [read]. */
    private fun show(number: Int = 11, source: GuideSource = guideSource(), opensSheet: Boolean = false, isHeldBack: (GuideRows) -> Boolean = { true }) {
        val held = GuideSource(
            { shown, language -> source.windows(shown, language).onEach { rows -> if (isHeldBack(rows)) isReadingOver.first { it } } },
            source.programme, source.logoUrl, source.logos, source.clock, source.renderLevel, source.reminders,
        )
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    GuideScreen(
                        lists, ChannelRanking.COUNTRY, GuideSamples.channel(number), null, held,
                        // As the app does: what is played is in the window from then on.
                        onPlay = { channel, _ -> led += "play ${channel.key}"; shown = InsetShows(channel, null) },
                        onReplay = { channel, _, programme -> led += "replay ${channel.key} ${programme.title}" },
                        onTop = { led += "close" },
                        shown = shown,
                        onFullScreen = { led += "full screen" },
                        hasRemote = hasRemote,
                        opensSheet = opensSheet,
                    )
                }
            }
        }
        pass(1_000)
    }

    private fun pass(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    /** The reading ends; what it leads to has the time to happen twice. */
    private fun read() {
        isReadingOver.value = true
        pass(3_000)
    }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(it) }
        compose.waitForIdle()
    }

    private fun hold(key: Key, millis: Long) {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun title() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun isThere(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun okPlaysTheChannelOnceWhenItsLineIsRead() {
        show()
        press(Key.DirectionCenter)
        pass(500)
        assertEquals("", title())
        assertEquals(emptyList<String>(), led)
        read()
        assertEquals("Le Quiz du soir", title())
        assertEquals(listOf("play 11"), led)
        press(Key.DirectionCenter)
        assertEquals("the next key is a key of its own", listOf("play 11", "full screen"), led)
    }

    @Test
    fun okPressedTwicePlaysOnce() {
        show()
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        read()
        assertEquals(listOf("play 11"), led)
    }

    @Test
    fun leftUnfoldsTheGroupsWhereNothingIsLeftOnTheLeft() {
        show(number = 13)
        press(Key.DirectionLeft)
        assertTrue(!isThere(GUIDE_GROUPS_TAG))
        read()
        assertTrue(isThere(GUIDE_GROUPS_TAG))
        assertEquals("one level alone", emptyList<String>(), led)
    }

    @Test
    fun leftGoesBackInTimeWhereItCan() {
        show()
        press(Key.DirectionLeft)
        read()
        assertEquals("one programme back", "Cuisine à quatre", title())
        assertTrue(!isThere(GUIDE_GROUPS_TAG))
    }

    @Test
    fun aLineWithoutAGuideDoesAsItDoesOnceRead() {
        show(number = 21)
        press(Key.DirectionCenter)
        read()
        assertEquals(listOf("play 21"), led)
        assertTrue(!isThere(GUIDE_GROUPS_TAG))
    }

    @Test
    fun leftOnALineWithoutAGuideUnfoldsTheGroups() {
        show(number = 21)
        press(Key.DirectionLeft)
        read()
        assertTrue(isThere(GUIDE_GROUPS_TAG))
    }

    @Test
    fun theLastOfOkAndLeftIsTheOneKept() {
        show()
        press(listOf(Key.DirectionCenter, Key.DirectionLeft))
        read()
        assertEquals("Cuisine à quatre", title())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun okAfterLeftIsTheOneKept() {
        show()
        press(listOf(Key.DirectionLeft, Key.DirectionCenter))
        read()
        assertEquals("Le Quiz du soir", title())
        assertEquals(listOf("play 11"), led)
    }

    @Test
    fun downTakesItAway() = forgottenAfter(listOf(Key.DirectionDown))

    @Test
    fun upTakesItAway() = forgottenAfter(listOf(Key.DirectionUp))

    @Test
    fun downAndUpAgainTakeItAway() = forgottenAfter(listOf(Key.DirectionDown, Key.DirectionUp))

    @Test
    fun rightTakesItAway() = forgottenAfter(listOf(Key.DirectionRight))

    @Test
    fun anotherGroupTakesItAway() = forgottenAfter(listOf(Key.ChannelUp))

    @Test
    fun thePreviousGroupTakesItAway() = forgottenAfter(listOf(Key.ChannelDown))

    private fun forgottenAfter(keys: List<Key>) {
        show(number = 12)
        press(Key.DirectionCenter)
        press(keys)
        read()
        assertTrue("it is read", title().isNotEmpty())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun backTakesItAwayAndGoesToTheGroups() {
        show()
        press(listOf(Key.DirectionCenter, Key.Back))
        assertTrue(isThere(GUIDE_GROUPS_TAG))
        read()
        assertTrue(isThere(GUIDE_GROUPS_TAG))
        assertEquals(emptyList<String>(), led)
    }

    /** Neither the long press nor its release is an OK. */
    @Test
    fun aLongOkIsNotKeptAndTakesAwayTheOneThatWas() {
        show()
        press(Key.DirectionCenter)
        hold(Key.DirectionCenter, 700)
        read()
        assertEquals(emptyList<String>(), led)
        assertTrue(!isThere(GUIDE_SHEET_TAG))
    }

    @Test
    fun leftKeptDownIsOneLeft() {
        show(number = 13)
        hold(Key.DirectionLeft, 1_000)
        read()
        assertTrue(isThere(GUIDE_GROUPS_TAG))
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun itIsPlayedJustBeforeItsLimit() {
        show()
        press(Key.DirectionCenter)
        pass(GuideKeptKey.LIMIT.inWholeMilliseconds - 200)
        read()
        assertEquals(listOf("play 11"), led)
    }

    @Test
    fun itIsForgottenPastItsLimit() {
        show()
        press(Key.DirectionCenter)
        pass(GuideKeptKey.LIMIT.inWholeMilliseconds + 100)
        read()
        assertEquals("Le Quiz du soir", title())
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        assertEquals("a key of now is played", listOf("play 11"), led)
    }

    @Test
    fun itIsForgottenWhenTheAppGoesBehind() {
        show()
        press(Key.DirectionCenter)
        activity.pause()
        compose.waitForIdle()
        activity.resume()
        read()
        assertEquals("Le Quiz du soir", title())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun itIsForgottenWhenAnotherScreenTakesTheRemote() {
        show()
        press(Key.DirectionCenter)
        hasRemote = false
        compose.waitForIdle()
        read()
        assertEquals("Le Quiz du soir", title())
        assertEquals(emptyList<String>(), led)
    }

    /** The list loses the channel under the remote: the one that takes its place was not asked for. */
    @Test
    fun itIsForgottenWhenItsChannelGoes() {
        show()
        press(Key.DirectionCenter)
        lists = listsOf(GuideSamples.channels.filter { it.number != 11 }, favourites = listOf(12, 4))
        compose.waitForIdle()
        read()
        assertTrue("another channel is there", title().isNotEmpty() && title() != "Le Quiz du soir")
        assertEquals(emptyList<String>(), led)
    }

    /** It would press a button of the sheet, which comes with the same reading. */
    @Test
    fun aGuideThatOpensOnASheetKeepsNoKey() {
        show(opensSheet = true)
        press(Key.DirectionCenter)
        read()
        assertTrue(isThere(GUIDE_SHEET_TAG))
        assertEquals(emptyList<String>(), led)
    }

    /** The day it jumped to is still to be read, the line is not. */
    @Test
    fun okOnADayStillReadIsPlayedOnceThatDayIs() {
        val source = guideSource { (-1..2).flatMap { day -> List(24) { hour -> listed((day * 24 + hour) * 60 - 41, (day * 24 + hour) * 60 + 19, "Day $day hour $hour") } } }
        show(source = source) { it.window.from > SAMPLE_TIME + 24.hours }
        hold(Key.DirectionRight, 1_600)
        assertEquals("", title())
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), led)
        read()
        assertTrue(title(), title().startsWith("Day 1 "))
        assertEquals(listOf("play 11"), led)
    }

    /** Nothing waits on a line that is read: the key acts before anything else happens. */
    @Test
    fun onALineAlreadyReadAKeyActsAtOnce() {
        isReadingOver.value = true
        show(number = 13)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 0) }
        assertEquals(listOf("play 13"), led)
        compose.mainClock.autoAdvance = true
        press(Key.DirectionLeft)
        assertTrue(isThere(GUIDE_GROUPS_TAG))
        pass(3_000)
        assertEquals(listOf("play 13"), led)
        press(Key.DirectionRight)
        compose.onNode(hasText("Stade+") and isSelected()).assertExists()
    }

    /** Asked for by a screen reader, a long OK takes the one that was kept away too: it would press a button of the sheet. */
    @Test
    fun aLongOkOfAScreenReaderTakesAwayTheOneThatWas() {
        // The channel, then its programme once it is read.
        fun cell() = compose.onAllNodes(isSelected() and hasClickAction()).onFirst()
        show()
        cell().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        cell().performSemanticsAction(SemanticsActions.OnLongClick)
        read()
        assertTrue("it is read", title().isNotEmpty())
        assertEquals(emptyList<String>(), led)
    }
}
