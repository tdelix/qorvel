package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the viewer is told when the provider refuses a stream, over the real engine and a server. */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveConnectionLimitTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** The channels asked to the player, one for each try of the app. */
    private val tries = mutableListOf<String>()

    /** Answers each stream with the status that is its name. */
    private val panel = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse(code = request.url.pathSegments.last().toInt())
        }
    }
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    private val source = LiveSource(
        itemOf = { channel ->
            tries += channel.key
            PlaybackItem(panel.url("/live/${channel.key}").toString())
        },
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        clock = Clock.System,
        renderLevel = flowOf(RenderLevel.STANDARD),
        engine = { Media3PlaybackEngine(activity.get(), okHttp, "QorveL-Test/1.0", playerFactory = { realPace.create(it) }) },
        watched = NOTHING_WATCHED,
    )

    @Before
    fun start() = panel.start()

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        realPace.close()
        panel.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun show(vararg statuses: String, grouped: Boolean = false) {
        val channels = statuses.map { ListedSample(it.toInt(), "Channel $it", null, null) }
        val wanted = MutableStateFlow(openLive(channels.first().channel))
        val lists = listsOf(channels, channels = { if (grouped) withQualities(it, statuses.first().toInt()) else it })
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) {
        // The real engine goes at the pace of real time, which the screen keeps to: ahead of it, it would see the stream stall.
        runInRealTime(compose, TIMEOUT_MS) { isShown(text) }
        compose.onNode(hasText(text)).assertIsDisplayed()
    }

    private fun zap() {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.ChannelUp) }
        compose.waitForIdle()
    }

    @Test
    fun oneConnectionTooManyIsSaidAtTheZapAndNotTriedAgain() {
        show("503", "403", "509")
        await(BROKEN)

        for (status in listOf("403", "509")) {
            zap()
            await("Channel $status")
            await(LIMIT)
            compose.onNode(hasText("Réponse du fournisseur : HTTP $status · Lecture/Pause pour réessayer")).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(60_000)
            compose.waitForIdle()
            assertEquals("tried again by itself", 1, tries.count { it == status })
        }
    }

    /** A failure of the provider's own is no limit; asked again at once, it would see a burst. */
    @Test
    fun anotherErrorIsABreakdownWhichIsNotTriedAgainByItself() {
        show("503")
        await(BROKEN)
        compose.onNode(hasText(LIMIT)).assertDoesNotExist()
        compose.onNode(hasText("Réponse du fournisseur : HTTP 503 · Lecture/Pause pour réessayer")).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals("tried again by itself", 1, tries.count { it == "503" })
    }

    /** Every quality of a line is on the same server: another one asked after a status would be a burst. */
    @Test
    fun aStatusDoesNotSwitchToAnotherQuality() {
        show("503", grouped = true)
        await(BROKEN)
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals(listOf("503"), tries)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LIMIT = "Limite de connexions atteinte : le compte est peut-être utilisé sur un autre appareil."
        const val BROKEN = "Le fournisseur ne délivre pas cette chaîne."
    }
}
