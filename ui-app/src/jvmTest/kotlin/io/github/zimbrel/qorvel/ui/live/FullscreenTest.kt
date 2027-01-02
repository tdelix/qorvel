package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The fullscreen in the frame of the app, and the way back from it, over a simulated engine. */
@OptIn(ExperimentalComposeUiApi::class)
class FullscreenTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val names = listOf("Un", "Deux", "Trois")
    private val session = LiveSession(scope, engine, MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/live") }

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
    }

    @Test
    fun thePictureFillsAPhoneHeldUpright() = fills(360, 640)

    @Test
    fun thePictureFillsAPhoneHeldSideways() = fills(640, 360)

    @Test
    fun thePictureFillsATablet() = fills(1280, 800)

    /** The whole window in fullscreen, its place of before after Back; one picture and one stream all along. */
    private fun fills(width: Int, height: Int) {
        var size = IntSize.Zero
        var made = 0
        session.start()
        runBlocking { delay(300) }
        val scene = ImageComposeScene(width, height, density = Density(1f)) {
            UiAppTheme {
                val touch by session.touch.collectAsState()
                MainFrame(MainEntry.TV, {}, isFullscreen = touch.fullscreen) {
                    LiveScreen(session, names, { it }, { modifier ->
                        DisposableEffect(Unit) { made++; onDispose { } }
                        Box(modifier.onSizeChanged { size = it })
                    })
                }
            }
        }
        try {
            var nanos = 0L
            fun settle() = repeat(10) { Thread.sleep(20); nanos += 16_000_000; scene.render(nanos).close() }
            settle()
            val before = size
            assertTrue(before.width < width || before.height < height, "$before")
            session.touched(Touch.ENTER_FULLSCREEN)
            settle()
            assertEquals(IntSize(width, height), size)
            assertFalse(session.back(HeldChannelList()))
            settle()
            assertEquals(before, size, "the screen of before is back")
            assertEquals(1, made, "the picture was made once")
            assertEquals(1, engine.preparations, "the stream was opened once")
        } finally {
            scene.close()
        }
    }

    /** The menu goes from under the content to beside it, and back: the content is moved, not made again. */
    @Test
    fun turnedTheContentStaysTheSameOne() {
        var window by mutableStateOf(WindowSizeClass.of(360f, 740f))
        var size = IntSize.Zero
        var made = 0
        var gone = 0
        val scene = ImageComposeScene(740, 740, density = Density(1f)) {
            UiAppTheme {
                MainFrame(MainEntry.SEARCH, {}, reduced = { ReducedBar("Un", {}) }, sizeClass = window) {
                    DisposableEffect(Unit) { made++; onDispose { gone++ } }
                    Box(Modifier.fillMaxSize().onSizeChanged { size = it })
                }
            }
        }
        try {
            var nanos = 0L
            fun settle() = repeat(3) { nanos += 16_000_000; scene.render(nanos).close() }
            settle()
            assertEquals(740, size.width, "the menu is under it")
            window = WindowSizeClass.of(740f, 360f)
            settle()
            assertTrue(size.width in 400..700, "the menu is beside it: $size")
            window = WindowSizeClass.of(360f, 740f)
            settle()
            assertEquals(740, size.width)
            assertEquals(1 to 0, made to gone)
        } finally {
            scene.close()
        }
    }

    /**
     * The small window of the system is short: the menu leaves the bottom as the guide comes down to its picture, which it takes out of a layout
     * composed on its own. Such a layout has it made again on the way back; a composition broken by the move fails there, or as it closes.
     */
    @Test
    fun aPictureMovedInsideTheContentAsTheMenuMovesIsThereOnce() {
        var window by mutableStateOf(WindowSizeClass.of(411f, 891f))
        var alone by mutableStateOf(false)
        var made = 0
        var gone = 0
        val scene = ImageComposeScene(740, 740, density = Density(1f)) {
            UiAppTheme {
                MainFrame(MainEntry.GUIDE, {}, sizeClass = window, isFullscreen = alone) {
                    val picture = remember {
                        movableContentOf { m: Modifier ->
                            DisposableEffect(Unit) { made++; onDispose { gone++ } }
                            Box(m)
                        }
                    }
                    if (alone) Box(Modifier.fillMaxSize()) { picture(Modifier.fillMaxSize()) }
                    else BoxWithConstraints(Modifier.fillMaxSize()) { Column { Row { picture(Modifier.size(100.dp)) } } }
                }
            }
        }
        try {
            var nanos = 0L
            fun settle() = repeat(3) { nanos += 16_000_000; scene.render(nanos).close() }
            settle()
            repeat(2) {
                window = WindowSizeClass.of(140f, 180f)
                alone = true
                settle()
                assertEquals(1, made - gone, "alone")
                window = WindowSizeClass.of(411f, 891f)
                alone = false
                settle()
                assertEquals(1, made - gone, "back in the guide")
            }
        } catch (e: Throwable) {
            // A composition that failed fails again as it closes: the first error is the one to read.
            runCatching { scene.close() }
            throw e
        }
        scene.close()
    }

    @Test
    fun backLeavesTheFullscreenThenPutsTheProgrammesAwayThenLeaves() {
        val list = HeldChannelList(ChannelListState(open = "g", programmesOf = Channel("s", "1")))
        session.touched(Touch.ENTER_FULLSCREEN)
        assertFalse(session.back(list))
        assertFalse(session.touch.value.fullscreen)
        assertTrue(list.state.programmesOf != null, "the programmes were under the fullscreen: they are back with the screen")
        assertFalse(session.back(list), "the programmes are put away before the app is left")
        assertEquals(ChannelListState(open = "g"), list.state)
        assertTrue(session.back(list))
    }

    @Test
    fun backPutsTheHiddenItemsAwayBeforeTheProgrammesUnderThem() {
        val list = HeldChannelList(ChannelListState(open = "g", programmesOf = Channel("s", "1"))).also { it.showsHidden = true; it.hiddenTicks.value = emptySet() }
        assertFalse(session.back(list))
        assertTrue(list.showsHidden && list.hiddenTicks.value == null, "what is ticked first")
        assertFalse(session.back(list))
        assertFalse(list.showsHidden)
        assertTrue(list.state.programmesOf != null)
    }
}
