package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What is on now, asked of the provider until the guide is there, in the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveShortGuideTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val guideAllowed = CountDownLatch(1)

    @After
    fun tearDown() = guideAllowed.countDown()

    private fun showsText(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) = compose.waitUntil(TIMEOUT_MS) { showsText(text) }

    @Test
    fun theProviderTellsWhatIsOnUntilTheGuideIsThere() {
        val now = Instant.now().epochSecond
        val title = Base64.getEncoder().encodeToString("Journal court".encodeToByteArray())
        app.serveXtream()
        // The guide comes beside the channel: a single connection would be left to that one.
        app.answer("/panel/player_api.php", """{"user_info":{"auth":1,"status":"Active","max_connections":"2"}}""")
        app.answer("/panel/player_api.php#get_live_streams", """[{"stream_id":7,"name":"Gamma","category_id":"1","epg_channel_id":"gamma.fr"},{"stream_id":8,"name":"Omega","category_id":"1","epg_channel_id":"omega.fr"}]""")
        app.answer("/panel/player_api.php#get_short_epg", """{"epg_listings":[{"title":"$title","start_timestamp":${now - 600},"stop_timestamp":${now + 3000}}]}""")
        app.answer("/panel/xmltv.php") {
            guideAllowed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val times = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
            fun at(seconds: Long) = times.format(Instant.ofEpochSecond(now + seconds))
            MockResponse(body = """<tv><channel id="gamma.fr"/><programme channel="gamma.fr" start="${at(-900)}" stop="${at(3600)}"><title>Grand film</title></programme><channel id="omega.fr"/><programme channel="omega.fr" start="${at(-900)}" stop="${at(3600)}"><title>Autre film</title></programme></tv>""")
        }
        val graph = app.start()
        runBlocking {
            val entry = SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve()
            graph.sources.await().add("Panel", entry.addresses.single(), entry.secrets)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { QorvelTheme { QorvelApp(graph, "") } }

        compose.waitUntilExactlyOneExists(channelRow("Gamma"), TIMEOUT_MS)
        awaitText("Journal court")
        compose.onNode(channelRow("Gamma")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag(PLAYER_TAG).assertExists()
        awaitText("Journal court")
        // The guide is asked for by itself, beside the rest, and nothing tells when: maybe after the channel plays.
        val asked = mutableListOf<String>()
        compose.waitUntil("the guide is on its way all the same", TIMEOUT_MS) { asked += app.routes(); "/panel/xmltv.php" in asked }
        assertEquals("asked once for the list and the channel, never for the other line", 1, asked.count { it == "/panel/player_api.php#get_short_epg" })

        guideAllowed.countDown()

        awaitText("Grand film")
        // On its line, the remote never having been there.
        compose.waitUntilExactlyOneExists(channelRow("Omega") and hasText("Autre film"), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { !showsText("Journal court") }
    }
}
