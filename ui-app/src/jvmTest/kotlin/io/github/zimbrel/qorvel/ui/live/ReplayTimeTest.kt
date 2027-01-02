package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_retry
import io.github.zimbrel.qorvel.resources.live_banner_fold
import io.github.zimbrel.qorvel.resources.live_banner_open
import io.github.zimbrel.qorvel.resources.live_fullscreen
import io.github.zimbrel.qorvel.resources.live_next_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_replay_back
import io.github.zimbrel.qorvel.resources.live_replay_cannot_move
import io.github.zimbrel.qorvel.resources.live_replay_forward
import io.github.zimbrel.qorvel.resources.movies_position
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/** Going elsewhere in a replay of an hour on a phone, a tablet and a PC: by the finger, the buttons, the keyboard and the screen reader. */
@OptIn(ExperimentalComposeUiApi::class)
class ReplayTimeTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private var loop = SceneLoop()
    private var scope = CoroutineScope(SupervisorJob())
    private var scene: ImageComposeScene? = null
    private lateinit var session: LiveSession<String>
    private lateinit var hands: Hands
    private var engine = FakePlaybackEngine<Any>()
    private val channels = listOf("Un", "Deux")

    /** The minutes of the programme that were asked for, in turn. */
    private val asked = mutableListOf<Long>()

    @AfterTest
    fun stop() {
        scene?.close()
        scene = null
        session.close()
        scope.cancel()
    }

    private fun opens(width: Int = 400, height: Int = 800, starts: ReplayStarts = ReplayStarts.ANYWHERE, isReplay: Boolean = true, fontScale: Float = 1f, hasLine: Boolean = true) {
        loop = SceneLoop()
        scope = CoroutineScope(SupervisorJob() + loop)
        asked.clear()
        engine = FakePlaybackEngine()
        session = LiveSession(
            scope, engine, MutableStateFlow(channels), "Un",
            replayOf = { _, _, seen ->
                asked += seen.inWholeMinutes
                ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, starts)
            },
        ) { PlaybackItem("http://stream.invalid/live") }
        session.start()
        if (isReplay) session.tuneReplay("Un", LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(3_600)), "Film"))
        scene = ImageComposeScene(width, height, density = Density(1f, fontScale), coroutineContext = loop) {
            UiAppTheme { LiveScreen(session, channels, { it }, { }, about = ABOUT, onZap = { session.zap(it) }) }
        }
        hands = Hands(loop) { scene!! }
        hands.frames()
        if (isReplay && !hasLine) assertTrue(comes({ hands.frames(1) }) { asked.isNotEmpty() && hands.shows(Res.string.live_banner_open) }, "the short banner")
        else if (isReplay) assertTrue(comes({ hands.frames(1) }) { asked.isNotEmpty() && hands.nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) != null } }, "the line of the replay")
    }

    private fun lines() = hands.nodes().filter { SemanticsActions.SetProgress in it.config }

    private fun isAt() = lines().single().config[SemanticsProperties.StateDescription]

    private fun at(position: String) = hands.said(Res.string.movies_position, position, "1:00:00")

    private fun finger(type: PointerEventType, x: Float) {
        val bounds = lines().single().boundsInRoot
        scene!!.sendPointerEvent(type, Offset(bounds.left + bounds.width * x, bounds.center.y), type = PointerType.Touch)
        hands.frames(2)
    }

    /** By small steps, as a finger goes: one that slants is as far from where it started before it is as far along the line. */
    private fun slants(from: Float, to: Float, up: Float) {
        val line = lines().single().boundsInRoot
        val start = Offset(line.left + line.width * from, line.center.y)
        val by = Offset(line.width * (to - from), -up)
        val steps = (by.getDistance() / 4f).toInt()
        scene!!.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch)
        for (step in 1..steps) {
            scene!!.sendPointerEvent(PointerEventType.Move, start + by * (step.toFloat() / steps), type = PointerType.Touch)
            hands.frames(1)
        }
        scene!!.sendPointerEvent(PointerEventType.Release, start + by, type = PointerType.Touch)
        hands.frames(2)
    }

    private fun boundsOf(what: StringResource) = hands.said(what).let { said -> with(hands) { nodes().first { it.says() == said }.boundsInRoot } }

    private fun pass(time: Duration) {
        val began = TimeSource.Monotonic.markNow()
        while (began.elapsedNow() < time) hands.frames(1)
    }

    private fun assertAsked(vararg minutes: Long) {
        comes({ hands.frames(1) }) { asked.size >= minutes.size }
        pass(1.5.seconds)
        assertEquals(minutes.toList(), asked)
    }

    /** Upright, on a tablet and a PC, and on a phone held sideways. */
    @Test
    fun aFingerAlongTheLineAsksOnceWhereItLeavesIt() {
        for ((width, height) in listOf(400 to 800, 360 to 640, 1280 to 800, 740 to 360)) {
            opens(width, height)
            finger(PointerEventType.Press, 0.1f)
            finger(PointerEventType.Move, 0.3f)
            finger(PointerEventType.Move, 0.755f)
            assertEquals(at("45:00"), isAt(), "$width: under the finger already")
            pass(1.5.seconds)
            finger(PointerEventType.Move, 0.505f)
            assertEquals(listOf(0L), asked, "$width: nothing while it goes along")
            finger(PointerEventType.Release, 0.505f)
            assertAsked(0, 30)
            assertFalse(session.touch.value.list, "$width: the line is not a way to the channels")
            stop()
        }
    }

    @Test
    fun aTouchOnTheLineGoesThere() {
        opens()
        finger(PointerEventType.Press, 0.255f)
        finger(PointerEventType.Release, 0.255f)
        assertAsked(0, 15)
    }

    @Test
    fun theButtonsGoByAMinuteAndAskOnceForAll() {
        opens()
        hands.until(Res.string.live_replay_forward)
        repeat(3) { hands.touch(Res.string.live_replay_forward) }
        hands.touch(Res.string.live_replay_back)
        assertEquals(listOf(0L), asked)
        assertAsked(0, 2)
    }

    @Test
    fun aScreenReaderMovesTheLineAndHearsWhereItIs() {
        opens()
        assertEquals(listOf("Film"), lines().single().config[SemanticsProperties.ContentDescription])
        checkNotNull(lines().single().config[SemanticsActions.SetProgress].action)(0.25f)
        hands.frames()
        assertEquals(at("15:00"), isAt())
        assertAsked(0, 15)
    }

    /** At thirty degrees, both ways: the swipes of the drawer count the whole way, and would be there first. */
    @Test
    fun aFingerThatSlantsAlongTheLineDoesNotOpenTheChannels() {
        for ((from, to, minute) in listOf(Triple(0.8f, 0.305f, 18L), Triple(0.2f, 0.705f, 42L))) {
            opens(740, 360)
            slants(from, to, up = abs(to - from) * lines().single().boundsInRoot.width * 0.577f)
            assertFalse(session.touch.value.list, "from $from to $to")
            assertAsked(0, minute)
            stop()
        }
        opens(740, 360)
        slants(0.5f, 0.5f, up = 120f)
        assertFalse(session.touch.value.list, "straight up")
        assertAsked(0)
    }

    /** The minute of the button would be opened under the finger, then the place it leaves the line at. */
    @Test
    fun theLineTakenRightAfterAButtonAsksOnce() {
        opens()
        hands.until(Res.string.live_replay_forward)
        hands.touch(Res.string.live_replay_forward)
        finger(PointerEventType.Press, 0.1f)
        pass(2.seconds)
        assertEquals(listOf(0L), asked, "a finger that is still has not chosen yet")
        finger(PointerEventType.Move, 0.3f)
        finger(PointerEventType.Move, 0.505f)
        pass(1.5.seconds)
        finger(PointerEventType.Release, 0.505f)
        assertAsked(0, 30)
    }

    /** On a phone held sideways, as elsewhere: the button that tries again is above the line, whole. */
    @Test
    fun afterARefusalAnotherPlaceMayBeAimedAt() {
        for ((height, scale) in listOf(360 to 1f, 360 to 1.3f, 411 to 2f)) {
            opens(740, height, fontScale = scale)
            refusedHalfWay()
            val again = boundsOf(Res.string.data_retry)
            assertTrue(again.height >= 48f && again.bottom <= lines().single().boundsInRoot.top, "$height at $scale: $again over ${lines().single().boundsInRoot}")
            engine.refusal = null
            finger(PointerEventType.Press, 0.255f)
            finger(PointerEventType.Release, 0.255f)
            comes({ hands.frames(1) }) { asked.size == 3 }
            assertEquals(listOf(0L, 30L, 15L), asked)
            stop()
        }
    }

    /** What is left there is for the button. */
    @Test
    fun inTheLargestTextsOfALowWindowTheButtonComesBeforeTheLine() {
        opens(740, 360, fontScale = 2f)
        refusedHalfWay()
        assertEquals(0, lines().size)
        assertTrue(boundsOf(Res.string.data_retry).let { it.height >= 48f && it.bottom <= 360f })
    }

    private fun refusedHalfWay() {
        engine.refusal = PlaybackError.NETWORK
        engine.refusalStatus = 403
        session.moves.moveToPercent(50)
        hands.until(Res.string.data_retry)
    }

    /** On a low phone in the largest texts, where the banner is a short one: they are on it, and what there is to say is in the whole one. */
    @Test
    fun thePauseAndTheWholeScreenStayUnderAReplayThatSaysWhyItCannotBeMovedIn() {
        opens(360, 500, ReplayStarts.AT_THE_BEGINNING, fontScale = 2f, hasLine = false)
        for (button in listOf(Res.string.live_pause_action, Res.string.live_fullscreen)) {
            val bounds = boundsOf(button)
            assertTrue(bounds.height >= 48f && bounds.bottom <= 500f, "$bounds")
        }
        hands.touch(Res.string.live_banner_open)
        hands.until(Res.string.live_replay_cannot_move)
        hands.touch(Res.string.live_banner_fold)
        hands.touch(Res.string.live_pause_action)
        assertTrue(session.state.value.paused)
    }

    /** It says so, and no finger nor key asks it for anything. */
    @Test
    fun aReplayThatOnlyPlaysWholeSaysWhyItCannotBeMovedIn() {
        opens(starts = ReplayStarts.AT_THE_BEGINNING)
        hands.until(Res.string.live_replay_cannot_move)
        assertEquals(0, lines().size)
        assertFalse(hands.shows(Res.string.live_replay_back) || hands.shows(Res.string.live_replay_forward))
        assertFalse(session.takesReplayKey(Key.DirectionRight, isHeld = false))
        assertAsked(0)
    }

    /** No second is shown where the provider knows of none. */
    @Test
    fun aReplayThatStartsOnAMinuteIsShownByMinutes() {
        opens(starts = ReplayStarts.ON_THE_MINUTE)
        session.moves.moveToPercent(50)
        hands.frames()
        assertTrue(Regex("\\D*30\\D+1\\D+\\d+\\D*").matches(isAt()), isAt())
        assertFalse(hands.shows("30:00"))
    }

    /** The whole of what it had: the ways to its neighbours, and no line to touch. */
    @Test
    fun aLiveKeepsItsControlsAndItsKeys() {
        opens(isReplay = false)
        hands.until(Res.string.live_next_channel)
        assertEquals(0, lines().size)
        assertFalse(hands.shows(Res.string.live_replay_back) || hands.shows(Res.string.live_replay_forward))
        val keys = listOf(Key.DirectionLeft, Key.DirectionRight, Key.Spacebar, Key.MediaPlayPause, Key.MediaPause, Key.MediaFastForward)
        assertEquals(emptyList(), keys.filter { session.takesReplayKey(it, isHeld = false) })
        assertFalse(session.state.value.paused)
        hands.touch(Res.string.live_next_channel)
        assertEquals("Deux", session.state.value.channel)
    }

    @Test
    fun theKeysOfAMovieMoveAReplayAndShowItsControls() {
        opens(1280, 800)
        session.touched(Touch.ENTER_FULLSCREEN)
        hands.frames()
        assertFalse(session.touch.value.controls)
        assertTrue(session.takesReplayKey(Key.DirectionRight, isHeld = false))
        assertTrue(session.takesReplayKey(Key.MediaFastForward, isHeld = false))
        assertTrue(session.takesReplayKey(Key.DirectionLeft, isHeld = false))
        assertTrue(session.touch.value.controls)
        assertAsked(0, 1)
        session.takesReplayKey(Key.MediaPause, isHeld = false)
        session.takesReplayKey(Key.MediaPause, isHeld = false)
        assertTrue(session.state.value.paused, "it only pauses")
        session.takesReplayKey(Key.MediaPlay, isHeld = false)
        session.takesReplayKey(Key.MediaPlay, isHeld = false)
        assertFalse(session.state.value.paused, "it only plays")
        session.takesReplayKey(Key.Spacebar, isHeld = false)
        session.takesReplayKey(Key.Spacebar, isHeld = true)
        assertTrue(session.state.value.paused, "a key held does it once")
    }

    /** On a tablet with a keyboard, and on a phone held sideways: no button is there to have the keyboard. */
    @Test
    fun theKeysAreHeardWithoutControls() {
        for ((width, height) in listOf(1280 to 800, 740 to 360)) {
            opens(width, height)
            session.touched(Touch.ENTER_FULLSCREEN)
            session.touched(Touch.CONTROLS_TIMEOUT)
            hands.frames()
            assertFalse(session.touch.value.controls)
            hands.press(Key.DirectionRight)
            assertTrue(session.touch.value.controls, "$width: where it goes is shown")
            assertAsked(0, 1)
            session.touched(Touch.CONTROLS_TIMEOUT)
            hands.frames()
            hands.press(Key.MediaPause)
            assertTrue(session.state.value.paused, "$width: and again once they are gone")
            stop()
        }
    }

    /** Under the drawer of a phone held sideways, the keys are those of the list. */
    @Test
    fun theChannelsOverThePictureKeepTheirKeys() {
        opens(740, 360)
        session.touched(Touch.OPEN_LIST)
        assertFalse(session.takesReplayKey(Key.DirectionRight, isHeld = false))
    }

    /** They would go from under the finger. */
    @Test
    fun theControlsOfAWholePictureStayWhileAFingerIsOnTheLine() {
        opens(1280, 800)
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.TAP)
        hands.frames()
        finger(PointerEventType.Press, 0.1f)
        finger(PointerEventType.Move, 0.3f)
        pass(5.seconds)
        assertTrue(session.touch.value.controls)
        finger(PointerEventType.Release, 0.3f)
        assertTrue(comes({ hands.frames(1) }) { !session.touch.value.controls }, "then they go as ever")
    }
}
