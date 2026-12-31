package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.watchFullScreen
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The guide a new source announces, whose account allows more than one connection: it neither stops for the first channel nor holds it back, and is shown without a press once it is there. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveGuideArrivalTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val guideAllowed = CountDownLatch(1)

    @After
    fun tearDown() = guideAllowed.countDown()

    @Test
    fun theBannerIsCompletedWithoutAPress() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        fun programme(fromMinute: Long, toMinute: Long, title: String) =
            """<programme start="${now.plusMinutes(fromMinute).format(XMLTV)}" stop="${now.plusMinutes(toMinute).format(XMLTV)}" channel="one.fr"><title>$title</title></programme>"""
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${app.address("/alpha.ts")}\n")
        val guideAsked = CountDownLatch(1)
        app.answer("/guide.xml") {
            guideAsked.countDown()
            guideAllowed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(body = """<tv><channel id="one.fr"><display-name>Alpha</display-name></channel>${programme(-60, 60, "Journal")}${programme(60, 120, "Film")}</tv>""")
        }
        val streamAsked = CountDownLatch(1)
        app.answer("/alpha.ts") { streamAsked.countDown(); MockResponse(code = 404) }
        val graph = app.start()
        runBlocking {
            val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
            // A single connection would be left to the channel.
            graph.sources.await().run { setMaxConnections(add("List", entry.addresses.single(), entry.secrets), 2) }
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { QorvelTheme { QorvelApp(graph, "") } }
        compose.waitUntilExactlyOneExists(channelRow("Alpha"), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { guideAsked.count == 0L }
        // In the window, then on the whole screen, under its banner.
        watchFullScreen {
            compose.onNode(channelRow("Alpha")).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        // The guide has answered that it has nothing: the name is the title.
        compose.waitUntilExactlyOneExists(hasText("Alpha"), TIMEOUT_MS)
        compose.onNodeWithTag(PLAYER_TAG).assertIsDisplayed()

        // Asked for while the guide is on its way.
        compose.waitUntil(TIMEOUT_MS) { streamAsked.count == 0L }
        guideAllowed.countDown()

        compose.waitUntilExactlyOneExists(hasText("Journal"), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(hasText("ALPHA"), TIMEOUT_MS)
        compose.onNodeWithText("Film").assertIsDisplayed()
    }

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
