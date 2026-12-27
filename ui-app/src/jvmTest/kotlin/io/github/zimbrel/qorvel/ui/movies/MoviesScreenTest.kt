package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import org.junit.Rule
import org.junit.rules.TestRule

/** The movies as they are gone through: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class MoviesScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val sample = SampleMovies()
    private val held = HeldMovies()
    private val steps = BackSteps()
    private val addresses = CopyOnWriteArrayList<MovieTitle>()
    private val loads = CopyOnWriteArrayList<Logo>()
    private val posters = MoviePosters(
        addressOf = { addresses += it; "http://pictures.invalid/${it.entry.key}.jpg" },
        loader = {
            object : LogoLoader {
                override fun cached(logo: Logo, px: Int): ImageBitmap? = null
                override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = null.also { beforeAsking(); loads += logo }
            }
        },
    )
    private var playing by mutableStateOf(sample.still())
    private val loop = SceneLoop()
    private var nanos = 0L
    private val source = sample.source()
    private val scene by lazy {
        ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalMoviePosters provides posters, LocalBackSteps provides steps) { MoviesScreen(source, held, playing, {}) } }
        }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos); loop.run() }

    private fun until(what: String, condition: () -> Boolean) {
        repeat(200) { if (condition()) return else frames(1) }
        error("never: $what")
    }

    @Test
    fun thePostersInSightAloneAreAskedForAndNoDetails() {
        until("posters") { loads.isNotEmpty() }
        frames(40)
        // Four cards of 112 dp at most in a row of 360, and four rows at most in 740: never the twenty of each row.
        assertTrue(addresses.size in 2..16, "asked for ${addresses.size}")
        // The one that was begun is in its category too: two cards, each asked for once.
        assertEquals(listOf(sample.movie), addresses.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.toList())
        assertEquals(2, addresses.count { it == sample.movie })
        assertEquals(emptyList(), sample.detailed.toList())
    }

    @Test
    fun theSheetAndTheCategoryOfASourceThatIsGoneClose() {
        frames(5)
        held.openCategory(sample.categories[0])
        held.open(sample.movie)
        frames(10)
        assertEquals(sample.movie, held.sheet)
        sample.sources.value = emptySet()
        until("closed") { held.sheet == null && held.category == null }
    }

    @Test
    fun theDetailsAreAskedForTheSheetThatIsOpenAndBackClosesIt() {
        frames(5)
        held.open(sample.movie)
        until("details") { sample.detailed.isNotEmpty() }
        frames(20)
        assertEquals(listOf(sample.movie), sample.detailed.toList())
        assertTrue(steps.back())
        frames(5)
        assertNull(held.sheet)
    }

    @Test
    fun backGoesFromTheSheetToTheCategoryThenToTheRows() {
        frames(5)
        held.openCategory(sample.categories[1])
        frames(5)
        held.open(sample.movie)
        frames(5)
        steps.back(); frames(5)
        assertNull(held.sheet)
        assertEquals(sample.categories[1], held.category)
        steps.back(); frames(5)
        assertNull(held.category)
        assertFalse(steps.isOpen, "nothing is left to close")
    }

    @Test
    fun nothingIsTypedAmongThem() {
        until("posters") { loads.isNotEmpty() }
        assertFalse(scene.semanticsOwners.any { owner -> owner.getAllSemanticsNodes(mergingEnabled = true).any { SemanticsActions.SetText in it.config } }, "the search of the app finds them")
    }

    @Test
    fun backLeavesTheWholeWindowThenTheMovie() {
        val engine = FakePlaybackEngine<Any>()
        val player = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null })
        val session = MovieSession(CoroutineScope(loop), engine, player, sample.movie, 0).also { it.start() }
        var closed = 0
        playing = sample.playing(session, close = { closed++; session.close(); playing = sample.still() })
        held.open(sample.movie)
        frames(5)
        session.showWhole(true)
        frames(5)
        steps.back(); frames(5)
        assertFalse(session.fullscreen.value)
        assertEquals(0, closed)
        steps.back(); frames(5)
        assertEquals(1, closed)
        assertEquals(sample.movie, held.sheet)
    }
}
