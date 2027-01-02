package io.github.zimbrel.qorvel.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import java.awt.Color
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Toolkit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.UIManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Nothing of the data folder is opened before it is known to be for this process alone. */
fun main() {
    when (val launch = OnlyInstance.take(DataFolder.current())) {
        is Launch.First -> {
            val build = BuildDate.read()
            val crashes = DesktopCrashes(launch.instance.folder, build.version).also { it.install() }
            // The windows are named after the class that began the thread which first asks for this: another than this one, and the desktop does
            // not tie them to the entry of the menu.
            Toolkit.getDefaultToolkit()
            DesktopEngines.load()
            val warn = { it: String -> System.err.println("qorvel: $it") }
            val engines = DesktopEngines(warn)
            val session = DesktopSession(launch.instance, build, warn, keyring = systemKeyring(), engineIn = engines::make).also { crashes.session = it }
            val sleep = ComputerSleep(onSleep = { onTheWindows { session.asleep(true) } }, onWake = { onTheWindows { session.asleep(false) } })
            showTheApp(launch.instance, session)
            sleep.close()
            awaitTheEnd(session, engines)
            endProcess()
        }
        Launch.Shown -> Unit
        Launch.Unanswered, Launch.Impossible -> {
            System.err.println("qorvel: not opened: $launch")
            sayItDoesNotOpen()
        }
    }
}

/** What the process waits for once [session] is closed, though not for ever: where a movie stopped to be written, and the engine to be gone. */
internal fun awaitTheEnd(session: DesktopSession, engines: DesktopEngines, writtenWithin: Duration = WRITTEN_WITHIN) {
    session.awaitWrites(writtenWithin)
    // Its native part still ends: the process going under it could fall on it. Past this, it goes all the same.
    engines.awaitEnd(ENGINE_ENDS_WITHIN)
}

private val ENGINE_ENDS_WITHIN = 3.seconds
private val WRITTEN_WITHIN = 3.seconds

/** Less than a computer waits before it sleeps all the same. */
private val TOLD_WITHIN = 3.seconds

/** Runs [action] on the thread of the windows, and waits for it, but not for ever: that thread may be waiting for something too. */
private fun onTheWindows(action: () -> Unit) {
    val done = CountDownLatch(1)
    EventQueue.invokeLater {
        try {
            action()
        } finally {
            done.countDown()
        }
    }
    done.await(TOLD_WITHIN.inWholeMilliseconds, TimeUnit.MILLISECONDS)
}

/** The window over [session], which it closes; returns once it is gone. */
internal fun showTheApp(instance: OnlyInstance, session: DesktopSession) {
    // What shows of a window that grows, before the app is drawn there: a light grey if nothing is said before it is made.
    UIManager.put("control", Color(CadranColors.Night.toArgb()))
    val back = DesktopBack()
    var answers: AutoCloseable? = null
    application(exitProcessOnExit = false) {
        // A screen may have gone since, or be smaller.
        val start = remember { session.windowMemory.load().seenOn(screens()) }
        val state = rememberWindowState(size = DpSize(start.width.dp, start.height.dp))
        val placed = remember { start.giveTo(state); PlacedWindow(state, start) }
        Window(
            onCloseRequest = {
                // A launch made from now on waits for the end of this one, and opens.
                answers?.close()
                // Closing the window ends everything: the refreshes, the requests, the threads.
                session.windowMemory.save(placed.kept)
                session.close()
                exitApplication()
            },
            // Whatever the key does, somebody is there.
            onPreviewKeyEvent = { session.playing.touches.touch(); false },
            state = state,
            title = "QorveL",
            icon = remember { BitmapPainter(windowIcon()) },
        ) {
            window.minimumSize = Dimension(WindowMemory.MIN_WIDTH, WindowMemory.MIN_HEIGHT)
            LaunchedEffect(Unit) { answers = withContext(Dispatchers.IO) { instance.answer { bringToFront(window) } } }
            LaunchedEffect(Unit) { session.data.open() }
            LaunchedEffect(state.isMinimized) { session.inFront(!state.isMinimized) }
            LaunchedEffect(Unit) { placed.follow() }
            // The system may take the window out of the fullscreen by itself.
            LaunchedEffect(state.placement) { if (state.placement != WindowPlacement.Fullscreen && !state.isMinimized) session.playing.leaveFullscreen() }
            DesktopRoot(session, back, placed::showFullscreen)
        }
    }
}

/** Java shows its own if none is given. */
private fun windowIcon() = checkNotNull(DesktopSession::class.java.getResourceAsStream("/qorvel.png")).use { it.readBytes() }.decodeToImageBitmap()
