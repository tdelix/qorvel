package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.menu_add_channel_to
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_hidden_items
import io.github.zimbrel.qorvel.resources.menu_hide_category
import io.github.zimbrel.qorvel.resources.menu_hide_many_categories
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_from_playlist
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.ListMove
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.MenuPanel
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.shareAnEntry
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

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
        CompositionLocalProvider(LocalDeviceClock provides evening) { MainFrame(MainEntry.MOVIES, {}, reduced = if (isWhole) null else ({ ReducedBar("Hexa", {}) }), isFullscreen = isWhole) {
            MoviesScreen(source, held, playing, {}, tabs = if (shareAnEntry(rememberWindowSizeClass())) TitlesTabs(MainEntry.MOVIES) {} else null, editing = editing)
        } }
    }

    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })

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

    private fun sortedBy(order: TitleOrder, isReversed: Boolean = false) = sample.also { it.sort = MutableStateFlow(ShownSort(TitleSort(order, isReversed), TitleOrder.entries)) }.source()

    @Test fun sorted360() = shown("movies-sorted-360", 360, 740, source = sortedBy(TitleOrder.ADDED))

    @Test fun sortedSideways() = shown("movies-sorted-740x360", 740, 360, source = sortedBy(TitleOrder.ADDED))

    @Test fun sorted600() = shown("movies-sorted-600", 600, 960, source = sortedBy(TitleOrder.ADDED))

    @Test fun sorted800() = shown("movies-sorted-800x1280", 800, 1280, source = sortedBy(TitleOrder.YEAR))

    @Test fun sorted1280() = shown("movies-sorted-1280x800", 1280, 800, source = sortedBy(TitleOrder.YEAR))

    @Test fun sortedText130() = shown("movies-sorted-360-text130", 360, 740, fontScale = 1.3f, source = sortedBy(TitleOrder.PROVIDER))

    @Test fun sortedText200() = shown("movies-sorted-360-text200", 360, 740, fontScale = 2f, source = sortedBy(TitleOrder.PROVIDER))

    @Test fun sortedRightToLeft() = shown("movies-sorted-360-rtl", 360, 740, direction = LayoutDirection.Rtl, source = sortedBy(TitleOrder.ADDED))

    @Test fun sortedCategory360() = shown("movies-sorted-category-360", 360, 740, source = sortedBy(TitleOrder.YEAR), held = HeldMovies().also { it.openCategory(sample.categories[0]) })

    @Test fun sortedCategory1280() = shown("movies-sorted-category-1280x800", 1280, 800, source = sortedBy(TitleOrder.NAME), held = HeldMovies().also { it.openCategory(sample.categories[0]) })

    private val byYear = ShownSort(TitleSort(TitleOrder.YEAR), TitleOrder.entries)

    private fun orders(name: String, width: Int = 360, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) =
        capture(name, width, 740, fontScale, direction) { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { SortPanel(byYear) {} } }

    /** In each of the languages, with the button in the longest of its words. */
    @Test fun ordersInEachLanguage() {
        for (language in listOf("fr", "en", "nl", "de", "es")) {
            Locale.setDefault(Locale.forLanguageTag(language))
            orders("movies-orders-360-$language")
            if (language != "fr") shown("movies-sorted-360-$language", 360, 740, source = sortedBy(TitleOrder.PROVIDER))
        }
    }

    @Test fun orders800() = orders("movies-orders-800", width = 800)

    @Test fun ordersText200() = orders("movies-orders-360-text200", fontScale = 2f)

    @Test fun ordersRightToLeft() = orders("movies-orders-360-rtl", direction = LayoutDirection.Rtl)

    @Test fun none360() = shown("movies-none-360", 360, 740, source = sample.source(flowOf(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED))))

    @Test fun failedText200() = shown("movies-failed-740x360-text200", 740, 360, fontScale = 2f, source = sample.source(flowOf(MoviesShown(emptyList(), MoviesNotice.FAILED))))

    @Test fun sheet360() = shown("movie-360", 360, 740, held = sheet())

    @Test fun sheetSideways() = shown("movie-740x360", 740, 360, held = sheet())

    @Test fun sheet600() = shown("movie-600", 600, 960, held = sheet())

    @Test fun sheet840() = shown("movie-840", 840, 1200, held = sheet())

    @Test fun sheet1280() = shown("movie-1280x800", 1280, 800, held = sheet())

    @Test fun sheetText130() = shown("movie-360-text130", 360, 740, fontScale = 1.3f, held = sheet())

    @Test fun sheetText200() = shown("movie-360-text200", 360, 740, fontScale = 2f, held = sheet())

    private fun stoppedElsewhere() = sample.also { it.begun.value = listOf(BegunTitle(it.movie, MovieResume(4_335_000, 6_720_000, 2, "Téléviseur du grand salon du rez-de-chaussée"))) }.source()

    @Test fun sheetOfAnotherDevice360() = shown("movie-elsewhere-360", 360, 740, source = stoppedElsewhere(), held = sheet())

    @Test fun sheetOfAnotherDeviceInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        shown("movie-elsewhere-360-text200-de", 360, 740, fontScale = 2f, source = stoppedElsewhere(), held = sheet())
    }

    /** It is offered beside the place of this device. */
    private fun missed() = sample.also { it.missed.value = MovieResume(4_335_000, 6_720_000, 3, "Salon") }.source()

    @Test fun sheetOfAMissedPlace360() = shown("movie-missed-360", 360, 740, source = missed(), held = sheet())

    @Test fun sheetOfAMissedPlace1280() = shown("movie-missed-1280x800", 1280, 800, source = missed(), held = sheet())

    @Test fun sheetOfAMissedPlaceInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        shown("movie-missed-360-text200-de", 360, 740, fontScale = 2f, source = missed(), held = sheet())
    }

    /** The other device may still play it: what is said, and the way to play it here. */
    private fun asked(): MoviePlaying {
        val player = MoviePlayerSource({ _, _ -> error("nothing is asked for") }, { _, _, _ -> }, {}, { null }, elsewhere = { MovieResume(4_335_000, 6_720_000, 2, "Téléviseur du salon") })
        return sample.playing(MovieSession(scope, FakePlaybackEngine<Any>(), player, sample.movie, 4_335_000).also { it.start() })
    }

    @Test fun asked360() = shown("movie-asked-360", 360, 740, playing = asked(), held = sheet())

    @Test fun askedSideways() = shown("movie-asked-740x360", 740, 360, playing = asked(), isWhole = true, held = sheet())

    @Test fun asked1280() = shown("movie-asked-1280x800", 1280, 800, playing = asked(), held = sheet())

    @Test fun askedInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        shown("movie-asked-360-text200-de", 360, 740, fontScale = 2f, playing = asked(), held = sheet())
    }

    @Test fun sheetWithoutSummary360() {
        sample.details = MovieDetails(summary = null, duration = 112.minutes, year = 2019)
        shown("movie-no-summary-360", 360, 740, held = sheet())
    }

    /** The favourites and two playlists of a viewer, among the movies of two sources, whose categories can be arranged. */
    private fun withLists(): MoviesSource {
        sample.ofTwoSources()
        val categories = sample.shown.value.categories
        val kept = listOf(sample.of(categories[0])[1], sample.of(categories[4])[2], sample.of(categories[1])[2], sample.of(categories[3])[0], sample.of(categories[2])[5])
        sample.lists = SampleOwnTitles(kept, "Week-end" to kept.take(3), LONG to emptyList())
        for (source in listOf("source", "other")) sample.organizers[source] = SampleOrganizer(sample.shown, source)
        return sample.source()
    }

    @Test fun lists360() = shown("movies-lists-360", 360, 740, source = withLists())

    @Test fun listsSideways() = shown("movies-lists-740x360", 740, 360, source = withLists())

    @Test fun lists600() = shown("movies-lists-600", 600, 960, source = withLists())

    @Test fun lists800() = shown("movies-lists-800x1280", 800, 1280, source = withLists())

    @Test fun lists1280() = shown("movies-lists-1280x800", 1280, 800, source = withLists())

    @Test fun listsText130() = shown("movies-lists-360-text130", 360, 740, fontScale = 1.3f, source = withLists())

    @Test fun listsText200() = shown("movies-lists-360-text200", 360, 740, fontScale = 2f, source = withLists())

    @Test fun listsRightToLeft() = shown("movies-lists-360-rtl", 360, 740, direction = LayoutDirection.Rtl, source = withLists())

    private fun of(line: OwnLine) = HeldMovies().also { it.openOwn(line) }

    @Test fun favourites360() = shown("movies-favourites-360", 360, 740, source = withLists(), held = of(OwnLine.Favourites))

    @Test fun favourites600() = shown("movies-favourites-600", 600, 960, source = withLists(), held = of(OwnLine.Favourites))

    @Test fun favourites1280() = shown("movies-favourites-1280x800", 1280, 800, source = withLists(), held = of(OwnLine.Favourites))

    @Test fun playlistText200() = shown("movies-playlist-360-text200", 360, 740, fontScale = 2f, source = withLists(), held = of(OwnLine.Playlist("0")))

    @Test fun emptyPlaylist360() = shown("movies-playlist-empty-360", 360, 740, source = withLists(), held = of(OwnLine.Playlist("1")))

    @Test fun emptyPlaylistSidewaysText200() = shown("movies-playlist-empty-740x360-text200", 740, 360, fontScale = 2f, source = withLists(), held = of(OwnLine.Playlist("1")))

    /** With what was just done told under it. */
    private fun sheetTold() = sheet().also { it.told.value = TitleTold({ true }) { stringResource(Res.string.organize_favourite_removed, providerName(sample.movie.title)) } }

    @Test fun sheetWithLists360() = shown("movie-lists-360", 360, 740, source = withLists(), held = sheetTold())

    @Test fun sheetWithListsSideways() = shown("movie-lists-740x360", 740, 360, source = withLists(), held = sheetTold())

    @Test fun sheetWithLists600() = shown("movie-lists-600", 600, 960, source = withLists(), held = sheetTold())

    @Test fun sheetWithLists1280() = shown("movie-lists-1280x800", 1280, 800, source = withLists(), held = sheetTold())

    @Test fun sheetWithListsInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        shown("movie-lists-360-text200-de", 360, 740, fontScale = 2f, source = withLists(), held = sheetTold())
    }

    /** The third category of the first source, put before the others of it. */
    private fun moving(): HeldMovies {
        val groups = sample.categories.take(3).map { LiveGroup(ProviderGroup(it.sourceId, it.key.orEmpty()).encode(), it.name, emptyList()) }
        return HeldMovies().also { it.move = ListMove.ofGroups(groups, setOf(groups.last().key))?.first() }
    }

    @Test fun moveCategory360() = shown("movies-move-360", 360, 740, source = withLists(), held = moving())

    @Test fun moveCategory1280() = shown("movies-move-1280x800", 1280, 800, source = withLists(), held = moving())

    private fun ticking() = HeldMovies().also { it.ticks = TickedCategories("source", setOf("0", "2")) }

    @Test fun hideCategories360() = shown("movies-hide-360", 360, 740, source = withLists(), held = ticking())

    @Test fun hideCategories600() = shown("movies-hide-600", 600, 960, source = withLists(), held = ticking())

    @Test fun hideCategoriesText200() = shown("movies-hide-360-text200", 360, 740, fontScale = 2f, source = withLists(), held = ticking())

    private fun allHidden() = withLists().also {
        runBlocking { for (source in listOf("source", "other")) sample.organizers.getValue(source).hide(sample.categories.associate { it.key.orEmpty() to it.name.orEmpty() }) }
    }

    @Test fun allHidden360() = shown("movies-all-hidden-360", 360, 740, source = allHidden())

    @Test fun allHiddenSidewaysText200() = shown("movies-all-hidden-740x360-text200", 740, 360, fontScale = 2f, source = allHidden())

    private fun menu(name: String, title: @Composable () -> String, width: Int = 360, fontScale: Float = 1f, about: List<String> = emptyList(), vararg entries: StringResource) = capture(name, width, 740, fontScale) {
        val lines = entries.map { stringResource(it, "Aventure") to {} }
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
            MenuPanel(title(), about.mapIndexed { index, _ -> listOf("Week-end", LONG)[index] to {} } + lines) { about.getOrNull(it) }
        }
    }

    private val ofTitle = arrayOf(Res.string.menu_remove_from_playlist, Res.string.menu_add_favourite, Res.string.menu_add_to_playlist)

    @Test fun titleMenu360() = menu("movies-title-menu-360", { sample.movie.title }, entries = ofTitle)

    @Test fun titleMenu800() = menu("movies-title-menu-800", { sample.movie.title }, width = 800, entries = ofTitle)

    @Test fun categoryMenuText200() = menu(
        "movies-category-menu-360-text200", { "Aventure" }, fontScale = 2f,
        entries = arrayOf(Res.string.menu_move, Res.string.menu_hide_category, Res.string.menu_hide_many_categories, Res.string.menu_hidden_items),
    )

    private val playlistsOf: @Composable () -> String = { stringResource(Res.string.menu_add_channel_to, sample.movie.title) }

    @Test fun playlists360() = menu("movies-playlists-menu-360", playlistsOf, about = listOf("déjà dedans", "12 films"), entries = arrayOf(Res.string.menu_new_playlist))

    @Test fun playlistsText200() = menu("movies-playlists-menu-360-text200", playlistsOf, fontScale = 2f, about = listOf("déjà dedans", "12 films"), entries = arrayOf(Res.string.menu_new_playlist))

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

    private companion object {
        /** As long as a name can be. */
        const val LONG = "À voir avec les enfants cet été au chaud"
    }
}
