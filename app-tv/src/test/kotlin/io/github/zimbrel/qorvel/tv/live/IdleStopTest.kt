package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Playback stops once nobody touched the remote for the delay chosen, after a minute of warning, over a fake engine. The time nobody
 * touched it is the test's own: the screen's clock only moves by the seconds it takes to see it.
 */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class IdleStopTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var now = 10.hours
    private val touches = RemoteTouches { now }
    private val hours = MutableStateFlow<Int?>(1)
    private var isHeld by mutableStateOf(false)
    private var inset by mutableStateOf<LiveInset?>(null)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val samples = listOf(ListedSample(1, "Alpha", "FR", null), ListedSample(2, "Beta", "FR", null))
    private val lists = listsOf(samples)
    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>
    private val left = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val asked = mutableListOf<String>()

    private val source = LiveSource(
        itemOf = { channel -> keyOf(channel).let { asked += it; PlaybackItem("http://stream.invalid/$it") } },
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        clock = object : Clock { override fun now() = SAMPLE_TIME },
        renderLevel = flowOf(RenderLevel.STANDARD),
        engine = { FakePlaybackEngine<Surface>() },
        watched = NOTHING_WATCHED,
        replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen) },
        idle = IdleSource(hours, touches, isHeld = { isHeld }),
    )

    private fun keyOf(channel: Channel) = samples.single { it.channel == channel }.name.lowercase()

    private fun show(state: LiveState<Channel> = openLive(samples.first().channel)) {
        wanted = MutableStateFlow(state)
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = { opened += keyOf(wanted.value.channel) }, onLeave = { left += keyOf(wanted.value.channel) }, inset = inset)
                }
            }
        }
        compose.waitForIdle()
    }

    /** Nobody touches the remote for [time], once the screen saw what changed before; it takes a little more than a second to see it. */
    private fun idle(time: Duration) {
        now += time
        compose.mainClock.advanceTimeBy(1_100)
        compose.waitForIdle()
    }

    private val warning = hasTestTag(IDLE_WARNING_TAG)

    private fun assertWarns(seconds: Int) {
        compose.onNode(warning).assertExists()
        compose.onNode(hasText("La lecture s’arrête dans $seconds s.") and hasAnyAncestor(warning)).assertExists()
        compose.onNode(hasText("Toujours là ?") and hasAnyAncestor(warning)).assertExists()
        compose.onNode(hasText("Appuyez sur une touche pour continuer.") and hasAnyAncestor(warning)).assertExists()
    }

    private fun assertNoWarning() = compose.onNode(warning).assertDoesNotExist()

    /** On the warning, which has the keys; held for [heldMs]. */
    private fun pressOnWarning(key: Key, heldMs: Long? = null) {
        compose.onNode(isFocused() and warning).performKeyInput { if (heldMs == null) pressKey(key) else pressKey(key, pressDurationMillis = heldMs) }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    @Test
    fun offNothingIsCounted() {
        hours.value = null
        idle(Duration.ZERO)
        show()
        idle(5.hours)
        assertNoWarning()
        assertEquals(emptyList<String>(), left)
    }

    @Test
    fun atTheDelayAWarningSaysForAMinuteWhatIsLeftThenPlaybackStops() {
        show()
        idle(59.minutes)
        assertNoWarning()
        idle(1.minutes)
        assertWarns(60)
        idle(30.seconds)
        assertWarns(30)
        idle(29.seconds + 500.milliseconds)
        assertWarns(1)
        assertEquals(emptyList<String>(), left)
        idle(1.seconds)
        assertEquals("once", listOf("alpha"), left)
        assertNoWarning()
    }

    @Test
    fun soItDoesInTheWindowOfTheListToo() {
        inset = LIST_INSET
        show()
        idle(1.hours)
        assertWarns(60)
        idle(1.minutes)
        assertEquals(listOf("alpha"), left)
    }

    @Test
    fun soItDoesOverAReplay() {
        show(openReplay(samples.first().channel, LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), "Journal")))
        idle(1.hours)
        assertWarns(60)
        idle(1.minutes)
        assertEquals(listOf("alpha"), left)
    }

    /** Any key on the warning closes it and starts the count again, without doing anything else: [key] neither zaps, pauses nor leaves. */
    private fun closesTheWarning(key: Key, heldMs: Long? = null) {
        show()
        idle(1.hours)
        assertWarns(60)
        val banner = wanted.value.bannerVisible
        pressOnWarning(key, heldMs)
        assertNoWarning()
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertEquals(false, wanted.value.paused)
        assertEquals("the banner opened in full", false, wanted.value.bannerOpen)
        assertEquals("the banner", banner, wanted.value.bannerVisible)
        assertEquals(emptyList<String>(), opened)
        idle(59.minutes)
        assertNoWarning()
        idle(1.minutes)
        assertWarns(60)
        assertEquals(emptyList<String>(), left)
    }

    @Test
    fun backOnTheWarningClosesItAlone() = closesTheWarning(Key.Back)

    @Test
    fun okOnTheWarningClosesItAlone() = closesTheWarning(Key.DirectionCenter)

    /** A long OK neither opens the banner in full: the warning takes it. */
    @Test
    fun aLongOkOnTheWarningClosesItAlone() = closesTheWarning(Key.DirectionCenter, heldMs = 700)

    /** Under the warning, the banner opened in full stays as it was: the key was the warning's. */
    @Test
    fun aKeyOnTheWarningLeavesTheBannerOpenedInFullAsItWas() {
        show()
        idle(1.hours)
        assertWarns(60)
        wanted.update { it.copy(bannerVisible = true, bannerOpen = true) }
        compose.waitForIdle()
        pressOnWarning(Key.DirectionCenter, null)
        assertNoWarning()
        assertEquals(true, wanted.value.bannerOpen)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aZapOnTheWarningClosesItAlone() = closesTheWarning(Key.ChannelUp)

    @Test
    fun aPauseOnTheWarningClosesItAlone() = closesTheWarning(Key.MediaPlayPause)

    @Test
    fun aKeyOfTheRemoteStartsTheCountAgain() {
        show()
        idle(50.minutes)
        touches.touch()
        idle(50.minutes)
        assertNoWarning()
        idle(10.minutes)
        assertWarns(60)
    }

    /** A still picture lets the device sleep: the count waits, then goes on from where it was. */
    @Test
    fun aPauseIsNotCounted() {
        show()
        idle(30.minutes)
        wanted.value = wanted.value.copy(paused = true)
        idle(Duration.ZERO)
        idle(5.hours)
        assertNoWarning()
        wanted.value = wanted.value.copy(paused = false)
        idle(Duration.ZERO)
        idle(29.minutes)
        assertNoWarning()
        idle(1.minutes)
        assertWarns(60)
        // Still under the warning: it goes, and comes back with what was left.
        idle(20.seconds)
        wanted.value = wanted.value.copy(paused = true)
        idle(Duration.ZERO)
        idle(1.hours)
        assertNoWarning()
        assertEquals(emptyList<String>(), left)
        wanted.value = wanted.value.copy(paused = false)
        idle(Duration.ZERO)
        assertWarns(40)
    }

    /** Behind another app nothing plays; back in front, the count starts from nothing. */
    @Test
    fun behindAnotherAppNothingIsCountedAndTheCountStartsAgain() {
        show()
        idle(50.minutes)
        compose.runOnIdle { activity.pause().stop() }
        idle(5.hours)
        compose.runOnIdle { activity.restart().resume() }
        idle(Duration.ZERO)
        idle(50.minutes)
        assertNoWarning()
        idle(10.minutes)
        assertWarns(60)
    }

    @Test
    fun aDelayChangedWhilePlayingHoldsAtOnceFromTheLastKey() {
        hours.value = 4
        idle(Duration.ZERO)
        show()
        idle(2.hours)
        assertNoWarning()
        hours.value = 2
        idle(Duration.ZERO)
        assertWarns(60)
        hours.value = null
        idle(Duration.ZERO)
        assertNoWarning()
        idle(5.hours)
        assertEquals(emptyList<String>(), left)
    }

    /** One window at a time: a reminder first, the warning after it, with what it had left. Told for a minute, it does not count. */
    @Test
    fun aReminderToldHoldsTheWarningBack() {
        show()
        idle(59.minutes)
        isHeld = true
        idle(Duration.ZERO)
        idle(1.minutes)
        assertNoWarning()
        isHeld = false
        idle(Duration.ZERO)
        idle(1.minutes)
        assertWarns(60)
        idle(20.seconds)
        isHeld = true
        idle(Duration.ZERO)
        idle(5.minutes)
        assertNoWarning()
        assertEquals(emptyList<String>(), left)
        isHeld = false
        idle(Duration.ZERO)
        assertWarns(40)
    }

    /** Once, as it comes: its count-down would be read again each second. */
    @Test
    fun theWarningIsAnnouncedWithoutItsCountDown() {
        show()
        idle(1.hours)
        val announced = compose.onAllNodes(hasAnyAncestor(warning) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        assertEquals(1, announced.size)
        val said = announced.single().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Toujours là ?", "Appuyez sur une touche pour continuer."), said)
    }
}
