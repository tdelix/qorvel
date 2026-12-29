package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val source by lazy { sample.source() }
    private val scene by lazy {
        ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalMoviePosters provides posters, LocalBackSteps provides steps) { if (isThere) MoviesScreen(source, held, playing, {}) } }
        }
    }
    private var isThere by mutableStateOf(true)

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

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

    // --- another device of the household

    private fun press(words: String) = nodes().single { SemanticsActions.OnClick in it.config && said(it) == words }.config[SemanticsActions.OnClick].action!!.invoke()

    /** Its name comes with where it stopped the movie, and only there. */
    @Test
    fun aMovieStoppedOnAnotherDeviceIsResumedWithItsName() = inFrench {
        var opened: Long? = null
        playing = sample.still { _, from -> opened = from }
        held.open(sample.movie)
        until("the sheet") { nodes().any { said(it) == "Reprendre à 43:00" } }
        sample.begun.value = listOf(BegunTitle(sample.movie, MovieResume(2_700_000, 6_720_000, 3, "Télé du salon")))
        until("its name") { nodes().any { said(it) == "Reprendre à 45:00 (Télé du salon)" } }
        press("Reprendre à 45:00 (Télé du salon)")
        assertEquals(2_700_000L, opened)
    }

    /** The viewer went on from an older place: that of the other device is offered beside it, unless it is as good as the same. */
    @Test
    fun aPlaceHeardOfTooLateIsOfferedBesideThatOfThisDevice() = inFrench {
        var opened: Long? = null
        playing = sample.still { _, from -> opened = from }
        held.open(sample.movie)
        until("the sheet") { nodes().any { said(it) == "Reprendre à 43:00" } }
        sample.missed.value = MovieResume(2_600_000, 6_720_000, 3, "Salon")
        frames(20)
        assertTrue(nodes().none { "Salon" in said(it) })
        sample.missed.value = MovieResume(4_500_000, 6_720_000, 3, "Salon")
        until("it is offered") { nodes().any { said(it) == "Reprendre à 1:15:00 (Salon)" } }
        val button = nodes().single { said(it) == "Reprendre à 1:15:00 (Salon)" }
        assertTrue(button.size.height >= 48, "${button.size}")
        assertTrue(nodes().any { said(it) == "Reprendre à 43:00" })
        press("Reprendre à 1:15:00 (Salon)")
        assertEquals(4_500_000L, opened)
        sample.begun.value = emptyList()
        until("nothing is kept here") { nodes().none { said(it).startsWith("Reprendre") } }
    }

    @Test
    fun whatAnotherDeviceMayBePlayingWaitsForTheViewer() = inFrench {
        var asked = 0
        val player = MoviePlayerSource({ _, from -> asked++; PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null }, elsewhere = { MovieResume(60_000, null, 5, "Chambre") })
        val session = MovieSession(CoroutineScope(loop), FakePlaybackEngine<Any>(), player, sample.movie, 0).also { it.start() }
        held.open(sample.movie)
        playing = sample.playing(session)
        until("the question") { nodes().any { said(it).startsWith("« Chambre » lisait ceci") } }
        frames(20)
        assertEquals(0, asked)
        assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("Lire") }, "no controls of what is not open")
        press("Lire")
        until("the movie") { session.state.value == MovieScreenState.PLAYING }
        assertEquals(1, asked)
        session.close()
    }

    // --- the sorts

    private fun nodes(scene: ImageComposeScene = this.scene) = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    private fun said(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }

    private fun button() = nodes().single { SemanticsActions.OnClick in it.config && said(it).startsWith("Trier") }

    private fun sortable(first: TitleSort = TitleSort(TitleOrder.ADDED)) = MutableStateFlow(ShownSort(first, TitleOrder.entries)).also { sample.sort = it }

    /** Read once each, by the sort in use, then again by another; and the row that was gone through begins again. */
    @Test
    fun theRowsAreReadAsTheyAreSortedAndBeginAgainOnceItChanges() = inFrench {
        sortable()
        until("read") { sample.read.isNotEmpty() }
        frames(20)
        assertEquals(1, sample.read.groupingBy { it.first }.eachCount().values.max(), "read once each")
        assertEquals(sample.of(sample.categories[0]).last(), held.firstOf(sample.categories[0])?.first())
        assertTrue(said(button()).startsWith("Trier : Ajout récent"))
        assertTrue(button().size.height >= 48, "${button().size}")

        val row = held.row(sample.categories[0])
        row.requestScrollToItem(5)
        frames(10)
        assertEquals(5, row.firstVisibleItemIndex)
        val begun = held.row("begun").firstVisibleItemIndex
        choose("Ordre du fournisseur")
        until("sorted") { held.firstOf(sample.categories[0])?.first() == sample.of(sample.categories[0]).first() }
        frames(10)
        assertEquals(0, row.firstVisibleItemIndex)
        assertEquals(begun, held.row("begun").firstVisibleItemIndex)
        assertTrue(said(button()).startsWith("Trier : Ordre du fournisseur"))
    }

    @Test
    fun aCategoryWholeIsSortedTooAndBeginsAgain() = inFrench {
        sortable(TitleSort(TitleOrder.YEAR))
        frames(5)
        held.openCategory(sample.categories[1])
        until("the grid") { held.grid.layoutInfo.totalItemsCount == 40 }
        assertTrue(said(button()).startsWith("Trier : Année, plus récentes d’abord"), said(button()))
        held.grid.requestScrollToItem(20)
        frames(10)
        assertTrue(held.grid.firstVisibleItemIndex > 0)
        choose("Année")
        until("back at its start") { held.grid.firstVisibleItemIndex == 0 }
        frames(10)
        assertEquals("source/1-39", held.grid.layoutInfo.visibleItemsInfo.first().key)
        assertTrue(said(button()).startsWith("Trier : Année, plus anciennes d’abord"))
    }

    /** By the button, then the line of the panel that begins with [order]. */
    private fun choose(order: String) {
        button().config[SemanticsActions.OnClick].action!!.invoke()
        fun line() = nodes().singleOrNull { SemanticsProperties.Selected in it.config && said(it).startsWith(order) }
        until("the orders") { line() != null }
        line()!!.config[SemanticsActions.OnClick].action!!.invoke()
        frames(5)
    }

    private val byName = ShownSort(TitleSort.BY_NAME, listOf(TitleOrder.NAME))
    private val latest = ShownSort(TitleSort(TitleOrder.ADDED), TitleOrder.entries)

    /** The first catalogue of [sample], by name, is found to have dates. */
    private fun byNameAtFirst() = MutableStateFlow(byName).also { sample.sort = it }

    private val first get() = sample.categories[0]

    /** What the catalogue is found to have moves nothing of what was gone through, and the button says what shows. */
    @Test
    fun anotherSortThatComesByItselfWaitsForTheRowsToBeLeft() = inFrench {
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        val row = held.row(first)
        row.requestScrollToItem(5)
        frames(10)
        val before = held.firstOf(first)
        val reads = sample.read.size
        sort.value = latest
        frames(20)
        assertEquals(5, row.firstVisibleItemIndex)
        assertEquals(before, held.firstOf(first))
        assertEquals(reads, sample.read.size)
        assertEquals("Trier : Nom, de A à Z", said(button()))

        held.openCategory(sample.categories[1])
        until("the grid") { held.grid.layoutInfo.totalItemsCount == 40 }
        assertEquals("Trier : Ajout récent", said(button()))
        assertEquals("source/1-39", held.grid.layoutInfo.visibleItemsInfo.first().key)
        steps.back()
        until("sorted") { held.firstOf(first)?.first() == sample.of(first).last() }
        frames(10)
        assertEquals(0, row.firstVisibleItemIndex)
        assertEquals("Trier : Ajout récent", said(button()))
    }

    @Test
    fun anotherSortThatComesByItselfIsThatOfTheRowsLeftAtTheirStart() = inFrench {
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        sort.value = latest
        until("sorted") { held.firstOf(first)?.first() == sample.of(first).last() }
        frames(10)
        assertEquals("source/0-39", held.row(first).layoutInfo.visibleItemsInfo.first().key)
        assertEquals("Trier : Ajout récent", said(button()))
    }

    /** The row of what was begun is known after the others: it comes above them, in sight, and nobody went down through them for that. */
    @Test
    fun whatWasBegunComesInSightAboveTheRowsAndLeavesThemAtTheirStart() = inFrench {
        val begun = sample.begun.value
        sample.begun.value = emptyList()
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        sample.begun.value = begun
        frames(20)
        assertEquals("begun", firstInSight())
        sort.value = latest
        until("sorted") { held.firstOf(first)?.first() == sample.of(first).last() }
        frames(10)
        assertEquals("Trier : Ajout récent", said(button()))
    }

    private val whole = CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)
    private val coming = CatalogueState(MoviesHeld.Part, end = null)
    private val failed = CatalogueState(MoviesHeld.Part, MoviesLoad.FAILED)

    /** The catalogues are now as [read]. */
    private fun tell(vararg read: CatalogueState) {
        sample.shown.value = sample.shown.value.copy(notice = noticeOf(read.asList(), isAnyShown = true))
        frames(20)
    }

    private fun firstInSight() = held.rows.layoutInfo.visibleItemsInfo.first { it.index == held.rows.firstVisibleItemIndex }.key

    @Test
    fun thatTheRestCouldNotBeReadIsToldInSight() = inFrench {
        tell(coming)
        until("rows") { held.firstOf(first) != null }
        frames(10)
        assertEquals("notice", firstInSight())
        tell(failed)
        assertEquals("notice", firstInSight())
        assertEquals(MoviesNotice.REST_FAILED, sample.shown.value.notice)
    }

    /** A source is added to the one whose rows show: what is told of it comes above them. */
    @Test
    fun thatTheRestOfAnotherSourceCouldNotBeReadIsToldInSight() = inFrench {
        tell(whole)
        until("rows") { held.firstOf(first) != null }
        frames(10)
        assertEquals("begun", firstInSight())
        tell(whole, coming)
        tell(whole, failed)
        assertEquals("notice", firstInSight())
    }

    /** Nobody who went down is brought back up for it. */
    @Test
    fun whatIsToldOfAnotherSourceMovesNothingThatWasGoneDownThrough() = inFrench {
        until("rows") { held.firstOf(first) != null }
        frames(10)
        held.rows.requestScrollToItem(2)
        frames(20)
        val before = firstInSight()
        tell(whole, coming)
        tell(whole, failed)
        assertEquals(before, firstInSight())
    }

    /** Gone down through, each at its own start: what is under the finger keeps its order. */
    @Test
    fun anotherSortThatComesByItselfWaitsForTheRowsGoneDownThrough() = inFrench {
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        held.rows.requestScrollToItem(2)
        frames(20)
        val at = held.rows.firstVisibleItemIndex
        assertTrue(at > 0, "nothing to go down through")
        val before = held.firstOf(first)
        val reads = sample.read.size
        sort.value = latest
        frames(20)
        assertEquals(at, held.rows.firstVisibleItemIndex)
        assertEquals(before, held.firstOf(first))
        assertEquals(reads, sample.read.size)
        assertEquals("Trier : Nom, de A à Z", said(button()))
    }

    /** With the keys of a computer, on a card: it is still there, with the focus. */
    @Test
    fun anotherSortThatComesByItselfDoesNotTakeTheCardUnderTheKeysAway() = inFrench {
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        val name = sample.of(first).sortedBy { it.title }.first().title
        fun card() = nodes().first { SemanticsActions.RequestFocus in it.config && said(it) == name && it.config.getOrNull(SemanticsProperties.Focused) != null }
        card().config[SemanticsActions.RequestFocus].action!!.invoke()
        frames(5)
        fun on() = nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.map(::said)
        assertEquals(listOf(name), on())
        sort.value = latest
        frames(20)
        assertEquals(listOf(name), on())
        assertEquals("Trier : Nom, de A à Z", said(button()))
    }

    @Test
    fun anotherSortThatComesByItselfLeavesTheCategoryThatIsOpenAsItWasRead() = inFrench {
        val sort = byNameAtFirst()
        frames(5)
        held.openCategory(sample.categories[1])
        until("the grid") { held.grid.layoutInfo.totalItemsCount == 40 }
        held.grid.requestScrollToItem(20)
        frames(10)
        val at = held.grid.firstVisibleItemIndex
        val first = held.grid.layoutInfo.visibleItemsInfo.first().key
        sort.value = latest
        frames(20)
        assertEquals(at to first, held.grid.firstVisibleItemIndex to held.grid.layoutInfo.visibleItemsInfo.first().key)
        assertEquals("Trier : Nom, de A à Z", said(button()))
        // All the orders there are now are offered.
        choose("Mieux notés")
        until("back at its start") { held.grid.firstVisibleItemIndex == 0 }
        assertEquals("Trier : Mieux notés", said(button()))
    }

    /** Come back to, the screen shows what became of the sort meanwhile. */
    @Test
    fun anotherSortThatComesByItselfIsThereAsTheScreenIsOpenedAgain() = inFrench {
        val sort = byNameAtFirst()
        until("rows") { held.firstOf(first) != null }
        frames(10)
        held.row(first).requestScrollToItem(5)
        frames(10)
        sort.value = latest
        frames(10)
        assertEquals("Trier : Nom, de A à Z", said(button()))
        isThere = false
        frames(5)
        isThere = true
        until("sorted") { held.firstOf(first)?.first() == sample.of(first).last() }
        frames(10)
        assertEquals(0, held.row(first).firstVisibleItemIndex)
        assertEquals("Trier : Ajout récent", said(button()))
    }

    // --- a newer catalogue

    /** Whole rows of the grid. */
    private fun added(category: MovieCategory) = List(6) { MovieTitle("source", MovieEntry("new-${category.key}-$it", "Nouveau $it", category.key, "mkv")) }

    private fun replace() {
        for (category in sample.categories) sample.now[category] = added(category) + sample.of(category)
        sample.shown.value = sample.shown.value.copy(replaced = sample.shown.value.replaced + 1)
    }

    /** What it adds shows where the viewer is at the start, and moves nothing elsewhere. */
    @Test
    fun aNewerCatalogueIsReadWithoutMovingTheRowsThatWereGoneThrough() {
        until("rows") { held.firstOf(first) != null }
        frames(10)
        held.row(first).requestScrollToItem(5)
        frames(10)
        val second = sample.categories[1]
        fun startOf(category: MovieCategory) = held.row(category).run { layoutInfo.visibleItemsInfo.first { it.index == firstVisibleItemIndex }.key }
        assertEquals("source/0-5" to "source/1-0", startOf(first) to startOf(second))
        replace()
        until("read again") { held.firstOf(first)?.first()?.title == "Nouveau 0" && held.firstOf(second)?.first()?.title == "Nouveau 0" }
        frames(10)
        assertEquals("source/0-5" to "source/new-1-0", startOf(first) to startOf(second))
    }

    @Test
    fun aNewerCatalogueIsReadInTheCategoryThatIsOpenWithoutMovingIt() {
        frames(5)
        held.openCategory(sample.categories[1])
        until("the grid") { held.grid.layoutInfo.totalItemsCount == 40 }
        held.grid.requestScrollToItem(20)
        frames(10)
        val before = held.grid.layoutInfo.visibleItemsInfo.first().key
        replace()
        until("read again") { held.grid.layoutInfo.totalItemsCount == 46 }
        frames(10)
        assertEquals(before, held.grid.layoutInfo.visibleItemsInfo.first().key)
    }

    /** Nothing sorts them, or there is nothing to sort: no button. */
    @Test
    fun thereIsNoButtonWhereNothingIsToBeSorted() = inFrench {
        frames(20)
        assertEquals(emptyList(), nodes().filter { said(it).startsWith("Trier") })
        sortable()
        val empty = sample.source(MutableStateFlow(MoviesShown(emptyList(), MoviesNotice.EMPTY)))
        val other = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) { UiAppTheme { CompositionLocalProvider(LocalMoviePosters provides posters) { MoviesScreen(empty, HeldMovies(), playing, {}) } } }
        try {
            repeat(20) { Thread.sleep(20); loop.run(); other.render(it * 16_000_000L).close(); loop.run() }
            assertEquals(emptyList(), nodes(other).filter { said(it).startsWith("Trier") })
        } finally {
            other.close()
        }
    }

    /** By the keys of a computer: they open on the order in use, the arrows go through them, and Enter chooses. */
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun theOrdersAreGoneThroughByTheKeys() = inFrench {
        val chosen = mutableListOf<TitleSort>()
        val aim = KeyAim().also { it.isOn = true }
        val shown = ShownSort(TitleSort(TitleOrder.YEAR), listOf(TitleOrder.ADDED, TitleOrder.NAME, TitleOrder.YEAR, TitleOrder.PROVIDER))
        val panel = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalKeyAim provides aim) { SortPanel(shown) { chosen += it } } }
        }
        try {
            fun settle() = repeat(15) { Thread.sleep(20); loop.run(); nanos += 16_000_000; panel.render(nanos).close(); loop.run() }
            fun press(key: Key) {
                for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) panel.sendKeyEvent(KeyEvent(key, type))
                settle()
            }
            settle()
            val lines = nodes(panel).filter { SemanticsProperties.Selected in it.config }
            assertEquals(listOf("Ajout récent", "Nom", "Année", "Ordre du fournisseur"), lines.map { said(it).substringBefore(", ") })
            assertEquals(listOf(false, false, true, false), lines.map { it.config[SemanticsProperties.Selected] })
            assertTrue(lines.all { it.size.height >= 48 })
            assertEquals("Année, plus récentes d’abord. Choisir à nouveau : plus anciennes d’abord", said(lines[2]))
            press(Key.DirectionUp)
            press(Key.Enter)
            assertEquals(listOf(TitleSort(TitleOrder.NAME)), chosen)
            press(Key.DirectionDown)
            press(Key.Enter)
            assertEquals(TitleSort(TitleOrder.YEAR, isReversed = true), chosen.last())
        } finally {
            panel.close()
        }
    }

    /** A series is not added once and for all: what its date is of is told, where the others tell their way. */
    @Test
    fun whatTheLatestSeriesAreIsTold() = inFrench {
        for ((words, expected) in listOf(TitleWords.MOVIES to "Ajout récent", TitleWords.SERIES to "Ajout récent, dernier épisode ou mise à jour")) {
            val panel = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
                UiAppTheme { CompositionLocalProvider(LocalTitleWords provides words) { SortPanel(latest) {} } }
            }
            try {
                repeat(5) { Thread.sleep(20); loop.run(); panel.render(it * 16_000_000L).close(); loop.run() }
                assertEquals(expected, said(nodes(panel).first { SemanticsProperties.Selected in it.config }))
            } finally {
                panel.close()
            }
        }
    }

    private fun inFrench(body: () -> Unit) {
        val language = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try { body() } finally { Locale.setDefault(language) }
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
