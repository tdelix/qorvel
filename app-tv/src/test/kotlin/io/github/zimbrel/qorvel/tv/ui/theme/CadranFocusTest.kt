package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The focused element takes the user's accent. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CadranFocusTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun theFocusedButtonTakesTheAccentAndTheOtherTheActiveSurface() {
        val accent = Color(0xFF5B7CFA)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme(accent = accent) {
                val focus = remember { FocusRequester() }
                Row {
                    Button({}, Modifier.testTag("focused").focusRequester(focus), colors = cadranButtonColors()) { Box(Modifier.size(80.dp, 20.dp)) }
                    Button({}, Modifier.testTag("other"), colors = cadranButtonColors()) { Box(Modifier.size(80.dp, 20.dp)) }
                }
                // After the buttons: asked before they listen to their focus, it would leave them without its colour.
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("focused").assertIsFocused()
        assertEquals(accent, centre("focused"))
        assertEquals(CadranColors.SurfaceActive, centre("other"))
    }

    @Test
    fun theFocusedAndTheSelectedItemsTakeTheAccentAndTheOtherTheActiveSurface() {
        val accent = Color(0xFF5B7CFA)
        val texts = mutableMapOf<String, Color>()
        var onAccent = Color.Unspecified
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme(accent = accent) {
                onAccent = MaterialTheme.colorScheme.onPrimary
                val focus = remember { FocusRequester() }
                Column {
                    listOf("focused", "selected", "other").forEach { tag ->
                        ListItem(
                            selected = tag == "selected",
                            onClick = {},
                            headlineContent = { texts[tag] = LocalContentColor.current },
                            modifier = Modifier.testTag(tag).then(if (tag == "focused") Modifier.focusRequester(focus) else Modifier),
                            colors = cadranListItemColors(),
                            border = cadranListItemBorder(),
                        )
                    }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("focused").assertIsFocused()
        assertEquals(accent, centre("focused"))
        assertEquals(accent, centre("selected"))
        assertEquals(CadranColors.SurfaceActive, centre("other"))
        assertEquals(onAccent, texts["focused"])
        assertEquals(onAccent, texts["selected"])
    }

    private fun centre(tag: String): Color {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }
}
