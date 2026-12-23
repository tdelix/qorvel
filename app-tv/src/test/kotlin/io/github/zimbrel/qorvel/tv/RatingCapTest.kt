package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUP_TAG
import io.github.zimbrel.qorvel.tv.live.BLOCKED_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The rating cap over the whole app, from the guide to the stream that is asked for. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class RatingCapTest : ProfilesAppTest() {

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)

    @Volatile
    private var later = Duration.ZERO

    private fun programme(from: Long, to: Long, title: String, rating: String?) =
        """<programme start="${now.plusMinutes(from).format(XMLTV)}" stop="${now.plusMinutes(to).format(XMLTV)}" channel="one.fr"><title>$title</title>""" +
            rating?.let { """<rating system="CSA"><value>$it</value></rating>""" }.orEmpty() + "</programme>"

    /** Alpha, its programme of now for all, the one before and the one after for 16 years and over. */
    private fun showAlpha() {
        app.clock = object : Clock { override fun now() = Clock.System.now() + later }
        graph = app.start()
        val replays = """catchup="default" catchup-days="3" catchup-source="${app.address("/replay")}/{utc}.ts""""
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\" $replays,Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml", "<tv><channel id=\"one.fr\"/>${programme(-90, -30, "Film noir", "-16")}${programme(-30, 60, "Journal", "Tout public")}${programme(60, 180, "Polar", "-16")}</tv>")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        await("Film noir")
    }

    /** The streams asked for since the last call. */
    private fun streams(): List<String> {
        return app.routes().filter { it == "/alpha.ts" || it.startsWith("/replay/") }.distinct()
    }

    private fun awaitStream(start: String) = compose.waitUntil(TIMEOUT_MS) { streams().any { it.startsWith(start) } }

    private fun awaitBlocked() = compose.waitUntilExactlyOneExists(hasTestTag(BLOCKED_TAG), TIMEOUT_MS)

    private fun alpha() = runBlocking { graph.channelLists().filterNotNull().first().channels.entries.first { it.value.name == "Alpha" }.key }

    private fun isCapped(cap: Int?) = runBlocking {
        val pass = graph.pin(inUse()).attempt(Pin.of(CODE)!!) as? PinAttempt.Right ?: PinAttempt.Right(graph.createPin(inUse(), Pin.of(CODE)!!).await()!!)
        graph.capRating(inUse(), cap, pass.pass).await()
    }

    @Test
    fun aProgrammeAboveTheCapThatStartsIsBlockedUntilThePinIsGiven() {
        showAlpha()
        assertFalse("without a PIN", runBlocking { graph.capRating(inUse(), 12).await() })
        assertTrue(isCapped(12))
        awaitCursor("Alpha")
        watchFullScreen { press(Remote.OK) }
        awaitStream("/alpha.ts")
        compose.onNode(hasTestTag(BLOCKED_TAG)).assertDoesNotExist()

        later = 61.minutes
        // Read at once, rather than when the clock is next looked at.
        runBlocking { graph.guides.await().run { all().single().let { update(it.id, offsetMinutes = 0, refreshIntervalMs = 86_400_000) } } }
        awaitBlocked()
        await("Déconseillé aux moins de 16 ans")

        streams()
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntilDoesNotExist(hasTestTag(BLOCKED_TAG), TIMEOUT_MS)
        awaitStream("/alpha.ts")

        leaveAndComeBack()
        awaitBlocked()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
    }

    @Test
    fun aReplayAboveTheCapIsBlockedToo() {
        showAlpha()
        assertTrue(isCapped(12))
        awaitCursor("Alpha")
        await("Film noir")
        press(Remote.RIGHT, Remote.UP, Remote.OK)
        awaitBlocked()
        assertEquals(emptyList<String>(), streams())
        // The whole screen, then the PIN.
        watchFullScreen { press(Remote.OK) }
        awaitPin()
        pin(CODE)
        awaitStream("/replay/")
    }

    /** What was blocked under the former cap is asked for again under the new one. */
    @Test
    fun withoutItsCapAProfileWatchesEverything() {
        showAlpha()
        later = 61.minutes
        assertTrue(isCapped(12))
        awaitCursor("Alpha")
        press(Remote.OK)
        awaitBlocked()
        assertFalse("without the PIN", runBlocking { graph.capRating(inUse(), null).await() })
        assertTrue(isCapped(null))
        awaitCursor("Alpha")
        press(Remote.OK)
        awaitStream("/alpha.ts")
        compose.onNode(hasTestTag(BLOCKED_TAG)).assertDoesNotExist()
    }

    /** Launched from the channels watched last as from any group: the programme above the cap waits for the PIN. */
    @Test
    fun aProgrammeAboveTheCapAsksForThePinFromTheChannelsWatchedLastToo() {
        app.clock = object : Clock { override fun now() = Clock.System.now() + 61.minutes }
        graph = app.start()
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml", "<tv><channel id=\"one.fr\"/>${programme(-30, 60, "Journal", "Tout public")}${programme(60, 180, "Polar", "-16")}</tv>")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        val alpha = alpha()
        runBlocking { graph.watched(inUse(), alpha, 10.seconds).join() }
        // A new cap opens the screens again, which read what was watched.
        assertTrue(isCapped(12))
        awaitCursor("Alpha")

        press(Remote.LEFT)
        await(RECENT)
        repeat(4) { if (compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText(RECENT, substring = true)).fetchSemanticsNodes().isEmpty()) press(Remote.UP) }
        compose.onNode(hasTestTag(LIST_CURSOR_TAG) and hasText(RECENT, substring = true)).assertExists()
        press(Remote.RIGHT)
        awaitCursor("Alpha")
        streams()
        press(Remote.OK)
        // Its guide may still be on its way, which blocks it too.
        await("Programme verrouillé")
        assertEquals(emptyList<String>(), streams())
    }

    /** Alpha, a programme above the cap on now, in the playlist « Soirée » too, for a profile that has a cap. */
    private fun showPlaylist() {
        app.clock = object : Clock { override fun now() = Clock.System.now() + 61.minutes }
        graph = app.start()
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml", "<tv><channel id=\"one.fr\"/>${programme(-30, 60, "Journal", "Tout public")}${programme(60, 180, "Polar", "-16")}</tv>")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        runBlocking { of(inUse()).playlists.create("Soirée", listOf(Delivered(alpha(), "Alpha"))) }
        assertTrue(isCapped(12))
        awaitCursor("Alpha")
        runBlocking { graph.channelLists().filterNotNull().first { it.playlists.isNotEmpty() } }
        compose.waitForIdle()
    }

    /** Whatever leads to it: neither the window nor the whole screen plays it. */
    private fun assertBlocked() {
        await("Programme verrouillé")
        watchFullScreen { press(Remote.OK) }
        awaitPin()
        assertEquals(emptyList<String>(), streams())
    }

    @Test
    fun aProgrammeAboveTheCapAsksForThePinFromAPlaylistToo() {
        showPlaylist()
        press(Remote.LEFT, Remote.UP, Remote.UP)
        awaitCursor("Soirée")
        press(Remote.RIGHT)
        streams()
        press(Remote.OK)
        assertBlocked()
    }

    @Test
    fun aProgrammeAboveTheCapAsksForThePinFromAPlaylistOfTheGuideToo() {
        showPlaylist()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Guide) }
        await("Polar")
        press(Remote.LEFT, Remote.UP, Remote.UP)
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_GROUP_TAG) and hasText("Soirée"), TIMEOUT_MS)
        press(Remote.RIGHT)
        streams()
        press(Remote.OK)
        assertBlocked()
    }

    /** Its SD alone is an adult one: the HD the line plays first is not, and its programme has no rating. */
    @Test
    fun aLineWithAnAdultQualityAsksForThePinForAProgrammeWithoutARating() {
        graph = app.start()
        val qualities = "#EXTINF:-1 tvg-id=\"one.fr\" group-title=\"News\",Lima HD\n${app.address("/hd.ts")}\n#EXTINF:-1 tvg-id=\"one.fr\" group-title=\"Adult XXX\",Lima SD\n${app.address("/sd.ts")}\n"
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"two.fr\" group-title=\"News\",Alpha\n${app.address("/alpha.ts")}\n$qualities")
        app.answer("/guide.xml", "<tv><channel id=\"one.fr\"/>${programme(-30, 60, "Débat", rating = null)}</tv>")
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        assertTrue(isCapped(12))
        compose.runOnIdle { graph.showAdults((runBlocking { graph.pin(inUse()).attempt(Pin.of(CODE)!!) } as PinAttempt.Right).pass) }
        awaitCursor("Alpha")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.channelLists().filterNotNull().first() }.channels.values.any { it.name == "Lima" && it.variants.size == 2 } }
        press(Remote.DOWN)
        awaitCursor("Lima")
        await("Débat")

        fun asked() = app.routes().filter { it == "/hd.ts" || it == "/sd.ts" }
        watchFullScreen { press(Remote.OK) }
        await("Programme verrouillé")
        assertEquals(emptyList<String>(), asked())
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { "/hd.ts" in asked() }
    }

    /** The first download of the guide goes on until [then] is over: nobody knows yet what the channel shows, above the cap. */
    private fun whileTheGuideDownloads(then: () -> Unit) {
        val release = CountDownLatch(1)
        graph = app.start()
        app.answer("/list.m3u", "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${app.address("/alpha.ts")}\n")
        app.answer("/guide.xml") {
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(body = "<tv><channel id=\"one.fr\"/>${programme(-30, 60, "Polar", "-16")}</tv>")
        }
        try {
            show(app.address("/list.m3u"))
            awaitCursor("Alpha")
            assertTrue(isCapped(12))
            awaitCursor("Alpha")
            then()
        } finally {
            release.countDown()
        }
    }

    /** What is asked for over a moment: long enough for a stream, were nothing holding it. */
    private fun askedMeanwhile(): List<String> {
        val end = System.nanoTime() + STILL_NS
        return buildList { compose.waitUntil(TIMEOUT_MS) { addAll(streams()); System.nanoTime() > end } }
    }

    /** OK pressed before the first download of the guide ends: the channel waits for it, rather than play what nobody rated yet. */
    @Test
    fun aChannelOpenedBeforeItsGuideWasEverReadWaitsForIt() {
        whileTheGuideDownloads {
            press(Remote.OK)
            await("Vérification du programme en cours")
            assertEquals("while the guide downloads", emptyList<String>(), askedMeanwhile())
        }
        await("Programme verrouillé")
        assertEquals(emptyList<String>(), streams())
    }

    /** The PIN was given for what nobody knew yet: once the guide tells a programme above the cap, it is asked for again, for that one. */
    @Test
    fun thePinSparesTheWaitForTheGuideAndNotTheCap() {
        whileTheGuideDownloads {
            watchFullScreen { press(Remote.OK) }
            await("Vérification du programme en cours")
            press(Remote.OK)
            awaitPin()
            pin(CODE)
            awaitStream("/alpha.ts")
        }
        awaitBlocked()
        await("Déconseillé aux moins de 16 ans")
        streams()
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntilDoesNotExist(hasTestTag(BLOCKED_TAG), TIMEOUT_MS)
        awaitStream("/alpha.ts")
    }

    private companion object {
        const val STILL_NS = 2_000_000_000L
        const val RECENT = "Récent"
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
