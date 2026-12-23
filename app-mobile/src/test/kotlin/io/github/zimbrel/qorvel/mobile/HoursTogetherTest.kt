package io.github.zimbrel.qorvel.mobile

import android.provider.Settings
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A programme of a channel its provider gives no name, in the list, the guide, the search and its reminder: the same hours, and the same number. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rUS-w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class HoursTogetherTest : OpenedAppTest() {
    private val film = Instant.fromEpochSeconds((Clock.System.now() - 10.minutes).epochSeconds / 60 * 60).let { ListedProgramme(it, it + 2.hours, "Night Film") }
    private lateinit var source: String

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) guide() else LIST).build()
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { source = it }
    }

    private fun guide(): String {
        fun at(time: Instant) = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(time.toEpochMilliseconds())) + " +0000"
        return """<?xml version="1.0" encoding="UTF-8"?><tv><channel id="b.invalid"><display-name>B</display-name></channel>""" +
            """<programme start="${at(film.start)}" stop="${at(film.stop)}" channel="b.invalid"><title>Night Film</title></programme></tv>"""
    }

    @Before
    fun addGuide() = runBlocking {
        val guide = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(guide)
        val nameless = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!.channels.entries.single { it.value.number == 1234 }.key
        graph.data.chooseGuide(nameless, GuideChannel(guide, "b.invalid"), null).await()
        Unit
    }

    private fun choose(clock: String?) = Settings.System.putString(application.contentResolver, Settings.System.TIME_12_24, clock)

    /** The words with [film] or its channel: the thin spaces of the hours are read as plain ones. */
    private fun assertTold(where: String, hour: String, vararg with: String) {
        waitFor("$where: $hour with ${with.toList()}") {
            passes()
            words().map { it.replace('\u202F', ' ').replace('\u00A0', ' ') }.any { said -> hour in said && with.all { it in said } }
        }
    }

    private fun everywhere(hour: String, group: String, search: String) {
        watch()
        waitFor("the number in the list: ${words()}") { words().any { "1234" in it } }
        openGuide(group)
        assertTold("guide", hour, "Night Film")
        waitFor("the number in the guide") { words().any { NUMBER.matches(it) } }
        goTo(search)
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Night Film")
        assertTold("search", hour, "1234")
        goTo("TV")
        runBlocking {
            val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
            graph.data.remind(list.channels.entries.single { it.value.number == 1234 }.key, film).await()
        }
        assertTold("reminder", hour, "1234")
        assertTrue("no other clock: ${words()}", words().none { said -> CLOCK_OF_12.containsMatchIn(said) != CLOCK_OF_12.containsMatchIn(hour) && ANY_HOUR.containsMatchIn(said) })
    }

    private fun startIn(pattern: String) = SimpleDateFormat(pattern, Locale.US).format(Date(film.start.toEpochMilliseconds()))

    @Test
    @Config(qualifiers = "fr-rFR-w360dp-h740dp")
    fun inFrenchOver24Hours() {
        choose(null)
        everywhere(startIn("HH:mm"), "Groupe, ", "Rechercher")
    }

    @Test
    fun inEnglishOver12Hours() {
        choose("12")
        everywhere(startIn("h:mm a"), "Group, ", "Search")
    }

    @Test
    fun onTheClockOfTheDeviceWhateverTheLanguage() {
        choose("24")
        everywhere(startIn("HH:mm"), "Group, ", "Search")
    }

    private companion object {
        const val LIST = "#EXTM3U\n#EXTINF:-1 group-title=\"FR| News\",Alpha\nhttp://stream.invalid/1\n#EXTINF:-1 tvg-chno=\"1234\" group-title=\"FR| News\",\nhttp://stream.invalid/2\n"
        val NUMBER = Regex("\\P{Nd}?1234\\P{Nd}?")
        val ANY_HOUR = Regex("\\d{1,2}:\\d{2}")
        val CLOCK_OF_12 = Regex("\\d{1,2}:\\d{2}[\\s\\u202F\\u00A0]?[AP]M")
    }
}
