package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the provider itself says is on, asked by the list of the TV, beside the guide in a grid, which reads what is kept. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ShortGuideTogetherTest : OpenedAppTest() {
    private val asked = CopyOnWriteArrayList<String>()

    override suspend fun SourceRegistry.addList(): String {
        val now = Clock.System.now()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action").orEmpty()
                asked += action + request.url.queryParameter("stream_id")?.let { "/$it" }.orEmpty()
                return MockResponse.Builder().body(
                    when (action) {
                        "" -> """{"user_info":{"auth":1,"status":"Active"}}"""
                        "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                        "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"},{"stream_id":8,"name":"Delta","category_id":"1"}]"""
                        "get_short_epg" -> """{"epg_listings":[{"title":"The news","start_timestamp":"${(now - 10.minutes).epochSeconds}","stop_timestamp":"${(now + 50.minutes).epochSeconds}"}]}"""
                        else -> "[]"
                    },
                ).build()
            }
        }
        server.start()
        val entry = SourceEntry.Xtream(server.url("/panel").toString(), "user", "pass").resolve()
        return add("Panel", entry.addresses.single(), entry.secrets)
    }

    private fun goTo(entry: String) {
        compose.onNode(hasText(entry) and isSelectable()).performClick()
        // Longer than the list waits before it asks.
        val until = System.nanoTime() + 1_500_000_000
        waitFor("a moment on $entry") { passes(); System.nanoTime() > until }
    }

    /** What the screens wait for goes by the clock of the test. */
    private fun passes() = compose.mainClock.advanceTimeBy(100)

    @Test
    fun theProviderIsAskedOnceAChannelWhateverTheScreensGoneThrough() {
        watch()
        waitFor("the list tells what is on") { passes(); shortGuides().isNotEmpty() }
        goTo("TV")
        val before = shortGuides()
        assertEquals("once a channel: $before", before.distinct(), before)
        goTo("Guide")
        goTo("Search")
        goTo("Guide")
        assertEquals("nothing for the grid nor the search", before, shortGuides())
        goTo("TV")
        assertEquals("nor again for the list", before, shortGuides())
    }

    private fun shortGuides() = asked.filter { it.startsWith("get_short_epg") }
}
