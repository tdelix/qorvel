package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.channels.GroupLineSize
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.logo.imageResponse
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The wall of the movies: where the remote goes in it, what is asked for its posters and what they show. Fictive movies. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MoviesWallTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var categories = listOf(MovieCategory("1", "Action"))
    private var all = movies(12)
    private val begun = MutableStateFlow(emptyList<BegunMovie>())

    /** The movies whose address was read. */
    private val addressed = mutableListOf<String>()
    private var loader: LogoLoader = Waiting()
    private var addressOf: (MovieEntry) -> Logo? = ::address
    private var isShown by mutableStateOf(true)
    private var fontScale = 1f
    private var margin = 0

    /** The movies taken out of those begun, and what becomes of one that is: null when it cannot be written. */
    private val left = mutableListOf<String>()
    private var canWrite = true

    /** What is written waits for it. */
    private var gate: CompletableDeferred<Unit>? = null
    private lateinit var activity: ActivityController<ComponentActivity>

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
            begun = begun,
            resumeOf = { movie -> begun.value.firstOrNull { it.movie == movie }?.resume },
            posters = MoviePosters({ loader }) { addressed += it.key; addressOf(it) }.also { it.retryAfter = RETRY_AFTER },
            detailsOf = { null },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
            leaveBegun = { movie ->
                left += movie.key
                gate?.await()
                val before = begun.value
                if (!canWrite) null else {
                    begun.value = before.filter { it.movie != movie }
                    suspend {
                        gate?.await()
                        canWrite.also { if (it) begun.value = before }
                    }
                }
            },
        )
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        WithinScreenMargin(margin) { if (isShown) MoviesScreen(source, RenderLevel.STANDARD, place, onTop = {}, onPlay = { _, _ -> }) }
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
    fun theArrowsGoFromOnePosterToTheNextAndDownToTheLastOfARowThatIsNotWhole() {
        all = movies(14)
        show()
        enter()
        repeat(5) { press(Key.DirectionRight) }
        awaitOn(film(6))
        press(Key.DirectionRight)
        awaitOn(film(6))
        press(Key.DirectionDown)
        awaitOn(film(12))
        press(Key.DirectionDown)
        awaitOn(film(14))
        press(Key.DirectionDown)
        awaitOn(film(14))
        press(Key.DirectionUp)
        awaitOn(film(8))
        press(Key.DirectionUp)
        awaitOn(film(2))
        press(Key.DirectionUp)
        awaitOn(film(2))
    }

    @Test
    fun theWallDoesNotMoveAsTheRemoteComesInNorDoItsRowsStopHalfway() {
        all = movies(14)
        show()
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        val before = boundsOf(1)
        enter()
        assertEquals(before, boundsOf(1))
        val second = boundsOf(7)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        awaitOn(film(13))
        assertEquals("the last row is where the second was", second, boundsOf(13))
        assertEquals(before, boundsOf(7))
    }

    @Test
    fun aTitleIsUnderEachPosterAndHowManyThereAreShows() {
        show()
        compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
        assertTwelveWholeWithTheirTitles()
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    /** In the largest texts as well, and within a margin: the posters stay twelve, with two lines under each, above the keys. */
    @Test
    fun twelveAreInSightWholeWithTheirTitlesInTheLargestTextsAndWithinAMargin() {
        all = movies(12).map { it.copy(name = "${it.name} ${"long ".repeat(20)}") }
        fontScale = 2f
        margin = 10
        show()
        compose.waitUntil(5_000) { texts(MOVIES_NAME_TAG) >= 12 }
        assertTwelveWholeWithTheirTitles()
        val one = Density(1f, MAX_FONT_SCALE * (1 - 2 * margin / 100f)).run { (14.sp * 1.2f).toPx() }
        compose.onAllNodes(hasTestTag(MOVIES_NAME_TAG), useUnmergedTree = true).fetchSemanticsNodes().forEach { assertTrue("one line: ${it.size}", it.size.height > one * 1.5f) }
    }

    /** Over the end of its poster, on either row: nothing else moves, and it is cut again once the remote is gone. */
    @Test
    fun theTitleUnderTheRemoteIsWhole() {
        val long = "Le long voyage de la famille Martin vers le soleil"
        all = movies(12).map { if (it.key == "1-2" || it.key == "1-8") it.copy(name = "$long ${it.key.last()}") else it }
        fontScale = 2f
        show()
        enter()
        val line = Density(1f, MAX_FONT_SCALE).run { (14.sp * 1.2f).toPx() }
        fun titles() = compose.onAllNodes(hasTestTag(MOVIES_NAME_TAG), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            .filter { it.height > 0 }.sortedWith(compareBy({ it.bottom > 330f }, { it.left }))
        fun cells() = compose.onAllNodes(hasText("Film", substring = true) or hasText(long, substring = true)).fetchSemanticsNodes().map { it.boundsInRoot }
        val before = titles()
        assertEquals(12, before.size)
        val cells = cells()
        press(Key.DirectionRight)
        for ((number, at) in listOf(2 to 1, 8 to 7)) {
            awaitOn("$long $number")
            val now = titles()
            assertTrue("${now[at]}", now[at].height > line * 3.5f)
            assertEquals("it ends where it did", before[at].bottom, now[at].bottom, 0.5f)
            assertEquals(before.filterIndexed { index, _ -> index != at }, now.filterIndexed { index, _ -> index != at })
            assertEquals(cells, cells())
            press(Key.DirectionDown)
        }
    }

    private fun assertTwelveWholeWithTheirTitles() {
        val wall = compose.onNode(hasTestTag(MOVIES_LIST_TAG)).fetchSemanticsNode().boundsInRoot
        val names = compose.onAllNodes(hasTestTag(MOVIES_NAME_TAG), useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.top < wall.bottom && it.boundsInRoot.height > 0 }
        assertEquals(12, names.size)
        names.forEach { node -> assertEquals("cut: ${node.boundsInRoot} in $wall", node.size.height.toFloat(), node.boundsInRoot.height, 0.5f) }
        val title = compose.onNode(hasTestTag(MOVIES_TITLE_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue("the title $title far from the wall $wall", wall.top - title.bottom in 0f..20f)
        val help = compose.onNode(hasTestTag(MOVIES_HELP_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue("the wall $wall over the keys $help", wall.bottom <= help.top)
    }

    /** The label of the provider is not shown, nor said, nor the letter that goes by; what is searched is the name as delivered. */
    @Test
    fun theLabelOfTheProviderIsNowhereToBeRead() {
        all = listOf(MovieEntry("1-1", "|FR| Alpha", "1", "mkv"), MovieEntry("1-2", "FR - It", "1", "mkv"), MovieEntry("1-3", "It - Chapter Two", "1", "mkv"))
        show()
        compose.waitUntilExactlyOneExists(hasText("Alpha"), 5_000)
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionRight)
        awaitOn("It")
        press(Key.DirectionRight)
        awaitOn("It - Chapter Two")
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(hasText("Alpha") and hasTestTag(MOVIES_CARD_TAG), 5_000)
    }

    /** The whole name of a category is at the top of its wall, whatever its line in the band does with it, and its line ends between words. */
    @Test
    fun theNameOfACategoryIsWholeInItsLineAndAboveItsWall() {
        val name = "Documentaires animaliers et grands voyages"
        for (scale in listOf(1f, 2f)) {
            categories = listOf(MovieCategory("1", name), MovieCategory("2", "Science-fiction"))
            fontScale = scale
            show()
            compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
            val drawn = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasText(name), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                mutableListOf<TextLayoutResult>().also { results -> compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) } }.single()
            }
            assertEquals("in its line and above the wall", 2, drawn.size)
            drawn.forEach { text ->
                assertFalse("$scale: cut", text.hasVisualOverflow || text.isLineEllipsized(text.lineCount - 1))
                for (line in 0..<text.lineCount - 1) assertEquals("$scale: broken within a word", ' ', name[text.getLineEnd(line) - 1])
            }
            activity.pause().stop().destroy()
        }
    }

    /** As close to one another as the groups of the list: a provider has dozens of them. */
    @Test
    fun theCategoriesAreAsCloseAsTheGroupsOfTheList() {
        categories = (1..40).map { MovieCategory("$it", "Genre ${it.toString().padStart(2, '0')}") }
        show()
        compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
        val tops = (2..14).map { compose.onNode(hasText("Genre ${it.toString().padStart(2, '0')}")).getBoundsInRoot() }
        tops.zipWithNext().forEach { (one, next) -> assertEquals((GroupLineSize.HEIGHT + GroupLineSize.GAP).value, (next.top - one.top).value, 0.5f) }
        assertTrue("$tops", tops.last().bottom < 540.dp)
    }

    /** One the line has no room for ends with a sign, and is said whole. */
    @Test
    fun aWordWiderThanTheBandIsNotBrokenWithoutASign() {
        val word = "Dokumentarfilmwissenschaftsgeschichte"
        categories = listOf(MovieCategory("1", "Action"), MovieCategory("2", "$word heute"))
        for (scale in listOf(1f, 2f)) {
            fontScale = scale
            show()
            compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
            val node = compose.onNode(hasContentDescription("$word heute")).fetchSemanticsNode()
            val shown = node.config[SemanticsProperties.Text].single().text
            assertTrue("$scale: $shown", shown.endsWith("\u2026 heute") && word.startsWith(shown.substringBefore('\u2026')))
            assertTrue("$scale: $shown", shown.length > 12)
            // It does not keep the others at the usual size.
            val sizes = mutableListOf<TextLayoutResult>()
            compose.onNode(hasText("Action") and !hasTestTag(MOVIES_TITLE_TAG)).fetchSemanticsNode().let { compose.runOnUiThread { it.config[SemanticsActions.GetTextLayoutResult].action?.invoke(sizes) } }
            assertEquals(scale.coerceAtMost(MAX_FONT_SCALE), sizes.single().layoutInput.density.fontScale, 0.01f)
            activity.pause().stop().destroy()
        }
    }

    /** However fast the wall is gone through, and though each poster in a row has a server of its own. */
    @Test
    fun twoPostersAreDownloadedAtATimeAtMost() {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            try {
                chain.proceed(chain.request())
            } finally {
                running.decrementAndGet()
            }
        }.build()
        val answers = CountDownLatch(1)
        val picture = ByteArrayOutputStream().also { Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        val servers = List(6) {
            MockWebServer().apply {
                dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        answers.await()
                        return imageResponse(picture)
                    }
                }
                start()
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val net = NetClient(client, NetConfig(appVersion = "test"), Dispatchers.IO, MutableStateFlow(true))
        val posters = Logos(context, net, Dispatchers.IO, File(context.cacheDir, "wall"), ::posterBudget, posterGate(PlaybackPriority()))
        try {
            loader = posters.at(RenderLevel.STANDARD)
            all = movies(600)
            addressOf = { movie -> Logo.of(servers[(movie.key.substringAfter('-').toInt() - 1) % servers.size].url("/${movie.key}.jpg").toString()) }
            show()
            enter()
            repeat(5) { stop ->
                // Those of the rows left behind are given up, those in sight are asked for.
                press(Key.DirectionDown, millis = 700)
                compose.mainClock.advanceTimeBy(1_000)
                compose.waitForIdle()
                until({ "stop $stop: ${running.get()} asked for" }) { running.get() >= 2 }
                Thread.sleep(SETTLES_AFTER)
                compose.waitForIdle()
                assertEquals("stop $stop", 2, running.get())
            }
            most.set(0)
            answers.countDown()
            until({ "${texts(POSTER_READ_TAG)} read" }) { texts(POSTER_READ_TAG) >= 12 }
            assertTrue("${most.get()} at a time", most.get() <= 2)
        } finally {
            answers.countDown()
            posters.close()
            net.close()
            servers.forEach { it.close() }
        }
    }

    /** The menu of a movie begun covers neither it nor the categories, on whichever side of the wall it is. */
    @Test
    fun theMenuOfAMovieIsOnTheOtherSideOfTheWall() {
        begun.value = all.take(6).mapIndexed { index, movie -> BegunMovie(movie, MovieResume(60_000, 600_000, 10L - index)) }
        show()
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        for (number in 1..6) {
            awaitOn(film(number))
            press(Key.DirectionCenter, HELD)
            await(LEAVE)
            val menu = compose.onNode(hasTestTag(MENU_TAG)).getBoundsInRoot()
            val poster = compose.onNode(isFocused()).getBoundsInRoot()
            assertTrue("$number: $menu over $poster", menu.right <= poster.left || menu.left >= poster.right)
            assertTrue("$menu over the band", menu.left >= ScreenBand.WIDTH)
            back()
            press(Key.DirectionRight)
        }
    }

    /** One press, one level: held from the third column, it stops at the first. */
    @Test
    fun heldTheArrowToTheStartStopsAtTheFirstColumn() {
        show()
        enter()
        repeat(2) { press(Key.DirectionRight) }
        awaitOn(film(3))
        press(Key.DirectionLeft, millis = 2_000)
        awaitOn(film(1))
        press(Key.DirectionLeft)
        awaitOn("Action")
    }

    @Test
    fun rightToLeftTheFirstColumnIsOnTheRight() {
        show(LayoutDirection.Rtl)
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionLeft)
        awaitOn(film(1))
        press(Key.DirectionLeft)
        awaitOn(film(2))
        press(Key.DirectionRight)
        awaitOn(film(1))
        press(Key.DirectionRight)
        awaitOn("Action")
    }

    /** Twelve posters, those in sight, once the remote rests. */
    @Test
    fun nothingIsReadForThePostersThatGoBy() {
        all = movies(600)
        show()
        enter()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals((1..12).map { "1-$it" }, addressed)
        addressed.clear()

        press(Key.DirectionDown, millis = 4_000)
        until({ "on ${on()}, nothing read" }) { addressed.size >= 12 }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val stopped = on().single().removePrefix("Film ").toInt()
        assertTrue("held far enough: $stopped", stopped > 100)
        assertEquals("those in sight", ((stopped - 6) until (stopped + 6)).map { "1-$it" }, addressed)
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    @Test
    fun theFirstLetterShowsWhileTheRowsGoBy() {
        all = movies(600)
        show()
        enter()
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionDown); advanceEventTime(2_000) }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(1, texts(MOVIES_LETTER_TAG))
        assertEquals("read while the arrow is down", emptyList<String>(), addressed.filter { it.removePrefix("1-").toInt() > 12 })
        compose.mainClock.autoAdvance = true
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.DirectionDown) }
        compose.waitForIdle()
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    @Test
    fun nothingIsReadForTheCategoriesThatGoBy() {
        categories = (1..40).map { MovieCategory("$it", "Category $it") }
        all = categories.flatMap { movies(10, it.key!!) }
        show()
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionDown, millis = 1_500)
        compose.waitUntil(5_000) { addressed.size >= 10 }
        assertEquals("those of the one it stopped on", 1, addressed.map { it.substringBefore('-') }.distinct().size)
        assertTrue(addressed.none { it.startsWith("1-") })
    }

    @Test
    fun aPosterIsAwaitedThenThereOrMissing() {
        all = movies(3)
        val answers = FakeLogoLoader()
        loader = answers
        show()
        enter()
        compose.waitUntil(5_000) { texts(POSTER_MISSING_TAG) == 1 }
        assertEquals(2, texts(POSTER_AWAITED_TAG))
        answers.answer(checkNotNull(address(all[0]))).complete(ImageBitmap(100, 150))
        compose.waitUntil(5_000) { texts(POSTER_READ_TAG) == 1 }
        awaitOn(film(1))
        press(Key.DirectionRight)
        awaitOn(film(2))
    }

    /** A screen reader says the title of the film and where it stopped; the poster, awaited, missing or come, says nothing, and its arrival changes nothing of it. */
    @Test
    fun aPosterAndItsArrivalSayNothing() {
        all = movies(3)
        val answers = FakeLogoLoader()
        loader = answers
        show()
        enter()
        awaitOn(film(1))
        fun told() = compose.onNode(isFocused()).fetchSemanticsNode().config.let {
            listOf(it.getOrNull(SemanticsProperties.Text)?.joinToString { text -> text.text }, it.getOrNull(SemanticsProperties.ContentDescription), it.getOrNull(SemanticsProperties.StateDescription))
        }
        fun posterSays() = listOf(POSTER_AWAITED_TAG, POSTER_MISSING_TAG, POSTER_READ_TAG).flatMap { tag ->
            compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                listOf(SemanticsProperties.Text, SemanticsProperties.ContentDescription, SemanticsProperties.StateDescription).mapNotNull { node.config.getOrNull(it) }
            }
        }
        val before = told()
        assertEquals(listOf(film(1), null, null), before)
        assertTrue("posters are there", posterSays().isNotEmpty())
        assertTrue("and say nothing", posterSays().all { it.isEmpty() })
        answers.answer(checkNotNull(address(all[0]))).complete(ImageBitmap(100, 150))
        compose.waitUntil(5_000) { texts(POSTER_READ_TAG) == 1 }
        assertEquals(before, told())
        assertTrue(posterSays().all { it.isEmpty() })
    }

    /** Refused, a poster is asked for once more when its rest is over, as long as it shows: once, and nothing more if that fails too. */
    @Test
    fun aPosterThatCouldNotBeHadComesBackByItselfOnceItsRestIsOver() {
        all = movies(1)
        val asked = AtomicInteger()
        loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = null
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = if (asked.incrementAndGet() == 1) null else ImageBitmap(100, 150)
        }
        show()
        compose.waitUntil(5_000) { texts(POSTER_READ_TAG) == 1 }
        assertEquals(2, asked.get())
    }

    @Test
    fun aPosterThatFailsAgainIsNotAskedForAThirdTimeWhileItShows() {
        all = movies(1)
        val asked = AtomicInteger()
        loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = null
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = null.also { asked.incrementAndGet() }
        }
        show()
        compose.waitUntil(5_000) { asked.get() == 2 }
        compose.mainClock.advanceTimeBy(RETRY_AFTER.inWholeMilliseconds * 10)
        compose.waitForIdle()
        assertEquals(2, asked.get())
    }

    @Test
    fun theMoviesBegunComeFirstAndSayWhereTheyStopped() {
        begun.value = listOf(BegunMovie(all[6], MovieResume(5_025_000, 7_200_000, 2)), BegunMovie(all[2], MovieResume(60_000, null, 1)))
        show()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("À reprendre"), 5_000)
        compose.waitUntilExactlyOneExists(hasText("2 films"), 5_000)
        press(Key.DirectionRight)
        awaitOn(film(7))
        assertEquals("commencé, arrêté à 1:23:45", compose.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        press(Key.DirectionRight)
        awaitOn(film(3))
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Action")
        compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
    }

    /** The line of those begun shows the hundred last, never more, whatever the store gives. */
    @Test
    fun theMoviesBegunAreNeverMoreThanAHundred() {
        begun.value = (1..120).map { BegunMovie(MovieEntry("b$it", "Begun $it", "21", "mkv"), MovieResume(60_000, 600_000, it.toLong())) }
        show()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("À reprendre"), 5_000)
        compose.waitUntilExactlyOneExists(hasText("100 films"), 5_000)
    }

    /** What it was left on, a category, comes before those begun. */
    @Test
    fun theMoviesBegunDoNotTakeTheRemoteFromTheCategoryItWasLeftOn() {
        begun.value = listOf(BegunMovie(all[6], MovieResume(5_025_000, 7_200_000, 2)))
        show(place = MoviesPlace(LastCategory(categories.single())))
        awaitOn("Action")
        press(Key.DirectionUp)
        awaitOn("À reprendre")
    }

    private fun beginThree() {
        begun.value = listOf(7, 3, 5).mapIndexed { index, number -> BegunMovie(all[number - 1], MovieResume(60_000, 600_000, 10L - index)) }
        show()
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        awaitOn(film(7))
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntilExactlyOneExists(hasText(text), 5_000)

    private fun hasMenu() = compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty()

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun takeAway() {
        press(Key.DirectionCenter, HELD)
        await(LEAVE)
        press(Key.DirectionCenter)
    }

    /** The menu has the keys and the remote does not move under it; the movie goes, its neighbour has the remote, and Back puts it back where it was. */
    @Test
    fun aLongOkTakesAMovieOutOfThoseBegunAndBackPutsItBack() {
        beginThree()
        assertTrue(exists("OK : ouvrir · OK long : menu · Gauche ou Retour : catégories"))
        press(Key.DirectionRight)
        awaitOn(film(3))
        press(Key.DirectionCenter, HELD)
        await(LEAVE)
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionUp).forEach { press(it) }
        assertEquals(listOf(film(3)), on())
        assertEquals("nothing before it is chosen", emptyList<String>(), left)

        press(Key.DirectionCenter)
        await("Retiré de « À reprendre » : ${film(3)}")
        assertFalse(hasMenu())
        awaitOn(film(5))
        await("2 films")
        assertEquals(listOf("1-3"), left)

        back()
        await("Annulé")
        awaitOn(film(3))
        await("3 films")
        press(Key.DirectionLeft)
        awaitOn(film(7))
    }

    @Test
    fun theLastOfARowLeavesTheRemoteToTheOneBefore() {
        beginThree()
        repeat(2) { press(Key.DirectionRight) }
        awaitOn(film(5))
        takeAway()
        awaitOn(film(3))
        // Another key, and Back is that of the screen again.
        press(Key.DirectionLeft)
        awaitOn(film(7))
        back()
        awaitOn("À reprendre")
        assertEquals(2, begun.value.size)
    }

    /** Nothing left to go on with: their line goes, for the first category; Back gives it back, with the movie. */
    @Test
    fun theLastMovieBegunTakesItsLineAway() {
        begun.value = listOf(BegunMovie(all[6], MovieResume(60_000, 600_000, 1)))
        show()
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        awaitOn(film(7))
        takeAway()
        awaitOn("Action")
        assertFalse(exists("À reprendre"))
        await("12 films")
        back()
        awaitOn(film(7))
        await("1 film")
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Action")
    }

    private fun slowly(change: () -> Unit): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also {
        gate = it
        change()
    }

    private fun CompletableDeferred<Unit>.end(notice: String) {
        complete(Unit)
        await(notice)
        gate = null
    }

    private fun openCard() {
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_RESUME_TAG), 5_000)
    }

    @Test
    fun theCardOpenedWhileItsMovieWasBeingTakenOutStaysThatOfTheMovie() {
        beginThree()
        val written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(7)}")
        assertTrue(exists(film(7)))
        assertFalse(exists(film(3)))
        back()
        awaitOn(film(3))
        await("2 films")
    }

    /** As when it is taken out of the wall: the next one, or the one before the last. */
    @Test
    fun theCardOfAMovieTakenOutLeadsToItsNeighbour() {
        beginThree()
        press(Key.DirectionRight)
        awaitOn(film(3))
        var written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(3)}")
        back()
        awaitOn(film(5))
        await("2 films")

        written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(5)}")
        back()
        awaitOn(film(7))
        await("1 film")
    }

    /** Played again from there, it is begun again, first of all. */
    @Test
    fun theCardOfAMovieTakenOutThenPlayedAgainLeadsToIt() {
        beginThree()
        press(Key.DirectionRight)
        awaitOn(film(3))
        val written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(3)}")
        press(Key.DirectionCenter)
        begun.value = listOf(BegunMovie(all[2], MovieResume(120_000, 600_000, 20))) + begun.value
        compose.waitForIdle()
        back()
        awaitOn(film(3))
    }

    @Test
    fun theRemoteStaysOnTheMovieItWentToWhileAnotherWasBeingTakenOut() {
        beginThree()
        val written = slowly(::takeAway)
        repeat(2) { press(Key.DirectionRight) }
        awaitOn(film(5))
        written.end("Retiré de « À reprendre » : ${film(7)}")
        awaitOn(film(5))
        await("2 films")
        press(Key.DirectionLeft)
        awaitOn(film(3))
    }

    private fun beginOne() {
        categories = listOf(MovieCategory("1", "Action"), MovieCategory("2", "Drame"))
        begun.value = listOf(BegunMovie(all[6], MovieResume(60_000, 600_000, 1)))
        show()
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        awaitOn(film(7))
    }

    /** Their line goes under the card, which leads to the first category once it is closed. */
    @Test
    fun theCardOfTheLastMovieBegunStaysOpenAsItsLineGoes() {
        beginOne()
        val written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(7)}")
        assertTrue(exists(film(7)))
        assertFalse(exists("Drame"))
        back()
        awaitOn("Action")
        assertFalse(exists("À reprendre"))
        await("12 films")
    }

    /** Their line comes back with it, and the card leads there. */
    @Test
    fun theCardOfTheLastMovieBegunPlayedAgainLeadsToTheirLine() {
        beginOne()
        val written = slowly(::takeAway)
        openCard()
        written.end("Retiré de « À reprendre » : ${film(7)}")
        press(Key.DirectionCenter)
        begun.value = listOf(BegunMovie(all[6], MovieResume(120_000, 600_000, 20)))
        compose.waitForIdle()
        assertTrue(exists(film(7)))
        back()
        awaitOn("À reprendre")
        await("1 film")
        press(Key.DirectionRight)
        awaitOn(film(7))
    }

    /** Gone among the categories meanwhile: on the first one when their line was under the remote, else where it is. */
    @Test
    fun theLineOfThoseBegunGoesWithoutTakingTheRemoteFromAnother() {
        beginOne()
        var written = slowly(::takeAway)
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        repeat(2) { press(Key.DirectionDown) }
        awaitOn("Drame")
        written.end("Retiré de « À reprendre » : ${film(7)}")
        awaitOn("Drame")
        assertFalse(exists("À reprendre"))

        begun.value = listOf(BegunMovie(all[6], MovieResume(60_000, 600_000, 1)))
        await("À reprendre")
        repeat(2) { press(Key.DirectionUp) }
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        awaitOn(film(7))
        written = slowly(::takeAway)
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        written.end("Retiré de « À reprendre » : ${film(7)}")
        awaitOn("Action")
    }

    @Test
    fun theRemoteStaysWhereItWentWhileAMovieWasBeingPutBack() {
        beginThree()
        press(Key.DirectionRight)
        awaitOn(film(3))
        takeAway()
        await("Retiré de « À reprendre » : ${film(3)}")
        awaitOn(film(5))
        val written = slowly(::back)
        press(Key.DirectionLeft)
        awaitOn(film(7))
        written.end("Annulé")
        awaitOn(film(7))
        await("3 films")
        press(Key.DirectionRight)
        awaitOn(film(3))
    }

    @Test
    fun theLineOfThoseBegunComesBackWithoutTakingTheRemoteFromAnother() {
        beginOne()
        takeAway()
        await("Retiré de « À reprendre » : ${film(7)}")
        awaitOn("Action")
        val written = slowly(::back)
        press(Key.DirectionDown)
        awaitOn("Drame")
        written.end("Annulé")
        awaitOn("Drame")
        assertTrue(exists("À reprendre"))
    }

    @Test
    fun whatCannotBeWrittenLeavesTheMovieWhereItIs() {
        beginThree()
        canWrite = false
        takeAway()
        await("La modification n’a pas pu être enregistrée.")
        assertEquals(listOf(film(7)), on())
        await("3 films")
    }

    /** The menu is closed by Back or by the arrow it opened from, which goes no further; a short OK opens the movie, and a long one elsewhere nothing more. */
    @Test
    fun theMenuIsClosedWithoutAnythingDoneAndIsThatOfThoseBegunAlone() {
        beginThree()
        press(Key.DirectionCenter, HELD)
        await(LEAVE)
        back()
        assertFalse(hasMenu())
        press(Key.DirectionCenter, HELD)
        await(LEAVE)
        press(Key.DirectionLeft, HELD)
        assertFalse(hasMenu())
        assertEquals(listOf(film(7)), on())
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        // The same movie, begun, but in its category.
        awaitOn(film(7))
        press(Key.DirectionCenter, HELD)
        assertFalse(hasMenu())
        assertEquals(emptyList<String>(), left)
    }

    @Test
    fun aShortOkStillOpensAMovieBegun() {
        beginThree()
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_RESUME_TAG), 5_000)
    }

    /** Without a key to hold, as a screen reader asks for it. */
    @Test
    fun theMenuOpensForAScreenReader() {
        beginThree()
        compose.onNode(isFocused()).performSemanticsAction(SemanticsActions.OnLongClick)
        await(LEAVE)
        compose.waitUntilExactlyOneExists(hasContentDescription("${film(7)}, $LEAVE"), 5_000)
    }

    /** Back from a movie far down: on it, in the row it was in. */
    @Test
    fun theWallComesBackAsItWas() {
        all = movies(200)
        show()
        enter()
        repeat(6) { press(Key.DirectionDown) }
        press(Key.DirectionUp)
        awaitOn(film(31))
        val before = boundsOf(31)
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), 5_000)
        isShown = false
        compose.waitForIdle()
        isShown = true
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), 5_000)
        press(Key.DirectionLeft)
        awaitOn(film(31))
        assertEquals(before, boundsOf(31))
    }
}

private val RETRY_AFTER = 300.milliseconds

/** Enough for a third download to begin, and for those given up to end. */
private const val SETTLES_AFTER = 300L

/** Past the threshold of a long press. */
private const val HELD = 800L
private const val LEAVE = "Retirer de « À reprendre »"
