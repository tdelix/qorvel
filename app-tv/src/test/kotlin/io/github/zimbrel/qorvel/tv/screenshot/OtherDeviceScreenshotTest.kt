package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.movies.Card
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerScreen
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesSource
import io.github.zimbrel.qorvel.tv.movies.RemoteRest
import io.github.zimbrel.qorvel.tv.movies.SeenPosters
import io.github.zimbrel.qorvel.tv.movies.TitlesMenus
import io.github.zimbrel.qorvel.tv.movies.rememberListGestures
import io.github.zimbrel.qorvel.tv.movies.rememberPosters
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.series.MissedEpisode
import io.github.zimbrel.qorvel.tv.series.SampleSeries
import io.github.zimbrel.qorvel.tv.series.SeriesCard
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** What another device of the household stopped, resumed on this one. */
class OtherDeviceScreenshotTest : ScreenshotTest() {
    private val movie = MovieEntry("12", "Le Dernier Train", "1", "mkv")

    private fun player(elsewhere: MovieResume?) = MoviePlayerSource(
        engine = { FakePlaybackEngine() }, itemOf = { _, _ -> error("no stream here") }, keep = { _, _, _ -> }, seen = {}, resumeOf = { null }, trackLanguages = emptyFlow(), elsewhere = { elsewhere },
    )

    private fun source(device: String?, missedOn: String? = null) = MoviesSource(
        catalogue = emptyFlow(), categories = { emptyList() }, inCategory = { _, _ -> emptyFlow() }, begun = emptyFlow(),
        resumeOf = { MovieResume(5_025_000, 7_200_000, 1L, device) },
        posters = MoviePosters({ FakeLogoLoader() }, { null }),
        detailsOf = { MovieDetails("Un train de nuit part à l’aube, sans que personne ne sache où il va.", 120.minutes, 2019) },
        player = player(null),
        missed = { flowOf(missedOn?.let { MovieResume(6_330_000, 7_200_000, 2L, it) }) },
    )

    @Composable
    private fun InLanguage(language: String, fontScale: Float = 1f, content: @Composable () -> Unit) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { AppScreen(content = content) }
    }

    @Composable
    private fun Page(device: String?, missedOn: String? = null) {
        val source = remember { source(device, missedOn) }
        val posters = rememberPosters(source, RenderLevel.STANDARD, remember { SeenPosters() }, remember { RemoteRest() })
        Card(movie, source, MovieCategory("1", "Action"), posters, RenderLevel.STANDARD, remember { FocusRequester() }) { _, _ -> }
    }

    @Test
    fun aMovieStoppedElsewhere() {
        screenshot("other-device-movie") { InLanguage("fr") { Page("Salon") } }
        screenshot("other-device-movie-large") { InLanguage("de", fontScale = 2f) { Page("Fernseher im Wohnzimmer oben") } }
    }

    @Composable
    private fun Series(device: String?, missedOn: String? = null) {
        val sample = remember { SampleSeries(MoviePosters({ FakeLogoLoader() }, { null })).apply { last = "103"; resumes.value = mapOf("103" to MovieResume(760_000, 2_460_000, 1L, device)); missed.value = missedOn?.let { MissedEpisode("201", MovieResume(1_210_000, 2_520_000, 2L, it)) } } }
        val source = remember { sample.source() }
        val posters = rememberPosters(source, RenderLevel.STANDARD, remember { SeenPosters() }, remember { RemoteRest() })
        SeriesCard(sample.alpha, source, null, posters, RenderLevel.STANDARD, left = null, isListed = false, onListed = {}, hasRemote = true, rememberListGestures(null, rememberCoroutineScope().let { scope -> remember { TitlesMenus(scope) } })) {}
    }

    @Test
    fun anEpisodeStoppedElsewhere() {
        screenshot("other-device-series") { InLanguage("fr") { Series("Salon") } }
        screenshot("other-device-series-large") { InLanguage("de", fontScale = 2f) { Series("Fernseher im Wohnzimmer oben") } }
    }

    /** Heard of only once this device had gone on from an older place: one more button. */
    @Test
    fun whatAnotherDeviceStoppedIsHeardOfTooLate() {
        listOf("fr", "de").forEach { language ->
            screenshot("other-device-missed-movie-$language") { InLanguage(language) { Page(null, missedOn = "Salon") } }
            screenshot("other-device-missed-series-$language") { InLanguage(language) { Series(null, missedOn = "Salon") } }
        }
        screenshot("other-device-missed-movie-large") { InLanguage("de", fontScale = 2f) { Page(null, missedOn = "Fernseher im Wohnzimmer oben") } }
        screenshot("other-device-missed-series-large") { InLanguage("de", fontScale = 2f) { Series(null, missedOn = "Fernseher im Wohnzimmer oben") } }
    }

    @Test
    fun aMovieThatMayPlayElsewhere() {
        @Composable
        fun Playing(device: String) = MoviePlayerScreen(remember { player(MovieResume(5_025_000, 7_200_000, 1L, device)) }, movie, startMs = 5_025_000, RenderLevel.STANDARD) {}
        listOf("fr", "en", "nl", "de", "es").forEach { language -> screenshot("other-device-notice-$language") { InLanguage(language) { Playing("Salon") } } }
        screenshot("other-device-notice-large") { InLanguage("fr", fontScale = 2f) { Playing("Téléviseur de la chambre d’amis au premier étage") } }
    }
}
