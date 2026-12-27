package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf

/** The movies in the frame of the app, in French, at the widths of a phone and of a tablet, held upright and sideways. */
class MoviesCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val sample = SampleMovies()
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

    private fun shown(
        name: String, width: Int, height: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr,
        source: MoviesSource = sample.source(), playing: MoviePlaying = sample.still(), isWhole: Boolean = false, held: HeldMovies = HeldMovies(),
        stillFor: Int = 4,
    ) = capture(name, width, height, fontScale, direction, stillFor) {
        CompositionLocalProvider(LocalDeviceClock provides evening) { MainFrame(MainEntry.MOVIES, {}, reduced = if (isWhole) null else ({ ReducedBar("Hexa", {}) }), isFullscreen = isWhole) { MoviesScreen(source, held, playing, {}) } }
    }

    /** 21:38 in France. */
    private val evening = object : Clock { override fun now() = Instant.parse("2026-01-15T20:38:20Z") }

    private fun sheet() = HeldMovies().also { it.open(sample.movie) }

    /** A movie paused at the same place each time, or that cannot be played. */
    private fun playing(canMove: Boolean = true, fails: Boolean = false, hasTracks: Boolean = false, waits: Boolean = false): MoviePlaying {
        val engine = FakePlaybackEngine<Any>()
        val player = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null })
        val session = MovieSession(scope, engine, player, sample.movie, 2_580_000).also { it.start() }
        engine.durationMs = 6_720_000
        engine.isSeekable = canMove
        if (hasTracks) engine.offerTracks(listOf("fr", "en").map { PlaybackTrack("audio:$it", TrackKind.AUDIO, it, null) } + PlaybackTrack("subtitle:nl", TrackKind.SUBTITLE, "nl", null))
        if (fails) engine.fail(PlaybackError.FORMAT) else if (waits) engine.buffer() else engine.pause()
        return sample.playing(session)
    }

    @Test fun rows360() = shown("movies-360", 360, 740)

    @Test fun rowsSideways() = shown("movies-740x360", 740, 360)

    @Test fun rows600() = shown("movies-600", 600, 960)

    @Test fun rows800() = shown("movies-800x1280", 800, 1280)

    @Test fun rows1280() = shown("movies-1280x800", 1280, 800)

    @Test fun rowsText130() = shown("movies-360-text130", 360, 740, fontScale = 1.3f)

    @Test fun rowsText200() = shown("movies-360-text200", 360, 740, fontScale = 2f)

    @Test fun rowsRightToLeft() = shown("movies-360-rtl", 360, 740, direction = LayoutDirection.Rtl)

    @Test fun category360() = shown("movies-category-360", 360, 740, held = HeldMovies().also { it.openCategory(sample.categories[0]) })

    @Test fun found360() = shown("movies-found-360", 360, 740, held = HeldMovies().also { it.text.setTextAndPlaceCursorAtEnd("phare") })

    @Test fun series360() = shown("movies-series-360", 360, 740, held = HeldMovies().also { it.tab = TitlesTab.SERIES })

    @Test fun none360() = shown("movies-none-360", 360, 740, source = sample.source(flowOf(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED))))

    @Test fun failedText200() = shown("movies-failed-740x360-text200", 740, 360, fontScale = 2f, source = sample.source(flowOf(MoviesShown(emptyList(), MoviesNotice.FAILED))))

    @Test fun sheet360() = shown("movie-360", 360, 740, held = sheet())

    @Test fun sheetSideways() = shown("movie-740x360", 740, 360, held = sheet())

    @Test fun sheet600() = shown("movie-600", 600, 960, held = sheet())

    @Test fun sheet840() = shown("movie-840", 840, 1200, held = sheet())

    @Test fun sheet1280() = shown("movie-1280x800", 1280, 800, held = sheet())

    @Test fun sheetText130() = shown("movie-360-text130", 360, 740, fontScale = 1.3f, held = sheet())

    @Test fun sheetText200() = shown("movie-360-text200", 360, 740, fontScale = 2f, held = sheet())

    @Test fun sheetWithoutSummary360() {
        sample.details = MovieDetails(summary = null, duration = 112.minutes, year = 2019)
        shown("movie-no-summary-360", 360, 740, held = sheet())
    }

    @Test fun playing360() = shown("movie-playing-360", 360, 740, playing = playing(), held = sheet())

    @Test fun playingSideways() = shown("movie-playing-740x360", 740, 360, playing = playing(), isWhole = true, held = sheet())

    @Test fun playing600() = shown("movie-playing-600", 600, 960, playing = playing(), held = sheet())

    @Test fun playing840() = shown("movie-playing-840", 840, 1200, playing = playing(), held = sheet())

    @Test fun playing1280() = shown("movie-playing-1280x800", 1280, 800, playing = playing(), held = sheet())

    @Test fun playingText200() = shown("movie-playing-360-text200", 360, 740, fontScale = 2f, playing = playing(), held = sheet())

    /** The longest of the texts beside the length of the movie. */
    @Test fun playingInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        shown("movie-playing-360-text200-de", 360, 740, fontScale = 2f, playing = playing(), held = sheet())
    }

    /** What it waits for is said once it lasts: the picture is taken after. */
    @Test fun waiting360() = shown("movie-waiting-360", 360, 740, playing = playing(waits = true), held = sheet(), stillFor = 8)

    @Test fun waitingSideways() = shown("movie-waiting-740x360", 740, 360, playing = playing(waits = true), isWhole = true, held = sheet(), stillFor = 8)

    @Test fun tracks360() = shown("movie-tracks-360", 360, 740, playing = playing(hasTracks = true), held = sheet())

    @Test fun tracksSideways() = shown("movie-tracks-740x360", 740, 360, playing = playing(hasTracks = true), isWhole = true, held = sheet())

    @Test fun tracks840() = shown("movie-tracks-840", 840, 1200, playing = playing(hasTracks = true), held = sheet())

    @Test fun tracks1280() = shown("movie-tracks-1280x800", 1280, 800, playing = playing(hasTracks = true), held = sheet())

    @Test fun tracksText200() = shown("movie-tracks-360-text200", 360, 740, fontScale = 2f, playing = playing(hasTracks = true), held = sheet())

    @Test fun playFailed360() = shown("movie-failed-360", 360, 740, playing = playing(fails = true), held = sheet())

    @Test fun cannotMove360() = shown("movie-cannot-move-360", 360, 740, playing = playing(canMove = false), held = sheet())
}
