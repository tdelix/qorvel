package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The movies as screens that are made again find them: on the category they were on, and the movie that played plays on if it is shown still. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MoviesHostTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val action = MovieCategory("1", "Action")
    private val beta = MovieEntry("1-2", "Beta", "1", "mkv")
    private val told = mutableListOf<Boolean>()
    private val opened = mutableListOf<Pair<String, Long>>()

    private fun source(isShown: Boolean, asked: () -> Unit = {}) = MoviesSource(
        catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
        categories = { listOf(action) },
        inCategory = { _, _ -> flowOf(MoviePage(listOf(beta), isWhole = true)) },
        begun = flowOf(emptyList()),
        resumeOf = { null },
        posters = MoviePosters({ FakeLogoLoader() }, { null }),
        detailsOf = { null },
        player = MoviePlayerSource(
            engine = { FakePlaybackEngine() },
            itemOf = { movie, from -> opened += movie.key to from; error("no stream here") },
            keep = { _, _, _ -> },
            forget = {},
            resumeOf = { if (it == beta) MovieResume(90_000, 7_200_000, 1) else null },
            trackLanguages = emptyFlow(),
        ),
        isShown = { asked(); isShown },
    )

    private var current by mutableStateOf(source(isShown = true))

    private fun show(last: LastCategory, isShown: Boolean) {
        current = source(isShown)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { MoviesHost(current, RenderLevel.STANDARD, remember { MoviesPlace(last) }, onTop = {}, onSearch = {}, onPlaying = { told += it }) } }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    @Test
    fun theMovieThatPlayedPlaysOnFromWhereItStoppedIfTheProfileIsShownItStill() {
        val last = LastCategory(action, beta)
        show(last, isShown = true)
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("1-2" to 90_000L), opened)
        assertEquals(listOf(true), told)
    }

    /** Made again while the app is behind, it asks for nothing: the movie opens once the app is in front, one connection, once. */
    @Test
    fun theMovieThatPlayedAsksForNothingWhileTheAppIsBehindAndOpensOnceInFront() {
        current = source(isShown = true)
        var isShown by mutableStateOf(false)
        val last = LastCategory(action, beta)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { if (isShown) MoviesHost(current, RenderLevel.STANDARD, remember { MoviesPlace(last) }, onTop = {}, onSearch = {}, onPlaying = { told += it }) } }
        }
        controller.windowFocusChanged(true)
        controller.pause().stop()
        isShown = true
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("nothing asked for behind", emptyList<Pair<String, Long>>(), opened)

        controller.start().resume()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(listOf("1-2" to 90_000L), opened)
    }

    /** What was kept plays once: a source that is another one meanwhile does not play it a second time. */
    @Test
    fun theMovieThatPlayedIsNotPlayedAgainWhenTheSourceChanges() {
        val last = LastCategory(action, beta)
        show(last, isShown = true)
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        var asked = 0
        current = source(isShown = true) { asked++ }
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("the other source was not asked about it", 0, asked)
        assertEquals(listOf("1-2" to 90_000L), opened)
    }

    @Test
    fun aMovieThatIsNotShownAnyMoreDoesNotPlayWhateverWasKept() {
        val last = LastCategory(action, beta)
        show(last, isShown = false)
        compose.waitForIdle()
        assertEquals(emptyList<Pair<String, Long>>(), opened)
        assertEquals(emptyList<Boolean>(), told)
        assertNull(last.playing)
    }
}
