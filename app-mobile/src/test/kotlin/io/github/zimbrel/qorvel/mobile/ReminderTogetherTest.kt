package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A reminder set from the guide of the phone: what the viewer is told of it. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rUS-w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ReminderTogetherTest : OpenedAppTest() {
    private lateinit var source: String

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) guide() else LIST).build()
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { source = it }
    }

    /** One programme, in 20 minutes: on the first screen of the grid. */
    private fun guide(): String {
        fun at(time: Instant) = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(time.toEpochMilliseconds())) + " +0000"
        val start = Clock.System.now() + 20.minutes
        return """<?xml version="1.0" encoding="UTF-8"?><tv><channel id="a.invalid"><display-name>Alpha</display-name></channel>""" +
            """<programme start="${at(start)}" stop="${at(start + 40.minutes)}" channel="a.invalid"><title>Night Film</title></programme></tv>"""
    }

    @Before
    fun addGuide() = runBlocking {
        val guide = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(guide)
        Unit
    }

    @Test
    fun settingOneSaysThatTheAppHasToBeOpenByThen() {
        watch()
        openGuide()
        val cell = hasContentDescription("Night Film", substring = true) and hasClickAction()
        waitFor("its programme") { passes(); compose.onAllNodes(cell).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(cell).performSemanticsAction(SemanticsActions.OnClick)
        val remind = hasText("Remind me") and hasClickAction()
        waitFor("its sheet") { passes(); compose.onAllNodes(remind).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(remind).performClick()
        waitFor("what it says") { passes(); words().any { "Night Film" in it && "It only shows if QorveL is open at that time." in it } }
    }

    private companion object {
        const val LIST = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a.invalid\" group-title=\"FR| News\",Alpha\nhttp://stream.invalid/1\n"
    }
}
