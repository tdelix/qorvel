package io.github.zimbrel.qorvel.mobile

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import io.github.zimbrel.qorvel.ui.KeepInterface

/**
 * The one screen of the app. In front from [onStart] to [onStop]: behind another app, what plays stops and nothing is asked of a provider. In
 * the small window of the system it is still started, only paused: what plays goes on, until the window is closed or the screen goes off.
 * The data and the engine belong to the application, not to this activity: one made anew finds them as they were.
 */
class MainActivity : ComponentActivity(), InterfaceScreen {
    private val app get() = application as MobileApp
    private val graph get() = checkNotNull(app.mobileGraph)
    private lateinit var smallWindow: SmallWindow
    private val leaving: () -> Unit = ::leave
    private var isRestarting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        // The app is dark whatever the theme of the system: the signs of its bars are light. The keyboard is told as an inset then.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (app.mobileGraph == null) {
            // Made again by the system, which had ended the process, after the app went back to the interface of the TV.
            app.openEntry(this)
            finish()
            return
        }
        // Opened, not made again after a change of the device; the one the system makes again in a new process is opened all the same.
        if (savedInstanceState == null || graph.who.isAsked.value == null) graph.who.opened()
        if (savedInstanceState == null) graph.start.opened()
        smallWindow = SmallWindow(this, graph::pauseOrPlay)
        graph.leave = leaving
        addOnUserLeaveHintListener(smallWindow::onUserLeaves)
        addOnPictureInPictureModeChangedListener { graph.inSmallWindow(it.isInPictureInPictureMode) }
        setContent {
            HiddenFromRecents()
            LookOfTheViewer(graph, this) {
                val asked = app.interfaceQuestion?.takeIf { it.isOpen }
                MobileRoot(graph, smallWindow, startsOnAppearance = asked != null, isCovered = asked != null)
                asked?.let { KeepInterface(it) }
            }
        }
    }

    override fun interfaceKept() {
        if (!isRestarting && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) graph.cameInFront(this)
    }

    override fun restart() {
        if (isRestarting) return
        isRestarting = true
        smallWindow.refuse()
        graph.wentBehind(this)
        // Nothing is left to touch meanwhile.
        setContent {}
        app.restart(this)
    }

    override fun onStart() {
        super.onStart()
        smallWindow.start()
        // Told only of its changes: an activity made anew in the small window, or back once it was closed, reads it here.
        graph.inSmallWindow(isInPictureInPictureMode)
        // The window may have closed on it.
        if (!isFinishing && !isRestarting && app.interfaceQuestion?.isOpen != true) graph.cameInFront(this)
    }

    override fun onStop() {
        graph.wentBehind(this)
        smallWindow.stop()
        super.onStop()
    }

    override fun onDestroy() {
        // The next activity may have taken its place already.
        app.mobileGraph?.let { if (it.leave === leaving) it.leave = {} }
        super.onDestroy()
    }

    /** Each touch of the window, and each key: before anything else hears of it. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        graph.touches.touch()
    }

    /** No menu of the system: Android 7 opens an empty one at the second press of a Menu key, a window that nobody sees and that takes a touch. */
    override fun onCreatePanelMenu(featureId: Int, menu: Menu): Boolean = false

    /**
     * The recent apps show no picture of what the PIN opened, for as long as it is on the screen: once the app is back and it is gone, they do
     * again. Before Android 13 only a secure window does that, of which no screenshot is taken either.
     */
    @Composable
    private fun HiddenFromRecents() {
        val isHidden = graph.showsWhatThePinOpened.collectAsState().value
        val front = graph.inFront.collectAsState().value
        // No picture at all is taken of the words and of the codes of the vault, screenshots included.
        val isSecret = graph.data.hidesFromPictures.collectAsState().value
        SideEffect {
            when {
                // What is on the screen as the app is left stays there until it is back.
                !isHidden && !front -> Unit
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> setRecentsScreenshotEnabled(!isHidden)
            }
            when {
                isSecret || isHidden && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                !front -> Unit
                else -> window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    private fun leave() {
        smallWindow.refuse()
        if (isInPictureInPictureMode) {
            // The system may take its time to stop an activity that finishes: the channel does not wait for it.
            graph.wentBehind(this)
            finish()
        } else if (!moveTaskToBack(true)) {
            // Pinned to the screen, the app stays: its window may open again once it no longer is.
            smallWindow.allow()
            graph.leftOnTheScreen()
        }
    }
}
