package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.WindowPlacement
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.mpv.FakeMpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.mpv.nativeCore
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume

/** The window itself on a virtual screen, in a process of its own: skipped where there is no such screen, or nothing that manages its windows. */
class DesktopWindowTest {
    private val folder: Path = Files.createTempDirectory("desktop-window")

    @AfterTest
    fun stop() {
        folder.toFile().deleteRecursively()
    }

    private fun run(engine: String, steps: List<String> = WindowProgram.STEPS) {
        val missing = listOf("Xvfb", "xvfb-run", "xauth", "openbox").filter { name ->
            System.getenv("PATH").orEmpty().split(File.pathSeparator).none { File(it, name).canExecute() }
        }
        Assume.assumeTrue("not here: $missing", missing.isEmpty())
        val said = folder.resolve("said").toFile()
        val process = ProcessBuilder(
            "xvfb-run", "-a", "-s", "-screen 0 ${WindowProgram.WIDTH}x${WindowProgram.HEIGHT}x24", "sh", "-c", "openbox & exec \"$0\" \"$@\"",
            Paths.get(System.getProperty("qorvel.windowJava"), "bin", "java").toString(), "-Dskiko.renderApi=SOFTWARE", "-Djava.awt.headless=false", "-Duser.language=fr", "-Duser.country=FR",
            "-Dqorvel.captures=${System.getProperty("qorvel.captures")}", "-cp", System.getProperty("java.class.path"),
            WindowProgram::class.java.name, folder.resolve("data").toString(), engine, steps.joinToString(","),
        ).redirectErrorStream(true).redirectOutput(said).start()
        try {
            assertTrue(process.waitFor(3, TimeUnit.MINUTES), "still there:\n${said.readText()}")
            assertEquals(0, process.exitValue(), said.readText())
            assertEquals(steps, said.readLines().filter { it in WindowProgram.STEPS }, said.readText())
        } finally {
            process.descendants().forEach(ProcessHandle::destroyForcibly)
            process.destroyForcibly()
        }
    }

    @Test
    fun aChannelFollowsTheWindowToItsEnd() = run("simulated")

    /** The process ends by itself, libmpv with it. */
    @Test
    fun aChannelFollowsTheWindowToItsEndWithLibmpv() {
        needsLibmpv()
        run("libmpv")
    }

    /** Its page is drawn until the window is gone: it opens no channel again. */
    @Test
    fun closedAsAChannelPlaysOnItsPageTheWindowLeavesNothingOpen() = run("simulated", WindowProgram.CLOSED_AS_IT_PLAYS)

    @Test
    fun closedAsAChannelPlaysOnItsPageTheWindowLeavesNothingOpenWithLibmpv() {
        needsLibmpv()
        run("libmpv", WindowProgram.CLOSED_AS_IT_PLAYS)
    }

    private fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
}

/** The app in its window, used from outside of it as a viewer does; says each step once it is done. */
object WindowProgram {
    val STEPS = listOf("shown", "resized", "whole screen", "controls over the picture", "back", "minimised", "shown again", "keys", "closed")
    val CLOSED_AS_IT_PLAYS = listOf(STEPS.first(), STEPS.last())

    @JvmStatic
    fun main(args: Array<String>) {
        val (folder, engine, steps) = args
        // What goes on would otherwise keep the process there once a check fails.
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> failure.printStackTrace(); exitProcess(1) }
        val provider = LiveProvider()
        val instance = (OnlyInstance.take(Paths.get(folder)) as Launch.First).instance
        val engines = DesktopEngines { streams, main ->
            MpvPlaybackEngine(streams, main) { if (engine == "libmpv") nativeCore(it) else FakeMpvCore(it).apply { isLasting = true } }
        }
        val session = DesktopSession(instance, BuildDate(Instant.fromEpochSeconds(1_796_083_200), "0.0.15"), engineIn = engines::make)
        runBlocking {
            withTimeout(60_000) {
                session.data.sources.await().add("List", null, SourceSecrets.M3u(provider.list)).also { session.data.importer.await().import(it) }
            }
        }
        thread(isDaemon = true) {
            try {
                Viewer(engine, provider, session).use(isClosedAsItPlays = steps == CLOSED_AS_IT_PLAYS.joinToString(","))
            } catch (e: Throwable) {
                e.printStackTrace()
                exitProcess(1)
            }
        }
        showTheApp(instance, session)
        val playing = session.playing
        check(listOf(playing.live.session, playing.live.engine, playing.movie.session, playing.movie.engine).all { it == null }) { "something plays on" }
        check(engines.awaitEnd(10.seconds)) { "the engine goes on" }
        waitUntil({ "still there: ${provider.openNow()} connections, ${threadsOfEngines()}" }) { provider.openNow() == 0 && threadsOfEngines().isEmpty() }
        if (steps == CLOSED_AS_IT_PLAYS.joinToString(",")) check(provider.channels == listOf("1")) { "opened again: ${provider.asked}" }
        check(provider.most() == 1) { "${provider.most()} at once: ${provider.asked}" }
        println(STEPS.last())
        exitProcess(0)
    }

    private fun threadsOfEngines() = Thread.getAllStackTraces().keys.map { it.name }.filter { it.startsWith("mpv-") || it == "vlc-relay" }

    private fun waitUntil(never: () -> String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!condition()) {
            check(since.elapsedNow() < 20.seconds, never)
            Thread.sleep(50)
        }
    }

    const val WIDTH = 1600
    const val HEIGHT = 1000

    /** One point in 16 is looked at. */
    private const val STEP = 4

    private const val BARE = 0xFFEEEEEE.toInt()

    private class Viewer(private val engine: String, private val provider: LiveProvider, private val session: DesktopSession) {
        private val robot = Robot()

        private fun <T> onUi(block: () -> T): T {
            var result: Result<T>? = null
            EventQueue.invokeAndWait { result = runCatching(block) }
            return result!!.getOrThrow()
        }

        private fun waitFor(what: String, condition: () -> Boolean) {
            waitUntil({ capture("never"); "never: $what; ${provider.asked}, ${session.playing.live.session?.playback?.value}" }, condition)
        }

        private fun screen(): BufferedImage = robot.createScreenCapture(Rectangle(0, 0, WIDTH, HEIGHT))

        /** How much of the screen has the picture. */
        private fun picture(): Int = seen(::isRed)

        private fun seen(isIt: (Int) -> Boolean): Int = screen().let { shown -> (0 until HEIGHT step STEP).sumOf { y -> (0 until WIDTH step STEP).count { x -> isIt(shown.getRGB(x, y)) } } }

        /** The most there was at once, during [action], of the grey a window of Java has where nothing is drawn yet: nothing of the app has it. */
        private fun bareDuring(action: () -> Unit): Int {
            val isOver = AtomicBoolean()
            var most = 0
            val watching = thread(isDaemon = true) { while (!isOver.get()) most = maxOf(most, seen { it == BARE }) }
            action()
            isOver.set(true)
            watching.join()
            return most
        }

        private fun done(step: String, name: String? = null) {
            name?.let(::capture)
            println(step)
        }

        private fun capture(name: String) {
            ImageIO.write(screen(), "png", File(System.getProperty("qorvel.captures"), "window-$engine-$name.png").also { it.parentFile.mkdirs() })
        }

        private fun pressF() {
            robot.keyPress(KeyEvent.VK_F)
            robot.keyRelease(KeyEvent.VK_F)
        }

        fun use(isClosedAsItPlays: Boolean) {
            waitFor("the window") { onUi { Window.getWindows().any { it is ComposeWindow && it.isShowing } } }
            val window = onUi { Window.getWindows().filterIsInstance<ComposeWindow>().single() }
            waitFor("the picture") { picture() > 1_000 }
            val first = picture()
            check(onUi { window.iconImages }.isNotEmpty()) { "the icon of Java" }
            done(STEPS[0], "shown")
            if (isClosedAsItPlays) {
                check(onUi { session.playing.live.session?.playback?.value } == LivePlayback.Playing) { "it does not play" }
                return close(window)
            }

            onUi { window.size = Dimension(1400, 900) }
            waitFor("a larger picture") { picture() > first * 5 / 4 }
            val beside = picture()
            done(STEPS[1], "resized")

            onUi { window.toFront(); window.requestFocus() }
            // The window has the keyboard for a moment, then gives it to what draws the app.
            waitFor("the keyboard") { onUi { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner.let { it != null && it !== window } } }
            val bare = bareDuring {
                pressF()
                // The window grows first, and the picture with it a moment later.
                waitFor("the whole screen") { onUi { window.placement } == WindowPlacement.Fullscreen && picture() == HEIGHT / STEP * (HEIGHT / STEP) }
            }
            check(bare < WIDTH / STEP) { "a light band beside the picture as it grows: $bare" }
            val whole = picture()
            done(STEPS[2], "fullscreen")
            robot.mouseMove(800, 400)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            waitFor("the controls") { picture() < whole - 20 }
            done(STEPS[3], "fullscreen-controls")
            pressF()
            waitFor("the window as it was") { onUi { window.placement == WindowPlacement.Floating && window.size == Dimension(1400, 900) } && picture() in 1..beside }
            check(provider.channels == listOf("1")) { "opened again: ${provider.asked}" }
            done(STEPS[4], "back")

            onUi { window.extendedState = Frame.ICONIFIED }
            waitFor("no stream") { provider.openNow() == 0 && onUi { session.playing.live.session } == null }
            Thread.sleep(1_000)
            check(provider.channels == listOf("1")) { "opened behind: ${provider.asked}" }
            done(STEPS[5])
            onUi { window.extendedState = Frame.NORMAL }
            waitFor("it plays again") { onUi { session.playing.live.session?.playback?.value } == LivePlayback.Playing && picture() > 1_000 }
            check(provider.channels == listOf("1", "1")) { "${provider.asked}" }
            done(STEPS[6], "shown-again")

            // Where the keyboard has the question mark, on that of the virtual screen.
            robot.keyPress(KeyEvent.VK_SHIFT)
            robot.keyPress(KeyEvent.VK_SLASH)
            robot.keyRelease(KeyEvent.VK_SLASH)
            robot.keyRelease(KeyEvent.VK_SHIFT)
            waitFor("the page of the keys") { picture() < first / 2 }
            Thread.sleep(1_000)
            check(onUi { session.playing.live.session?.playback?.value } == LivePlayback.Playing) { "it stopped under the page of the keys" }
            done(STEPS[7], "keys")

            close(window)
        }

        private fun close(window: Window) = EventQueue.invokeLater { window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) }
    }
}
