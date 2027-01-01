package io.github.zimbrel.qorvel.ui.series

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.shareAnEntry
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import io.github.zimbrel.qorvel.ui.movies.LocalTitleWords
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MovieSession
import io.github.zimbrel.qorvel.ui.movies.SampleOrganizer
import io.github.zimbrel.qorvel.ui.movies.SampleOwnTitles
import io.github.zimbrel.qorvel.ui.movies.SortPanel
import io.github.zimbrel.qorvel.ui.movies.TitleWords
import io.github.zimbrel.qorvel.ui.movies.TitlesTabs
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** The series in the frame of the app, as [io.github.zimbrel.qorvel.ui.movies.MoviesCaptureTest] has the movies. */
class SeriesCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val sample = SampleSeries()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
    }

    @AfterTest
    fun restore() {
        scope.cancel()
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    /** 21:38 in France. */
    private val evening = object : Clock { override fun now() = Instant.parse("2026-01-15T20:38:20Z") }

    private fun shown(name: String, width: Int, height: Int, fontScale: Float = 1f, held: HeldSeries = HeldSeries(), playing: MoviePlaying = sample.still(), isWhole: Boolean = false) =
        capture(name, width, height, fontScale) {
            CompositionLocalProvider(LocalDeviceClock provides evening) {
                MainFrame(MainEntry.SERIES, {}, reduced = if (isWhole) null else ({ ReducedBar("Hexa", {}) }), isFullscreen = isWhole) {
                    SeriesScreen(sample.source(), held, playing, {}, tabs = if (shareAnEntry(rememberWindowSizeClass())) TitlesTabs(MainEntry.SERIES) {} else null)
                }
            }
        }

    private fun page() = HeldSeries().also { it.open(sample.one) }

    private fun episode(key: String): EpisodeEntry = sample.episodes.first { it.key == key }

    private fun playing(): MoviePlaying {
        val engine = FakePlaybackEngine<Any>()
        val player = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null })
        val session = MovieSession(scope, engine, player, sample.played(episode("2-4")), 1_122_000).also { it.start() }
        engine.durationMs = 2_880_000
        engine.isSeekable = true
        engine.pause()
        return sample.playing(session)
    }

    private fun inLanguage(tag: String) = Locale.setDefault(Locale.forLanguageTag(tag))

    @Test fun rows360() = shown("series-360", 360, 740)

    @Test fun rowsSideways() = shown("series-740x360", 740, 360)

    @Test fun rows600() = shown("series-600", 600, 960)

    @Test fun rows840() = shown("series-840", 840, 1200)

    @Test fun rows1280() = shown("series-1280x800", 1280, 800)

    @Test fun rowsInGermanText200() { inLanguage("de-DE"); shown("series-360-text200-de", 360, 740, fontScale = 2f) }

    private val latest = ShownSort(TitleSort(TitleOrder.ADDED), TitleOrder.entries)

    @Test fun sorted360() { sample.sort = MutableStateFlow(latest); shown("series-sorted-360", 360, 740) }

    @Test fun sorted1280() { sample.sort = MutableStateFlow(latest); shown("series-sorted-1280x800", 1280, 800) }

    /** The latest series are not only the new ones: it is said beside them. */
    private fun orders(name: String, fontScale: Float = 1f) = capture(name, 360, 740, fontScale) {
        CompositionLocalProvider(LocalTitleWords provides TitleWords.SERIES) { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { SortPanel(latest) {} } }
    }

    @Test fun ordersInEachLanguage() = listOf("fr", "en", "nl", "de", "es").forEach { inLanguage(it); orders("series-orders-360-$it") }

    @Test fun ordersInGermanText200() { inLanguage("de-DE"); orders("series-orders-360-text200-de", fontScale = 2f) }

    /** The favourites and a playlist of a viewer, who arranges the categories too. */
    private fun withLists() {
        sample.lists = SampleOwnTitles(listOf(sample.one, sample.of(sample.categories[3])[1]), "Week-end" to listOf(sample.one))
        sample.organizer = SampleOrganizer(sample.shown, "source")
    }

    @Test fun lists360() { withLists(); shown("series-lists-360", 360, 740) }

    @Test fun lists1280() { withLists(); shown("series-lists-1280x800", 1280, 800) }

    @Test fun pageWithLists360() { withLists(); shown("series-page-lists-360", 360, 740, held = page()) }

    @Test fun pageWithListsSideways() { withLists(); shown("series-page-lists-740x360", 740, 360, held = page()) }

    @Test fun pageWithLists600() { withLists(); shown("series-page-lists-600", 600, 960, held = page()) }

    @Test fun pageWithLists1280() { withLists(); shown("series-page-lists-1280x800", 1280, 800, held = page()) }

    @Test fun pageWithListsInGermanText200() { inLanguage("de-DE"); withLists(); shown("series-page-lists-360-text200-de", 360, 740, fontScale = 2f, held = page()) }

    @Test fun page360() = shown("series-page-360", 360, 740, held = page())

    @Test fun pageSideways() = shown("series-page-740x360", 740, 360, held = page())

    @Test fun page600() = shown("series-page-600", 600, 960, held = page())

    @Test fun page840() = shown("series-page-840", 840, 1200, held = page())

    @Test fun page1280() = shown("series-page-1280x800", 1280, 800, held = page())

    @Test fun pageInGermanText200() { inLanguage("de-DE"); shown("series-page-360-text200-de", 360, 740, fontScale = 2f, held = page()) }

    @Test fun pageSidewaysInGermanText200() { inLanguage("de-DE"); shown("series-page-740x360-text200-de", 740, 360, fontScale = 2f, held = page()) }

    @Test fun page840InGermanText200() { inLanguage("de-DE"); shown("series-page-840-text200-de", 840, 1200, fontScale = 2f, held = page()) }

    @Test fun page1280InGermanText200() { inLanguage("de-DE"); shown("series-page-1280x800-text200-de", 1280, 800, fontScale = 2f, held = page()) }

    @Test fun pageOfAnotherDeviceInGermanText200() {
        inLanguage("de-DE")
        sample.watched.value = WatchedSeries("2-4", EpisodeMarks(mapOf("2-4" to MovieResume(1_122_000, 2_880_000, 2, "Fernseher im Wohnzimmer")), emptySet()))
        shown("series-elsewhere-360-text200-de", 360, 740, fontScale = 2f, held = page())
    }

    private fun missed() = page().also { sample.misses("2-6", MovieResume(1_800_000, 2_880_000, 3, "Salon")) }

    @Test fun pageOfAMissedPlace360() = shown("series-missed-360", 360, 740, held = missed())

    @Test fun pageOfAMissedPlace1280() = shown("series-missed-1280x800", 1280, 800, held = missed())

    @Test fun pageOfAMissedPlaceInGermanText200() { inLanguage("de-DE"); shown("series-missed-360-text200-de", 360, 740, fontScale = 2f, held = missed()) }

    @Test fun episodes360() = shown("series-episodes-360", 360, 740, held = page().also { it.placeIn(sample.one).apply { top = "2-2"; known = sample.known.value; watched = sample.watched.value } })

    @Test fun failed360() { sample.known.value = SeriesEpisodes.Known(null, isReading = false, hasFailed = true); shown("series-page-failed-360", 360, 740, held = page()) }

    @Test fun playing360() = shown("series-playing-360", 360, 740, held = page(), playing = playing())

    @Test fun playingSideways() = shown("series-playing-740x360", 740, 360, held = page(), playing = playing(), isWhole = true)

    @Test fun playing600() = shown("series-playing-600", 600, 960, held = page(), playing = playing())

    @Test fun playing1280() = shown("series-playing-1280x800", 1280, 800, held = page(), playing = playing())

    @Test fun next360() = shown("series-next-360", 360, 740, held = page(), playing = sample.still(ended = episode("2-8")))

    @Test fun nextSideways() = shown("series-next-740x360", 740, 360, held = page(), playing = sample.still(ended = episode("2-8")))

    @Test fun next1280() = shown("series-next-1280x800", 1280, 800, held = page(), playing = sample.still(ended = episode("2-8")))

    @Test fun nextInGermanText200() { inLanguage("de-DE"); shown("series-next-360-text200-de", 360, 740, fontScale = 2f, held = page(), playing = sample.still(ended = episode("2-8"))) }
}
