package io.github.zimbrel.qorvel.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.zimbrel.qorvel.ui.UiAppTheme

/**
 * The one screen of the app. In front from [onStart] to [onStop]: behind another app, what plays stops and nothing is asked of a provider.
 * The data and the engine belong to the application, not to this activity: one made anew finds them as they were.
 */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as MobileApplication).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        graph.leave = { moveTaskToBack(true) }
        setContent { UiAppTheme { DeviceFormats(graph.inFront) { MobileRoot(graph) } } }
    }

    override fun onStart() {
        super.onStart()
        graph.inFront(true)
    }

    override fun onStop() {
        graph.inFront(false)
        super.onStop()
    }
}
