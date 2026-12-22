package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The wall of the movies: where the remote goes in it, what is asked for its posters and what they show. Fictive movies. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class DiagTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var categories = listOf(MovieCategory("1", "Action"))
    private var all = movies(12)
    private val begun = MutableStateFlow(emptyList<BegunMovie>())

    /** The movies whose address was read. */
    private val addressed = mutableListOf<String>()
    private var loader: LogoLoader = Waiting()
    private var isShown by mutableStateOf(true)

    private fun movies(count: Int, category: String = "1") = (1..count).map { MovieEntry("$category-$it", "Film ${it.toString().padStart(4, '0')}", category, "mkv") }

    /** Never ends. */
    private class Waiting : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null
        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = awaitCancellation()
    }

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr, place: MoviesPlace = MoviesPlace()) {
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { categories },
            inCategory = { key, _ -> flowOf(MoviePage(all.filter { it.categoryKey == key }, isWhole = true)) },
            search = { text -> all.filter { text in it.name } },
            begun = begun,
            resumeOf = { movie -> begun.value.firstOrNull { it.movie == movie }?.resume },
            posters = MoviePosters({ loader }) { addressed += it.key; address(it) },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        if (isShown) MoviesScreen(source, RenderLevel.STANDARD, place, onTop = {}, onPlay = { _, _ -> })
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun address(movie: MovieEntry) = Logo.of("http://poster.invalid/${movie.key}.jpg").takeIf { movie.key != "1-2" }

    private fun press(key: Key, millis: Long = 50) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    /** What the remote is on. */
    private fun on() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun awaitOn(text: String) = until({ "on ${on()}, not on $text" }) { on() == listOf(text) }

    private fun until(what: () -> String, isSo: () -> Boolean) = try {
        compose.waitUntil(5_000, isSo)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError(what(), e)
    }

    private fun film(number: Int) = "Film ${number.toString().padStart(4, '0')}"

    private fun enter() {
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionRight)
        awaitOn(film(1))
    }

    private fun texts(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun boundsOf(number: Int) = compose.onNode(hasText(film(number))).getBoundsInRoot()

    @Test
    fun one() = trace(listOf(Key.DirectionRight))
    @Test
    fun two() = trace(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionLeft))
    @Test
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun three() = trace(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionLeft))
    @Test
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun four() = trace(listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionDown))

    private fun trace(keys: List<Key>) {
        val place = MoviesPlace()
        show(place = place)
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        val log = mutableListOf<String>()
        fun note(what: String) { log += "$what:${on()}/${place.level.name.take(2)}/${place.movie?.name}/${place.shown?.movies?.size}" }
        note("0")
        for (key in keys) {
            compose.onNode(isFocused()).performKeyInput { keyDown(key) }
            note("d")
            compose.waitForIdle()
            note("i")
            compose.onNode(isFocused()).performKeyInput { keyUp(key) }
            note("u")
            compose.waitForIdle()
            note("j")
        }
        val wall = place.wallOf(place.shown).layoutInfo
        log += "\nview ${wall.viewportStartOffset}..${wall.viewportEndOffset} of ${wall.totalItemsCount}: " + wall.visibleItemsInfo.joinToString { "${it.index}@${it.offset}${it.size}" }
        log += "\n" + (1..12).joinToString { n -> compose.onAllNodes(hasText(film(n))).fetchSemanticsNodes().joinToString("+") { "$n${it.boundsInRoot}" } }
        throw AssertionError(log.joinToString(" ").replace("Film 00", "F"))
    }
}
