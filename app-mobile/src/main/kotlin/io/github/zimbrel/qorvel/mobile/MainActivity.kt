package io.github.zimbrel.qorvel.mobile

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.zimbrel.qorvel.ui.UiAppTheme

/**
 * The one screen of the app. In front from [onStart] to [onStop]: behind another app, what plays stops and nothing is asked of a provider. In
 * the small window of the system it is still started, only paused: what plays goes on, until the window is closed or the screen goes off.
 * The data and the engine belong to the application, not to this activity: one made anew finds them as they were.
 */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as MobileApplication).graph
    private lateinit var smallWindow: SmallWindow
    private val leaves = ::leave

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        // The app is dark whatever the theme of the system: the signs of its bars are light. The keyboard is told as an inset then.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        smallWindow = SmallWindow(this, graph::asked)
        graph.leave = leaves
        addOnUserLeaveHintListener(smallWindow::onUserLeaves)
        addOnPictureInPictureModeChangedListener { graph.inSmallWindow(it.isInPictureInPictureMode) }
        setContent { UiAppTheme { DeviceFormats(graph.inFront) { MobileRoot(graph, smallWindow) } } }
    }

    override fun onStart() {
        super.onStart()
        smallWindow.start()
        // Told only of its changes: an activity made anew in the small window, or back once it was closed, reads it here.
        graph.inSmallWindow(isInPictureInPictureMode)
        graph.inFront(true)
    }

    override fun onStop() {
        graph.inFront(false)
        smallWindow.stop()
        super.onStop()
    }

    override fun onDestroy() {
        // The graph outlives it, and may be another activity's by now.
        if (graph.leave === leaves) graph.leave = {}
        super.onDestroy()
    }

    private fun leave() {
        smallWindow.refuse()
        if (isInPictureInPictureMode) {
            // The system may take its time to stop an activity that finishes: the channel does not wait for it.
            graph.inFront(false)
            finish()
        } else {
            moveTaskToBack(true)
        }
    }
}
