package io.github.zimbrel.qorvel.tv

import android.content.res.Configuration
import android.util.DisplayMetrics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.tv.channels.channelRow
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
// French, on the screen of a TV: the screens read their texts from module :resources in the language of the system.
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    @Test
    fun startsOnTheAddressField() {
        awaitAddressField()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "de-w960dp-h540dp")
    fun theAddressScreenFollowsTheLanguageOfTheSystem() {
        awaitAddressField()
        compose.onNodeWithText("Adresse der M3U-Liste").assertIsDisplayed()
        compose.onNodeWithText("Laden").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theScreensAreDrawnOnTheCadranBackground() {
        // The Cadran theme, Night by default, not the Material dark colours. On the form: the dial of the opening has the same blue.
        awaitAddressField()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(Color(0xFF0B1524), pixels[pixels.width - 4, pixels.height - 4])
    }

    @Test
    fun j0PathFromAddressToPlayer() {
        // The stream address is never served: the player screen is checked by its tag, not by playback.
        server.enqueue(
            MockResponse(
                body = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Alpha\n${server.url("/1.ts")}\n" +
                    "#EXTINF:-1 group-title=\"Sport\",Beta\n${server.url("/2.ts")}\n",
            ),
        )
        awaitAddressField()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput(server.url("/list.m3u").toString())
        compose.onNodeWithText("Charger").activate()

        compose.waitUntilExactlyOneExists(channelRow("Alpha"), HANG_GUARD_MS)
        compose.onNode(channelRow("Beta")).assertIsDisplayed()
        compose.onNode(channelRow("Alpha")).activate()
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), HANG_GUARD_MS)

        // The player asks for the stream with the shared client's User-Agent (no per-channel one).
        val app = compose.activity.application as QorvelApplication
        compose.waitUntil(HANG_GUARD_MS) { server.requestCount >= 2 }
        assertEquals("/list.m3u", server.takeRequest().target)
        val stream = checkNotNull(server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS)) { "no stream request" }
        assertEquals("/1.ts", stream.target)
        assertEquals(app.graph.net.defaultUserAgent, stream.headers["User-Agent"])
    }

    /** The system tells the app of a new display mode or input: an activity made anew would stop the channel and open the list. */
    @Test
    fun anotherDisplayLeavesTheActivityInPlace() {
        val changes = mapOf<String, Configuration.() -> Unit>(
            "resolution" to { screenWidthDp = 1280; screenHeightDp = 720; smallestScreenWidthDp = 720 },
            "density" to { densityDpi = DisplayMetrics.DENSITY_280 },
            "HDR" to { colorMode = Configuration.COLOR_MODE_HDR_YES or Configuration.COLOR_MODE_WIDE_COLOR_GAMUT_YES },
            "night" to { uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES },
            "touchpad" to { touchscreen = Configuration.TOUCHSCREEN_FINGER },
        )
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = controller.get()
        val remade = changes.filterValues { change ->
            controller.configurationChange(Configuration(controller.get().resources.configuration).apply(change))
            controller.get() !== before
        }
        assertEquals(emptySet<String>(), remade.keys)
    }

    /** The first screen waits for the database. */
    private fun awaitAddressField() = compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)

    // tv-material surfaces react to the remote's OK key and to the click action, not to a touch.
    private fun SemanticsNodeInteraction.activate() = performSemanticsAction(SemanticsActions.OnClick)
}
