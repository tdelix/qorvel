package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** The live screen of a phone held sideways, under a finger: the whole picture, and the channels in a drawer over it. */
@OptIn(ExperimentalComposeUiApi::class)
class LiveSidewaysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val names = listOf("Un", "Deux", "Trois")
    private val session = LiveSession(scope, engine, MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/$it") }
    private var sizeClass by mutableStateOf(SIDEWAYS)
    private var listAlone by mutableStateOf(false)
    private var isTouched by mutableStateOf(true)
    private var fontScale by mutableStateOf(1f)
    private var about by mutableStateOf(LiveAbout())
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var picture = IntSize.Zero
    private var list = IntSize.Zero
    private var pictures = 0
    private var picturesMade = 0
    private var lists = 0
    private val loop = SceneLoop()
    private var nanos = 0L

    private val scene by lazy {
        ImageComposeScene(WIDTH, HEIGHT, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(1f, fontScale)) { UiAppTheme {
                LiveScreen(session, names, { it }, { m ->
                    DisposableEffect(Unit) { pictures++; picturesMade++; onDispose { pictures-- } }
                    Box(m.onSizeChanged { picture = it })
                }, sizeClass = sizeClass, menu = LiveMenu(MainEntry.entries) {}, listAlone = listAlone, isTouched = isTouched, about = about, onZap = { session.zap(it) }, list = { m ->
                    DisposableEffect(Unit) { lists++; onDispose { lists-- } }
                    Box(m.fillMaxSize().onSizeChanged { list = it })
                })
            } }
        }
    }

    @AfterTest
    fun stop() {
        scene.close()
        session.close()
        scope.cancel()
    }

    private fun settle() = repeat(12) { Thread.sleep(10); frame() }

    private fun frame() {
        loop.run()
        nanos += 16_000_000
        scene.render(nanos).close()
        loop.run()
    }

    private fun event(type: PointerEventType, at: Offset) {
        scene.sendPointerEvent(type, at, timeMillis = nanos / 1_000_000, type = PointerType.Touch)
        frame()
    }

    private fun tap(x: Float, y: Float) {
        event(PointerEventType.Press, Offset(x, y))
        event(PointerEventType.Release, Offset(x, y))
        settle()
    }

    private fun drag(from: Offset, by: Offset) {
        event(PointerEventType.Press, from)
        repeat(10) { event(PointerEventType.Move, from + by * ((it + 1) / 10f)) }
        event(PointerEventType.Release, from + by)
        settle()
    }

    private val isOpen get() = session.touch.value.list

    private fun opened() {
        session.start()
        settle()
        session.touched(Touch.OPEN_LIST)
        settle()
        assertTrue(isOpen)
    }

    @Test
    fun thePictureHasTheWholeWindowAndTheListIsAway() {
        settle()
        assertEquals(IntSize(WIDTH, HEIGHT), picture)
        assertEquals(0, lists)
    }

    @Test
    fun aTouchShowsTheControlsOrTakesThemAway() {
        settle()
        assertTrue(session.touch.value.controls)
        tap(300f, 100f)
        assertFalse(session.touch.value.controls)
        tap(300f, 100f)
        assertTrue(session.touch.value.controls)
    }

    @Test
    fun theControlsGoByThemselvesWhileItPlays() {
        session.start()
        settle()
        assertTrue(comes({ Thread.sleep(10); frame() }) { !session.touch.value.controls })
    }

    @Test
    fun aSwipeToTheLeftOrUpOpensTheListAndNeverZaps() {
        settle()
        for (by in listOf(Offset(-150f, 0f), Offset(0f, -150f))) {
            drag(Offset(400f, 250f), by)
            assertTrue(isOpen, "$by")
            assertEquals(1, lists)
            assertEquals(330, list.width)
            assertEquals(IntSize(WIDTH, HEIGHT), picture, "the picture goes on behind")
            drag(Offset(100f, 100f), Offset(150f, 0f))
            assertFalse(isOpen, "closed by a swipe to the right")
            assertEquals(0, lists)
        }
        assertEquals("Deux", session.state.value.channel)
    }

    @Test
    fun aSwipeToTheRightOrTooShortDoesNothing() {
        settle()
        val before = session.touch.value
        for (by in listOf(Offset(150f, 0f), Offset(0f, 150f), Offset(-50f, 0f))) drag(Offset(300f, 100f), by)
        assertEquals(before, session.touch.value)
        assertEquals("Deux", session.state.value.channel)
    }

    /** The gestures of the system start there: Back from both sides, the way home from the bottom. */
    @Test
    fun aSwipeFromAnEdgeIsLeftToTheSystem() {
        settle()
        drag(Offset(WIDTH - 8f, 150f), Offset(-200f, 0f))
        assertFalse(isOpen, "Back from the right")
        drag(Offset(300f, HEIGHT - 6f), Offset(0f, -200f))
        assertFalse(isOpen, "the way home")
        opened()
        drag(Offset(8f, 150f), Offset(200f, 0f))
        assertTrue(isOpen, "Back from the left, which the system does")
    }

    @Test
    fun theDrawerClosesByATouchOnThePictureASwipeOverItAndTheChoiceOfAChannel() {
        opened()
        tap(100f, 100f)
        assertFalse(isOpen)
        assertFalse(session.touch.value.controls)
        opened()
        drag(Offset(500f, 200f), Offset(150f, 0f))
        assertFalse(isOpen, "a swipe over the drawer")
        opened()
        session.tune("Trois")
        settle()
        assertFalse(isOpen, "a channel is chosen")
        assertEquals(0, lists)
    }

    /** The buttons over the middle of the picture, in the order of the reading. */
    private fun controls() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        .filter { node -> node.config.getOrNull(SemanticsProperties.Role) == Role.Button && node.boundsInRoot.width == 64f }

    private fun shown() {
        session.start()
        settle()
        assertTrue(session.touch.value.controls)
    }

    @Test
    fun thePauseAndTheNeighboursAreUnderTheThumbsAtTheMiddleOfThePicture() {
        shown()
        val (previous, pause, next) = controls().map { it.boundsInRoot }
        assertEquals(Offset(WIDTH / 2f, HEIGHT / 2f), pause.center)
        tap(next.center.x, next.center.y)
        assertEquals("Trois", session.state.value.channel)
        tap(previous.center.x, previous.center.y)
        assertEquals("Deux", session.state.value.channel)
        tap(pause.center.x, pause.center.y)
        assertTrue(session.state.value.paused)
        assertTrue(session.touch.value.controls, "a button is not the picture")
        tap(pause.center.x, pause.center.y)
        assertFalse(session.state.value.paused)
        tap((pause.center.x + next.center.x) / 2, 40f)
        assertFalse(session.touch.value.controls, "the picture around them takes the controls away")
        assertEquals(0, controls().size)
    }

    @Test
    fun aSwipeThatStartsOnAButtonOfTheMiddleOpensTheDrawer() {
        shown()
        drag(controls().last().boundsInRoot.center, Offset(-150f, 0f))
        assertTrue(isOpen)
        assertEquals("Deux", session.state.value.channel)
        assertEquals(0, controls().size, "they are not over the drawer")
    }

    /** What plays is told in more room there. */
    @Test
    fun inTheLargestTextsTheMiddleIsAboveWhatIsAtTheBottom() {
        about = ABOUT
        fontScale = 2f
        shown()
        val said = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
        assertTrue(said.isNotEmpty())
        val top = said.minOf { it.boundsInRoot.top }
        controls().also { assertEquals(3, it.size) }.forEach { assertTrue(it.boundsInRoot.bottom <= top && it.boundsInRoot.top >= 0f, "${it.boundsInRoot} over what begins at $top") }
    }

    /** A programme that does not play says why at the middle, with buttons of its own. */
    @Test
    fun aMessageWithButtonsHasTheMiddle() {
        engine.refusal = PlaybackError.FORMAT
        shown()
        assertTrue(session.playback.value is LivePlayback.Failed)
        assertEquals(0, controls().size)
    }

    @Test
    fun aComputerKeepsThemAtTheBottom() {
        isTouched = false
        shown()
        assertEquals(0, controls().size)
    }

    @Test
    fun theDrawerIsAtTheEndOfTheReading() {
        direction = LayoutDirection.Rtl
        settle()
        drag(Offset(300f, 150f), Offset(150f, 0f))
        assertTrue(isOpen, "mirrored")
        tap(600f, 100f)
        assertFalse(isOpen, "the picture is at the right")
    }

    @Test
    fun theTurnKeepsThePictureAndTheStreamAndPutsTheDrawerAway() {
        opened()
        sizeClass = UPRIGHT
        scene.constraints = Constraints(maxWidth = HEIGHT, maxHeight = WIDTH)
        settle()
        assertFalse(isOpen)
        assertEquals(1, lists, "the list is under the picture")
        assertEquals(IntSize(HEIGHT, 203), picture)
        sizeClass = SIDEWAYS
        scene.constraints = Constraints(maxWidth = WIDTH, maxHeight = HEIGHT)
        settle()
        assertEquals(IntSize(WIDTH, HEIGHT), picture)
        assertFalse(isOpen)
        assertEquals(1, picturesMade, "the picture was moved, not made again")
        assertEquals(1, engine.preparations, "the stream was opened once")
    }

    @Test
    fun uprightASwipeAlongThePictureDoesNothing() {
        sizeClass = UPRIGHT
        settle()
        for (fullscreen in listOf(false, true)) {
            if (fullscreen) session.touched(Touch.ENTER_FULLSCREEN)
            settle()
            val before = session.touch.value
            for (by in listOf(-150f, 150f)) {
                drag(Offset(400f, 60f), Offset(by, 0f))
                assertEquals("Deux", session.state.value.channel)
                assertEquals(before, session.touch.value)
            }
        }
    }

    @Test
    fun whileTheListIsArrangedItIsAloneAndTheStreamGoesOn() {
        session.start()
        settle()
        listAlone = true
        settle()
        assertEquals(0, pictures)
        assertEquals(IntSize(WIDTH, HEIGHT), list)
        assertEquals(1, engine.preparations)
        sizeClass = WindowSizeClass.of(900f, 740f)
        settle()
        assertEquals(1, pictures, "where there is room, the picture stays beside the list")
    }

    @Test
    fun backClosesWhatTheDrawerShowsThenTheDrawerThenLeaves() {
        val held = HeldChannelList(ChannelListState(open = "g", programmesOf = Channel("s", "1"))).also { it.showsHidden = true }
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.OPEN_LIST)
        assertFalse(session.back(held, isSideways = true))
        assertFalse(held.showsHidden)
        assertFalse(session.back(held, isSideways = true))
        assertEquals(null, held.state.programmesOf)
        assertTrue(isOpen)
        assertFalse(session.back(held, isSideways = true))
        assertFalse(isOpen)
        assertTrue(session.back(held, isSideways = true), "sideways there is no fullscreen to leave")
        assertTrue(session.touch.value.fullscreen, "it is there again once the phone is upright")
    }

    /** The list is then in place of the picture, whatever was asked for upright and whether the drawer is open or not. */
    @Test
    fun backPutsAwayWhatIsArrangedBeforeAnythingElse() {
        val held = HeldChannelList(ChannelListState(open = "g")).also { it.selection = ListSelection(setOf(Channel("s", "1"))) }
        session.touched(Touch.ENTER_FULLSCREEN)
        assertFalse(session.back(held, isSideways = true))
        assertFalse(held.isArranging)
        assertTrue(session.touch.value.fullscreen)
        assertTrue(session.back(held, isSideways = true))
    }

    @Test
    fun backLeavesAtOnceWhenWhatIsOpenInTheListIsNotShown() {
        val held = HeldChannelList(ChannelListState(open = "g", programmesOf = Channel("s", "1")))
        assertTrue(session.back(held, isSideways = true))
        assertTrue(held.state.programmesOf != null)
    }

    private companion object {
        const val WIDTH = 740
        const val HEIGHT = 360
        val SIDEWAYS = WindowSizeClass.of(740f, 360f)
        val UPRIGHT = WindowSizeClass.of(360f, 740f)
    }
}
