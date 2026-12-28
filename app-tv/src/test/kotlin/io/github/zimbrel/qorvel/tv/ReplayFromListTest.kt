package io.github.zimbrel.qorvel.tv

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Duration
import kotlin.time.Instant

/** A programme missed is seen again from the list, over the whole app, then the live is back. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ReplayFromListTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)
    private val film = now.minusMinutes(90)
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun programme(from: Long, to: Long, title: String) =
        """<programme start="${now.plusMinutes(from).format(XMLTV)}" stop="${now.plusMinutes(to).format(XMLTV)}" channel="one.fr"><title>$title</title></programme>"""

    private fun show(): AppGraph {
        val source = """catchup="default" catchup-days="3" catchup-source="${app.address("/replay")}/{utc}.ts""""
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\" $source,Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml", """<tv><channel id="one.fr"/>${programme(-90, -30, "Grand film")}${programme(-30, 60, "Journal")}</tv>""")
        val graph = app.start()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, app.address("/list.m3u")) } }
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha"), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(hasText("Grand film"), TIMEOUT_MS)
        return graph
    }

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private val seen = mutableListOf<String>()

    /** The streams asked for, one that is asked several times in a row once. */
    private fun streams(): List<String> {
        seen += app.routes().filter { it == LIVE || it.startsWith("/replay/") }
        return seen.zipWithNext().filter { (a, b) -> a != b }.map { it.second }.let { seen.take(1) + it }
    }

    private fun awaitStreams(vararg expected: String) {
        compose.waitUntil(TIMEOUT_MS) { streams().size >= expected.size }
        assertEquals(expected.toList(), streams())
    }

    private val replay get() = "/replay/${film.toEpochSecond()}.ts"

    /** In the window first, from its beginning, the list staying; then on the whole screen where it was, without being asked again. */
    @Test
    fun theLastProgrammeIsSeenAgainInTheWindowThenOnTheWholeScreen() {
        show()
        press(listOf(Key.DirectionCenter))
        awaitStreams(LIVE)
        press(listOf(Key.DirectionRight, Key.DirectionUp, Key.DirectionCenter))
        awaitStreams(LIVE, replay)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        compose.onNodeWithTag(INSET_TAG).assertExists()

        press(listOf(Key.DirectionCenter))
        compose.waitUntilDoesNotExist(hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        compose.waitUntilExactlyOneExists(hasText("Grand film"), TIMEOUT_MS)
        assertEquals("the replay goes on", listOf(LIVE, replay), streams())

        // The list over it, OK on the channel puts its live in the window in the place of the replay.
        press(listOf(Key.DirectionLeft, Key.DirectionCenter))
        awaitStreams(LIVE, replay, LIVE)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        press(listOf(Key.DirectionCenter))
        compose.waitUntilExactlyOneExists(hasText("Journal"), TIMEOUT_MS)
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertEquals(listOf(LIVE, replay, LIVE), streams())
    }

    @Test
    fun aReplayPlaysWithoutTheLiveBeforeIt() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionUp, Key.DirectionCenter))
        awaitStreams(replay)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        press(listOf(Key.DirectionCenter))
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertEquals(listOf(replay), streams())
    }

    /** Held from the list, Back gives a replay the whole screen where it was; held again there, it asks whether to leave the app. */
    @Test
    fun aLongBackGivesAReplayTheScreenThenAsksToLeave() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionUp, Key.DirectionCenter))
        awaitStreams(replay)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        holdBack()
        compose.waitUntilDoesNotExist(hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        compose.onNodeWithTag(QUIT_DIALOG_TAG).assertDoesNotExist()
        holdBack()
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertDoesNotExist()
        assertEquals("the replay goes on", listOf(replay), streams())
    }

    private fun holdBack() {
        compose.runOnIdle {
            val at = SystemClock.uptimeMillis()
            listOf(0L, 450L, 500L).forEachIndexed { repeat, after ->
                activity.get().window.callback.dispatchKeyEvent(KeyEvent(at, at + after, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, repeat))
            }
            activity.get().window.callback.dispatchKeyEvent(KeyEvent(at, at + 700, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
        }
        compose.waitForIdle()
    }

    /** Only a replay: a live asked for again gives the present, and goes on by itself. */
    @Test
    fun theEngineIsToldWhatIsARecording() {
        val graph = show()
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val source = liveSource(graph, watching, graph.shortGuides(watching.playbacks), ViewerProfile("p", "P", uiLanguage = null))
        val slot = ReplaySlot(Instant.fromEpochSeconds(film.toEpochSecond()), Instant.fromEpochSeconds(film.plusMinutes(60).toEpochSecond()))
        runBlocking {
            val channel = Channel(watching.source.id, graph.channels.await().names(watching.source.id).first().key)
            assertEquals(false, source.itemOf(channel).isRecording)
            assertEquals(true, source.replayOf(channel, slot, Duration.ZERO)?.item?.isRecording)
        }
    }

    /** What is kept of a stream is in the memory the posters are in: they leave it before one is opened, and come again from the disk. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theMemoryOfThePostersGoesToTheChannelThatIsToPlay() {
        val picture = ByteArrayOutputStream().also {
            Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        app.answer("/poster.jpg") { MockResponse.Builder().addHeader("Content-Type", "image/jpeg").body(Buffer().write(picture)).build() }
        val graph = show()
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val source = liveSource(graph, watching, graph.shortGuides(watching.playbacks), ViewerProfile("p", "P", uiLanguage = null))
        val slot = ReplaySlot(Instant.fromEpochSeconds(film.toEpochSecond()), Instant.fromEpochSeconds(film.plusMinutes(60).toEpochSecond()))
        val poster = checkNotNull(Logo.of(app.address("/poster.jpg")))
        runBlocking {
            val channel = Channel(watching.source.id, graph.channels.await().names(watching.source.id).first().key)
            val posters = graph.posters()
            assertNotNull("loaded", posters.load(poster, 100))
            assertNotNull("in memory", posters.cached(poster, 100))
            source.itemOf(channel)
            assertNull("given back to the channel", posters.cached(poster, 100))

            assertNotNull("the disk has it", posters.load(poster, 100))
            assertNotNull("in memory again", posters.cached(poster, 100))
            source.replayOf(channel, slot, Duration.ZERO)
            assertNull("given back to the replay", posters.cached(poster, 100))
        }
        assertEquals("asked for once", 1, app.routes().count { it == "/poster.jpg" })
    }

    private companion object {
        const val LIVE = "/alpha.ts"
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
