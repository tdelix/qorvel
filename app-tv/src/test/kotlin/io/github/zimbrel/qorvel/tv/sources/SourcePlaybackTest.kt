package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The address of a channel is composed when it is played, by one reader per open source. */
@RunWith(RobolectricTestRunner::class)
class SourcePlaybackTest {

    @get:Rule
    val app = SourceTestApp()

    /** Adds [entry] without the form, opens it, and gives its playback. */
    private suspend fun AppGraph.open(entry: SourceEntry): suspend (key: String) -> Channel {
        val resolved = entry.resolve()
        val id = sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
        sourceFlow.start("")
        val watching = withTimeout(TIMEOUT_MS) { sourceFlow.state.first { it is SourceState.Watching } } as SourceState.Watching
        assertEquals(id, watching.source.id)
        return { key -> watching.playbacks.channel(ChannelItem(id, key)) }
    }

    /**
     * The guide an Xtream source announces is asked for by itself, beside the steps that open the source, and nothing tells when: this
     * waits for its request, then takes what was asked, so that no count that follows meets it.
     */
    private suspend fun awaitGuideOfTheStart() {
        val seen = mutableListOf<String>()
        val until = System.currentTimeMillis() + TIMEOUT_MS
        while ("/panel/xmltv.php" !in seen && System.currentTimeMillis() < until) {
            seen += app.routes()
            delay(20)
        }
        assertTrue("the guide of the source is asked for by itself", "/panel/xmltv.php" in seen)
        app.routes()
    }

    private suspend fun failureOf(play: suspend () -> Unit): Exception = try {
        play()
        throw AssertionError("expected a failure")
    } catch (e: Exception) {
        e
    }

    @Test
    fun anXtreamChannelGetsItsAddressFromTheVaultsCredentials() = runBlocking<Unit> {
        app.serveXtream()
        val playback = app.start().open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))

        val channel = playback("7")

        assertEquals("Gamma", channel.name)
        assertEquals(app.address("/panel/live/$USER/$PASSWORD/7.ts"), channel.streamUrl)
    }

    @Test
    fun anM3uChannelKeepsItsHeaders() = runBlocking<Unit> {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\n#EXTVLCOPT:http-user-agent=Fictive/1\nhttp://stream.invalid/1\n")
        val graph = app.start()
        val playback = graph.open(SourceEntry.M3u(app.address("/list.m3u")))
        val key = graph.channels.await().names(graph.sources.await().all().single().id).single().key

        val channel = playback(key)

        assertEquals("http://stream.invalid/1", channel.streamUrl)
        assertEquals(setOf("Fictive/1"), channel.attributes.values.toSet())
    }

    @Test
    fun twoStalkerChannelsShareOneSession() = runBlocking<Unit> {
        app.servePortal()
        val playback = app.start().open(SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        app.routes()

        assertEquals("http://stream.invalid/play?token=FICTIVE", playback("1").streamUrl)
        playback("2")

        assertEquals(listOf("handshake", "get_profile", "create_link", "create_link").map { "/portal.php#$it" }, app.routes())
    }

    @Test
    fun aRefusedPortalOrAMissingChannelFailsWithItsType() = runBlocking<Unit> {
        app.servePortal()
        val playback = app.start().open(SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        assertTrue(failureOf { playback("unknown") } is ChannelUnavailable)
        app.answer("/portal.php#handshake", """{"js":{"token":""}}""")
        assertTrue(failureOf { playback("1") } is StalkerException.AuthRefused)
    }

    // --- what was on

    private suspend fun AppGraph.addAndOpen(entry: SourceEntry): Pair<String, SourcePlaybacks> {
        val resolved = entry.resolve()
        val id = sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
        sourceFlow.start("")
        return id to watching().playbacks
    }

    private val lastEvening = ReplaySlot(Instant.parse("2026-07-10T17:00:00Z"), Instant.parse("2026-07-10T17:45:00Z"))

    @Test
    fun anXtreamReplayIsComposedInTheTimeOfItsServerAndWithoutReplayThereIsNone() = runBlocking<Unit> {
        app.serveXtream()
        app.answer("/panel/player_api.php", """{"user_info":{"auth":1,"status":"Active"},"server_info":{"timezone":"Europe/Paris"}}""")
        app.answer("/panel/player_api.php#get_live_streams", """[{"stream_id":7,"name":"Gamma","category_id":"1","tv_archive":1,"tv_archive_duration":"3"},{"stream_id":8,"name":"Eta","category_id":"1"}]""")
        val (id, playbacks) = app.start().addAndOpen(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))

        assertEquals(app.address("/panel/timeshift/$USER/$PASSWORD/45/2026-07-10:19-00/7.ts"), playbacks.replay(ChannelItem(id, "7"), lastEvening, Duration.ZERO)?.channel?.streamUrl)
        // Its address has no seconds: it starts before what was asked for, and never before the programme.
        val late = playbacks.replay(ChannelItem(id, "7"), lastEvening, 10.minutes + 37.seconds)
        assertEquals(app.address("/panel/timeshift/$USER/$PASSWORD/35/2026-07-10:19-10/7.ts"), late?.channel?.streamUrl)
        assertEquals(10.minutes, late?.from)
        assertEquals(ReplayStarts.ON_THE_MINUTE, late?.starts)
        val offMinute = ReplaySlot(lastEvening.start + 40.seconds, lastEvening.end)
        assertEquals(20.seconds, playbacks.replay(ChannelItem(id, "7"), offMinute, 50.seconds)?.from)
        assertEquals(Duration.ZERO, playbacks.replay(ChannelItem(id, "7"), offMinute, 10.seconds)?.from)
        assertNull(playbacks.replay(ChannelItem(id, "8"), lastEvening, Duration.ZERO))
        assertTrue(failureOf { playbacks.replay(ChannelItem(id, "unknown"), lastEvening, Duration.ZERO) } is ChannelUnavailable)
    }

    @Test
    fun anM3uReplayKeepsTheHeadersOfItsChannel() = runBlocking<Unit> {
        app.answer(
            "/list.m3u",
            "#EXTM3U\n#EXTINF:-1 catchup=\"append\" catchup-days=\"3\" catchup-source=\"?utc={utc}\",Alpha\n#EXTVLCOPT:http-user-agent=Fictive/1\nhttp://stream.invalid/1\n",
        )
        val graph = app.start()
        val (id, playbacks) = graph.addAndOpen(SourceEntry.M3u(app.address("/list.m3u")))
        val key = graph.channels.await().names(id).single().key

        val replay = playbacks.replay(ChannelItem(id, key), lastEvening, 10.minutes)

        assertEquals("http://stream.invalid/1?utc=${(lastEvening.start + 10.minutes).epochSeconds}", replay?.channel?.streamUrl)
        assertEquals(10.minutes, replay?.from)
        assertEquals(ReplayStarts.ANYWHERE, replay?.starts)
        assertEquals(setOf("Fictive/1"), replay?.channel?.attributes?.values?.toSet())
    }

    /** Nothing in the address says where to start: cut short, its length would be that of another end. */
    @Test
    fun anM3uReplayWhoseAddressHasNoStartIsAskedWhole() = runBlocking<Unit> {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1 catchup=\"append\" catchup-days=\"3\" catchup-source=\"?day={utc:Ymd}&for={duration}\",Alpha\nhttp://stream.invalid/1\n")
        val graph = app.start()
        val (id, playbacks) = graph.addAndOpen(SourceEntry.M3u(app.address("/list.m3u")))
        val key = graph.channels.await().names(id).single().key

        val replay = playbacks.replay(ChannelItem(id, key), lastEvening, 10.minutes)

        assertEquals("http://stream.invalid/1?day=20260710&for=2700", replay?.channel?.streamUrl)
        assertEquals(Duration.ZERO, replay?.from)
        assertEquals(ReplayStarts.AT_THE_BEGINNING, replay?.starts)
    }

    /** The middle of what is left would lead to another programme, near the end of this one. */
    @Test
    fun aPortalPlaysTheWholeProgrammeWhateverWasSeen() = runBlocking<Unit> {
        app.servePortal()
        app.answer("/portal.php#get_ordered_list", """{"js":{"total_items":"1","max_page_items":14,"data":[{"id":"1","name":"Delta","cmd":"ffmpeg http://localhost/ch/1_","tv_genre_id":"10","tv_archive":1,"tv_archive_duration":48}]}}""")
        app.answer("/portal.php#get_simple_data_table", """{"js":{"total_items":"2","max_page_items":10,"data":[
            {"id":"501","start_timestamp":"${lastEvening.start.epochSeconds}","stop_timestamp":"${lastEvening.end.epochSeconds - 300}","mark_archive":1},
            {"id":"502","start_timestamp":"${lastEvening.end.epochSeconds - 300}","stop_timestamp":"${lastEvening.end.epochSeconds + 3600}","mark_archive":1}]}}""")
        val (id, playbacks) = app.start().addAndOpen(SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        generateSequence { app.server.takeRequest(0, TimeUnit.MILLISECONDS) }.count()

        val replay = playbacks.replay(ChannelItem(id, "1"), lastEvening, 40.minutes)

        assertEquals("http://stream.invalid/play?token=FICTIVE", replay?.channel?.streamUrl)
        assertEquals(Duration.ZERO, replay?.from)
        assertEquals(ReplayStarts.AT_THE_BEGINNING, replay?.starts)
        val link = generateSequence { app.server.takeRequest(0, TimeUnit.MILLISECONDS) }.single { it.url.queryParameter("action") == "create_link" }
        assertEquals("auto /media/501.mpg", link.url.queryParameter("cmd"))
    }

    // --- what is on now

    private suspend fun AppGraph.watching() = withTimeout(TIMEOUT_MS) { sourceFlow.state.first { it is SourceState.Watching } } as SourceState.Watching

    private suspend fun AppGraph.addPortal(mac: String = MAC): String {
        val entry = SourceEntry.Stalker(app.address("/portal.php"), mac, "").resolve()
        return sources.await().add("Portal", entry.addresses.single(), entry.secrets).also { importer.await().import(it) }
    }

    private fun serveShortGuide() {
        app.servePortal()
        app.answer("/portal.php#get_short_epg", """{"js":[{"name":"News","start_timestamp":"1797249600","stop_timestamp":"1797253200"}]}""")
    }

    private fun portal(vararg actions: String) = actions.map { "/portal.php#$it" }

    /** Going through the list must not cut another device that watches from the same account. */
    @Test
    fun theShortGuideGoesThroughTheSessionOfThePlayback() = runBlocking<Unit> {
        serveShortGuide()
        val graph = app.start()
        val source = graph.addPortal()
        graph.sourceFlow.start("")
        val playbacks = graph.watching().playbacks
        app.routes()
        assertNull(playbacks.shortGuide(ChannelItem(source, "1")))
        assertEquals(emptyList<String>(), app.routes())

        playbacks.channel(ChannelItem(source, "1"))
        assertEquals(listOf("News"), playbacks.shortGuide(ChannelItem(source, "2"))?.map { it.title })

        assertEquals(portal("handshake", "get_profile", "create_link", "get_short_epg"), app.routes())
    }

    /** It is renewed by the next channel, not by what is shown of it. */
    @Test
    fun aTokenRefusedToTheShortGuideOpensNoSession() = runBlocking<Unit> {
        serveShortGuide()
        val graph = app.start()
        val source = graph.addPortal()
        graph.sourceFlow.start("")
        val playbacks = graph.watching().playbacks
        playbacks.channel(ChannelItem(source, "1"))
        app.routes()

        app.answer("/portal.php#get_short_epg") { MockResponse(code = 401) }
        repeat(2) { assertNull(playbacks.shortGuide(ChannelItem(source, "2"))) }
        assertEquals(portal("get_short_epg"), app.routes())

        serveShortGuide()
        playbacks.channel(ChannelItem(source, "2"))
        assertEquals(1, playbacks.shortGuide(ChannelItem(source, "2"))?.size)
        assertEquals(portal("handshake", "get_profile", "create_link", "get_short_epg"), app.routes())
    }

    @Test
    fun theTimesOfAShortGuideAreShiftedAsThoseOfItsSourceAre() = runBlocking<Unit> {
        serveShortGuide()
        val graph = app.start()
        val source = graph.addPortal()
        graph.sources.await().setOffset(source, 60)
        graph.sourceFlow.start("")

        val playbacks = graph.watching().playbacks
        playbacks.channel(ChannelItem(source, "1"))
        val programme = playbacks.shortGuide(ChannelItem(source, "1"))?.single()

        assertEquals(listOf(1_797_253_200L, 1_797_256_800L), programme?.let { listOf(it.start.epochSeconds, it.stop.epochSeconds) })
    }

    /** Changed from the screen of the sources, over what plays. */
    @Test
    fun theFormatAndTheTimesThatAreChosenHoldFromTheNextChannelOn() = runBlocking<Unit> {
        app.serveXtream()
        serveShortGuide()
        val graph = app.start()
        val panel = SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve().let { graph.sources.await().add("Panel", it.addresses.single(), it.secrets) }
        val portal = graph.addPortal()
        graph.sourceFlow.start("")
        val playbacks = graph.watching().playbacks
        assertTrue(playbacks.channel(ChannelItem(panel, "7")).streamUrl.endsWith("/7.ts"))
        playbacks.channel(ChannelItem(portal, "1"))
        val start = playbacks.shortGuide(ChannelItem(portal, "1"))!!.single().start

        assertEquals(SettingEnd.DONE, graph.sourceManager.changeSource(panel, SourceChange.Format(XtreamStreamFormat.HLS), pass = null).await())
        assertEquals(SettingEnd.DONE, graph.sourceManager.changeSource(portal, SourceChange.Offset(30), pass = null).await())

        assertTrue(playbacks.channel(ChannelItem(panel, "7")).streamUrl.endsWith("/7.m3u8"))
        playbacks.channel(ChannelItem(portal, "1"))
        assertEquals(start + 30.minutes, playbacks.shortGuide(ChannelItem(portal, "1"))?.single()?.start)
    }

    @Test
    fun aSourceThatIsDeletedPlaysNoMore() = runBlocking<Unit> {
        app.serveXtream()
        app.servePortal()
        val graph = app.start()
        SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve().let { graph.sources.await().add("Panel", it.addresses.single(), it.secrets) }
        val portal = graph.addPortal()
        graph.sourceFlow.start("")
        val playbacks = graph.watching().playbacks
        playbacks.channel(ChannelItem(portal, "1"))

        assertEquals(SettingEnd.DONE, graph.deleteSource(portal))

        awaitGuideOfTheStart()
        assertTrue(failureOf { playbacks.channel(ChannelItem(portal, "1")) } is ChannelUnavailable)
        assertTrue(failureOf { playbacks.shortGuide(ChannelItem(portal, "1")) } is ChannelUnavailable)
        assertEquals(emptyList<String>(), app.routes())
    }

    @Test
    fun aListHasNoShortGuideNorDoesASourceThatIsGone() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        graph.sourceFlow.start(app.address("/list.m3u"))
        val watching = graph.watching()
        app.routes()

        assertEquals(emptyList<Any>(), watching.playbacks.shortGuide(ChannelItem(watching.source.id, "any")))
        assertTrue(failureOf { watching.playbacks.shortGuide(ChannelItem("gone", "1")) } is ChannelUnavailable)

        assertEquals(emptyList<String>(), app.routes())
    }

    /** The list holds the channels of every source: each goes through its own, opened once. */
    @Test
    fun aChannelOfAnotherSourcePlaysThroughThatSource() = runBlocking<Unit> {
        app.serveXtream()
        app.servePortal()
        val graph = app.start()
        val entry = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
        graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val playbacks = (graph.sourceFlow.state.value as SourceState.Watching).playbacks
        val portal = graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets)
        assertTrue(failureOf { playbacks.channel(ChannelItem(portal, "1")) } is ChannelUnavailable)
        graph.importer.await().import(portal)
        awaitGuideOfTheStart()

        assertEquals("Delta", playbacks.channel(ChannelItem(portal, "1")).name)
        playbacks.channel(ChannelItem(portal, "2"))

        assertEquals(listOf("handshake", "get_profile", "create_link", "create_link").map { "/portal.php#$it" }, app.routes())
        assertTrue(failureOf { playbacks.channel(ChannelItem("gone", "1")) } is ChannelUnavailable)
    }

    // --- movies

    private fun movie(key: String, name: String = "Fictive Film", extension: String = "mkv") = ReadMovie(key, name, "21", null, extension)

    @Test
    fun aMovieGetsItsAddressFromTheVaultsCredentialsAndTheContainerItWasReadWith() = runBlocking<Unit> {
        app.serveXtream()
        val graph = app.start()
        val (id, playbacks) = graph.addAndOpen(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        graph.movies.await().write(id, emptyList(), flowOf(movie("2001"), movie("2002", "Second", "mp4")))
        awaitGuideOfTheStart()

        val first = playbacks.movie(id, "2001")
        val second = playbacks.movie(id, "2002")

        assertEquals("Fictive Film", first.name)
        assertEquals(app.address("/panel/movie/$USER/$PASSWORD/2001.mkv"), first.streamUrl)
        assertEquals(app.address("/panel/movie/$USER/$PASSWORD/2002.mp4"), second.streamUrl)
        // No header comes with a movie, and nothing was asked of the provider to compose its address.
        assertTrue(first.attributes.isEmpty())
        assertEquals(emptyList<String>(), app.routes())
    }

    @Test
    fun aMovieThatLeftTheCatalogueOrWasNeverInItFailsByItsTypeWithoutARequest() = runBlocking<Unit> {
        app.serveXtream()
        val graph = app.start()
        val (id, playbacks) = graph.addAndOpen(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        graph.movies.await().write(id, emptyList(), flowOf(movie("2001")))
        graph.movies.await().write(id, emptyList(), flowOf(movie("2002")))
        awaitGuideOfTheStart()

        assertTrue(failureOf { playbacks.movie(id, "2001") } is MovieUnavailable)
        assertTrue(failureOf { playbacks.movie(id, "unknown") } is MovieUnavailable)
        assertTrue(failureOf { playbacks.movie("gone", "2002") } is ChannelUnavailable)
        assertEquals(emptyList<String>(), app.routes())
    }

    @Test
    fun anM3uOrAStalkerSourceHasNoMovies() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        val (id, playbacks) = graph.addAndOpen(SourceEntry.M3u(app.address("/list.m3u")))
        // Even a row put there does not make an address: the reader of that source cannot compose one.
        graph.movies.await().write(id, emptyList(), flowOf(movie("2001")))
        app.servePortal()
        val entry = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
        val portal = graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets)
        graph.movies.await().write(portal, emptyList(), flowOf(movie("2001")))

        assertTrue(failureOf { playbacks.movie(id, "2001") } is MovieUnavailable)
        assertTrue(failureOf { playbacks.movie(portal, "2001") } is MovieUnavailable)
    }
}
