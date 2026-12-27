@file:OptIn(ExperimentalRoborazziApi::class)

package io.github.zimbrel.qorvel.tv.screenshot

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.core.view.children
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Rule
import org.junit.rules.ErrorCollector
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Base of the reference screenshots, kept in `app-tv/src/test/screenshots` and compared by every run
 * of the tests. To add one: extend this class, call [screenshots] (a screen, on [AppScreen]) or [screenshot] (what no render
 * level changes), then record it with
 * `-Pqorvel.recordScreenshots` and look at the images before committing them (README.md).
 *
 * All that could move a pixel is set here: the 1080p TV and its density, the language, the time zone,
 * the Android version Robolectric draws with. The content sets the rest: fixed data, no clock, no network, Archivo for every text.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "fr-w960dp-h540dp-land-television-notnight-xhdpi")
abstract class ScreenshotTest {

    @get:Rule(order = 0)
    val differences = ErrorCollector()

    @get:Rule(order = 1)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 2)
    val compose = createEmptyComposeRule()

    /**
     * One screenshot of the screen per render level, `<name>-<level>.png`: [content] draws the level it is given.
     * [then] happens to it before each.
     */
    protected fun screenshots(name: String, then: () -> Unit = {}, content: @Composable (RenderLevel) -> Unit) {
        var level by mutableStateOf(RenderLevel.entries.first())
        show { key(level) { content(level) } }
        RenderLevel.entries.forEach {
            level = it
            compose.waitForIdle()
            then()
            capture("$name-${it.code}")
        }
    }

    /** The only screenshot of something drawn alike at every render level, `<name>.png`, once [then] happened to it. */
    protected fun screenshot(name: String, then: () -> Unit = {}, content: @Composable () -> Unit) {
        show(content)
        compose.waitForIdle()
        then()
        capture(name)
    }

    /** What MainActivity draws every screen on: the theme, its background and the colour of its texts, and the [margin] in percent. */
    @Composable
    protected fun AppScreen(colors: ChosenColors = ChosenColors(), margin: Int = 0, content: @Composable () -> Unit) {
        QorvelTheme(colors) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                colors = SurfaceDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                ),
            ) { WithinScreenMargin(margin, content) }
        }
    }

    /** Opens [content] on a screen of its own, which draws its texts as if it were the first of the JVM. */
    protected fun show(content: @Composable () -> Unit) {
        TextScales.forget()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent(content = content)
    }

    /**
     * Draws every window once more. The activity's may keep a drawing made without its content, black behind a dialog that its
     * first composition opens; that of a dialog, one made before the last text was typed in it. It may be 1 time in 15.
     */
    private fun settle() {
        compose.waitForIdle()
        WindowInspector.getGlobalWindowViews().forEach { it.invalidateTree() }
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.invalidateTree() {
        invalidate()
        if (this is ViewGroup) children.forEach { it.invalidateTree() }
    }

    /** The whole screen, dialogs included. A difference does not hide those that follow it. */
    private fun capture(name: String) {
        settle()
        try {
            compose.onAllNodes(isRoot()).onFirst()
                .captureRoboImage(File(roborazziSystemPropertyOutputDirectory(), "$name.png"), screenshotOptions())
        } catch (difference: AssertionError) {
            differences.addError(difference)
        }
    }
}
