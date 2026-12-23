package io.github.zimbrel.qorvel.mobile

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        smallWindow = SmallWindow(this, graph::asked)
        graph.leave = ::leave
        addOnUserLeaveHintListener(smallWindow::onUserLeaves)
        addOnPictureInPictureModeChangedListener { graph.inSmallWindow(it.isInPictureInPictureMode) }
        setContent {
            HiddenFromRecents()
            UiAppTheme { DeviceFormats(graph.inFront) { MobileRoot(graph, smallWindow) } }
        }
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

    /** Each touch of the window, and each key: before anything else hears of it. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        graph.touches.touch()
    }

    /**
     * The recent apps show no picture of what the PIN opened, for as long as it is on the screen: once the app is back and it is gone, they do
     * again. Before Android 13 only a secure window does that, of which no screenshot is taken either.
     */
    @Composable
    private fun HiddenFromRecents() {
        val isHidden by graph.showsWhatThePinOpened.collectAsState()
        val front by graph.inFront.collectAsState()
        SideEffect {
            when {
                // What is on the screen as the app is left stays there until it is back.
                !isHidden && !front -> Unit
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> setRecentsScreenshotEnabled(!isHidden)
                isHidden -> window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else -> window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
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
