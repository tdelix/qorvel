package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_SHEET_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.live.DETAILS_LINE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** To the guide and back, over the whole app: its list and its guide come from a server. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class GuideFromLiveTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)
    private val film = now.minusMinutes(90)
    private lateinit var activity: ActivityController<ComponentActivity>

    private var summary: ((String) -> String) = { "About $it" }

    private fun programme(channel: String, from: Long, to: Long, title: String) =
        """<programme start="${now.plusMinutes(from).format(XMLTV)}" stop="${now.plusMinutes(to).format(XMLTV)}" channel="$channel"><title>$title</title><desc>${summary(title)}</desc></programme>"""

    private fun show() {
        val source = """catchup="default" catchup-days="3" catchup-source="${app.address("/replay")}/{utc}.ts""""
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\" $source,Alpha\n${app.address("/alpha.ts")}\n#EXTINF:-1 tvg-id=\"two.fr\" $source,Beta\n${app.address("/beta.ts")}\n",
        )
        app.answer(
            "/guide.xml",
            """<tv><channel id="one.fr"/><channel id="two.fr"/>${programme("one.fr", -90, 60, "Journal")}${programme("two.fr", -90, -30, "Grand film")}${programme("two.fr", -30, 60, "Magazine")}</tv>""",
        )
        val graph = app.start()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, app.address("/list.m3u")) } }
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha"), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(hasText("Journal") and hasText("En direct"), TIMEOUT_MS)
    }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private val seen = mutableListOf<String>()

    /** The streams asked for, one that is asked several times in a row once. */
    private fun streams(): List<String> {
        seen += app.routes().filter { it.endsWith(".ts") }
        return seen.zipWithNext().filter { (a, b) -> a != b }.map { it.second }.let { seen.take(1) + it }
    }

    private fun awaitStreams(vararg expected: String) {
        compose.waitUntil(TIMEOUT_MS) { streams().size >= expected.size }
        assertEquals(expected.toList(), streams())
    }

    private fun awaitTitle(title: String) = compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TITLE_TAG) and hasText(title), TIMEOUT_MS)

    @Test
    fun rightOpensItOnWhatPlaysWhichGoesOnInItsCorner() {
        show()
        press(Key.DirectionDown)
        watchFullScreen { press(Key.DirectionCenter) }
        awaitStreams("/beta.ts")
        val surface = activity.get().surfaceView()

        press(Key.DirectionRight)
        awaitTitle("Magazine")
        compose.onNodeWithTag(GUIDE_TAG).assertIsFocused()
        compose.onNodeWithTag(INSET_TAG).assertExists()
        compose.onNode(hasText("Magazine") and isSelected()).assertExists()
        compose.waitUntilExactlyOneExists(hasText("About Magazine"), TIMEOUT_MS)

        press(Key.DirectionUp)
        awaitTitle("Journal")
        press(Key.Back)
        // To the column of the groups first, over what plays on.
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        compose.onNodeWithTag(INSET_TAG).assertExists()
        // Then to the rail, which leads to the list, on what plays.
        press(listOf(Key.Back, Key.DirectionCenter))
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Beta"), TIMEOUT_MS)
        press(Key.DirectionCenter)
        compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(INSET_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertSame("the same picture", surface, activity.get().surfaceView())
        assertEquals("asked again", listOf("/beta.ts"), streams())
    }

    /**
     * From the live, OK in the guide puts another channel, or its past, in the window, the guide staying; OK again gives it the whole
     * screen, and Back from there the guide again.
     */
    @Test
    fun okPutsAnotherChannelOrItsPastInTheWindowThenOnTheWholeScreen() {
        show()
        watchFullScreen { press(Key.DirectionCenter) }
        awaitStreams("/alpha.ts")
        press(Key.DirectionRight)
        awaitTitle("Journal")
        press(Key.DirectionDown)
        awaitTitle("Magazine")
        press(Key.DirectionCenter)
        awaitStreams("/alpha.ts", "/beta.ts")
        compose.onNodeWithTag(GUIDE_TAG).assertIsFocused()
        compose.onNodeWithTag(INSET_TAG).assertExists()
        val surface = activity.get().surfaceView()
        press(Key.DirectionCenter)
        compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertSame(surface, activity.get().surfaceView())

        leaveLive(compose) { press(Key.Back) }
        awaitTitle("Magazine")
        compose.onNodeWithTag(GUIDE_TAG).assertIsFocused()
        compose.onNodeWithTag(INSET_TAG).assertExists()
        press(Key.DirectionLeft)
        awaitTitle("Grand film")
        press(Key.DirectionCenter)
        awaitStreams("/alpha.ts", "/beta.ts", "/replay/${film.toEpochSecond()}.ts")
        compose.onNodeWithTag(GUIDE_TAG).assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
        compose.waitUntilExactlyOneExists(hasText("Grand film"), TIMEOUT_MS)
        assertEquals("the replay is not asked again", listOf("/alpha.ts", "/beta.ts", "/replay/${film.toEpochSecond()}.ts"), streams())
    }

    /** The sheet the banner opened in full leads to gives the live back, the stream asked for once, not the guide. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theSheetFromTheBannerGivesTheLiveBackByBackAndByLeft() {
        summary = { title -> List(300) { "mot$it" }.joinToString(" ", prefix = "$title ") }
        show()
        watchFullScreen { press(Key.DirectionCenter) }
        awaitStreams("/alpha.ts")
        val surface = activity.get().surfaceView()
        repeat(2) {
            // The banner opened in full folds after a while without a key, as the clock the waits advance counts it: the summary it is cut by must be there first.
            compose.waitUntilExactlyOneExists(hasText("mot0", substring = true), TIMEOUT_MS)
            compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
            compose.waitForIdle()
            compose.waitUntilExactlyOneExists(hasTestTag(DETAILS_LINE_TAG), TIMEOUT_MS)
            press(Key.DirectionCenter)
            compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_SHEET_TAG), TIMEOUT_MS)
            press(if (it == 0) Key.Back else Key.DirectionLeft)
            compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
            compose.onNodeWithTag(INSET_TAG).assertDoesNotExist()
            compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
            assertSame("the same picture", surface, activity.get().surfaceView())
            assertEquals("one connection, asked once", listOf("/alpha.ts"), streams())
        }
    }

    /** It opens on what plays in the window, wherever the list is, and Back leads to the rail, then to the list on what plays, the window playing on. */
    @Test
    fun theGuideKeyOpensItFromTheListOverWhatPlays() {
        show()
        press(Key.DirectionCenter)
        awaitStreams("/alpha.ts")
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        press(listOf(Key.DirectionDown, Key.Guide))
        awaitTitle("Journal")
        compose.onNodeWithTag(INSET_TAG).assertExists()
        press(listOf(Key.Back, Key.Back, Key.DirectionCenter))
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha"), TIMEOUT_MS)
        compose.onNodeWithTag(INSET_TAG).assertExists()
        assertEquals(listOf("/alpha.ts"), streams())
    }

    /** Nothing plays: by the rail, the list is given back where it was. */
    @Test
    fun theGuideKeyOpensItFromTheListToo() {
        show()
        press(listOf(Key.DirectionDown, Key.Guide))
        awaitTitle("Magazine")
        // The window is there, empty.
        compose.onNodeWithTag(INSET_TAG).assertExists()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertDoesNotExist()
        press(listOf(Key.Back, Key.Back, Key.DirectionCenter))
        compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Beta"), TIMEOUT_MS)
        assertEquals(emptyList<String>(), streams())
    }

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
