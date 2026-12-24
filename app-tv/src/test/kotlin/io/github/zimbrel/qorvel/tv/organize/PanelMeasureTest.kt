package io.github.zimbrel.qorvel.tv.organize

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.channels.LocalMeasured
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The remote goes down the lines of a panel: what the line it comes to takes is measured once. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PanelMeasureTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun theLinesOfAPanelAreMeasuredOncePerLineTheRemoteComesTo() {
        val lines = List(6) { PanelLine("", "Une ligne assez longue pour ne pas tenir sur une seule ligne du panneau, la $it", "Et son détail, plus long encore qu'elle", "OK") }
        var measured = 0
        var selected by mutableStateOf(0)
        var other by mutableStateOf(0)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalMeasured provides { measured++ }) {
                QorvelTheme {
                    PanelLines("Titre", lines.size, { lines.getOrNull(it) }, "Rien $other", selected, RenderLevel.STANDARD, 1f, 0.dp, Modifier.width(300.dp))
                }
            }
        }
        compose.waitForIdle()
        val steps = mutableListOf(measured)
        for (to in 1..<lines.size) {
            val before = measured
            compose.runOnIdle { selected = to }
            compose.waitForIdle()
            steps += measured - before
        }
        val before = measured
        // The panel is asked again for what it shows, the remote being where it was.
        repeat(3) {
            compose.runOnIdle { other++ }
            compose.waitForIdle()
        }
        assertEquals("nothing moves, nothing is measured", before, measured)
        // The action, the title and the detail of the line it comes to.
        assertTrue("$steps", steps.all { it <= 3 })
    }
}
