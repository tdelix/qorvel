package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_categories_hidden
import io.github.zimbrel.qorvel.resources.categories_all_hidden
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.list_favourites
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.load_error_still_open
import io.github.zimbrel.qorvel.resources.menu_hide_category
import io.github.zimbrel.qorvel.resources.menu_hide_many_categories
import io.github.zimbrel.qorvel.resources.menu_leave_begun
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_failed_help
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_sentence_help
import io.github.zimbrel.qorvel.resources.organize_category_hidden
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_moved
import io.github.zimbrel.qorvel.tv.channels.ListGeometry
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.failure
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.pluralStringResource

/** Where the remote is in the movies, from the categories to one movie. */
internal enum class MoviesLevel { CATEGORIES, MOVIES, CARD }

/**
 * Movies read, those of the category [of] and of nothing else.
 *
 * @param stored that of the [CatalogueState] they were read in.
 * @param sort how they are sorted, null for those of the profile, and where nothing sorts them.
 * @param replaced as [stored].
 */
internal data class MovieList(val of: MovieCategory, val movies: List<MovieEntry>, val isWhole: Boolean, val stored: Int, val sort: TitleSort? = null, val replaced: Int = 0) {
    /** Whether [catalogue] holds nothing more, nor anything newer, than when they were read. */
    fun isOf(catalogue: CatalogueState?): Boolean = stored == catalogue?.stored && replaced == catalogue.replaced
}

/**
 * The category the remote was on last, and the movie that plays, kept while the movies are closed, or made again once the adult channels are
 * locked: it then plays again only if the profile is shown it.
 */
internal class LastCategory(var category: MovieCategory? = null, var playing: MovieEntry? = null)

/** The place in the movies, and what was read of them, kept while a movie plays over them. */
internal class MoviesPlace(val last: LastCategory = LastCategory()) {
    var level by mutableStateOf(MoviesLevel.CATEGORIES)
    var catalogue by mutableStateOf<CatalogueState?>(null)
    var categories by mutableStateOf<List<MovieCategory>?>(null)

    /** The movies the profile began, null until they are read. */
    var begun by mutableStateOf<List<BegunMovie>?>(null)

    /** What the movies beside the categories are to be: those of the category the remote is on. */
    var asked by mutableStateOf<MovieCategory?>(null)
    var list by mutableStateOf<MovieList?>(null)
    var movie by mutableStateOf<MovieEntry?>(null)

    /** The lists of the profile, the favourites first; null until they are read, or where it has none. */
    var own by mutableStateOf<List<OwnList>?>(null)
        private set

    /** What the line [category] of the profile holds, null for any other. */
    fun ownOf(category: MovieCategory): OwnList? = category.own?.let { line -> own?.firstOrNull { it.line == line } }

    /** The line the remote is to go to as soon as it is there. */
    private var awaited: OwnLine? = null

    /**
     * The lists of the profile are [now]: one that has another name keeps the remote, and after one that is gone it goes to the next playlist, or else to
     * the one before, or to the favourites.
     */
    fun follow(now: List<OwnList>) {
        val before = own.orEmpty()
        own = now
        fun renewed(category: MovieCategory) = ownOf(category)?.category ?: category
        asked = asked?.let(::renewed)
        list = list?.let { it.copy(of = renewed(it.of)) }
        line = line?.let(::renewed)
        val at = before.indexOfFirst { it.line == line?.own }
        if (at >= 0 && now.none { it.line == before[at].line } && level != MoviesLevel.CARD) {
            callTo((before.drop(at + 1) + before.take(at).asReversed()).firstNotNullOfOrNull { ownOf(it.category) }?.category)
        }
        awaited?.let(::goTo)
    }

    /** The remote goes to the line of [playlist], now or once it is there. */
    fun goTo(playlist: OwnLine) {
        val its = own?.firstOrNull { it.line == playlist }
        awaited = playlist.takeIf { its == null }
        if (its != null) callTo(its.category)
    }

    /** The titles of [line], in which the remote is or beside which it is. */
    private fun shownOf(line: OwnLine): MovieList? = shown?.takeIf { it.of.own == line }

    private fun change(line: OwnLine, titles: (List<MovieEntry>) -> List<MovieEntry>) {
        own = own?.map { if (it.line == line) it.copy(titles = titles(it.titles)) else it }
    }

    /** [title] is no longer in [line]: the remote that is on it there goes to its neighbour, or to the line once there is none. */
    fun leave(line: OwnLine, title: MovieEntry) {
        change(line) { titles -> titles.filter { it.key != title.key } }
        val there = shownOf(line)
        // Beside the categories, they are read again by themselves.
        if (there == null || level == MoviesLevel.CATEGORIES) return
        val others = there.movies.filter { it.key != title.key }
        list = there.copy(movies = others)
        if (movie?.key == title.key) {
            val next = others.getOrNull(there.movies.indexOfFirst { it.key == title.key }) ?: others.lastOrNull()
            if (level == MoviesLevel.CARD) neighbour = next else movie = next
        }
        if (others.isEmpty() && level == MoviesLevel.MOVIES) up()
        callsBack++
    }

    /** [title] is in [line] again, at the place [index] it had: the remote is on it, if it [stayed] where it was. */
    fun comeBack(line: OwnLine, title: MovieEntry, index: Int, stayed: Boolean) {
        fun List<MovieEntry>.withIt() = filter { it.key != title.key }.let { others -> others.toMutableList().apply { add(index.coerceIn(0, others.size), title) } }
        change(line) { it.withIt() }
        val there = shownOf(line)
        if (there != null) list = there.copy(movies = there.movies.withIt())
        if (stayed) {
            movie = title
            this.line?.takeIf { it.own == line && level == MoviesLevel.CATEGORIES }?.let(::enter)
        }
        if (level != MoviesLevel.CATEGORIES) callsBack++
    }

    /** What was read of [asked], null until it is. */
    val shown: MovieList? get() = list?.takeIf { it.of == asked }

    /** The remote went in the list, which was read then: it stays as it is until the remote is out of it. */
    var isStill by mutableStateOf(false)

    /** How the titles of a category are to be sorted, null until it is known, and where nothing sorts them. */
    var sort by mutableStateOf<ShownSort?>(null)

    /** Counts the times the titles in which the remote is are to be read again, sorted anew. */
    var sortings by mutableIntStateOf(0)
        private set

    /** Among the titles, the remote is on the button that sorts them, above. */
    var isOnSort by mutableStateOf(false)

    /**
     * The arrow down, on that button: back where the remote is, the focus having come to it by itself when it is not [isOnSort]. It does for an instant
     * as the page of a title closes, which is not to keep the remote there.
     */
    fun leaveSort() {
        if (isOnSort) isOnSort = false else callsBack++
    }

    /** Beside the categories, the wall that is at its start stays there as [read] takes the place of what it shows: what comes first is to be seen. */
    fun show(read: MovieList) {
        val its = wall?.third
        list = read
        if (its != null && level == MoviesLevel.CATEGORIES && its.firstVisibleItemIndex == 0 && its.firstVisibleItemScrollOffset == 0) its.requestScrollToItem(0)
    }

    /** The viewer had the titles sorted by [chosen], from among them. */
    fun sortBy(chosen: TitleSort) {
        sort = sort?.copy(inUse = chosen)
        if (level != MoviesLevel.MOVIES) return
        isStill = false
        sortings++
    }

    /** The remote went from one category to another since the movies opened. */
    var hasMoved = false

    /** An arrow is down on the categories: it may be held, and they go by. The first repeat of a key comes long after the key. */
    var isArrowDown by mutableStateOf(false)

    /** Where the remote was last on the left. */
    var line: MovieCategory? by last::category

    val rest = RemoteRest()
    val seenPosters = SeenPosters()
    private var wall: Triple<MovieCategory, TitleSort?, LazyGridState>? = null

    /** The wall of [list], where it was left if it is that of the last time, else on the movie the remote was on last. */
    fun wallOf(list: MovieList?): LazyGridState {
        wall?.let { (of, sort, state) -> if (of == list?.of && sort == list.sort) return state }
        return LazyGridState(rowOf(list.indexOf(movie)) * COLUMNS).also { if (list != null) wall = Triple(list.of, list.sort, it) }
    }

    /** Counts the times the remote is to go again to [movie], or to [line], its place having changed under it. */
    var callsBack by mutableIntStateOf(0)
        private set

    /** Where the remote is: once it differs, it went elsewhere. */
    val spot: Any get() = Triple(level, line, movie?.key)

    /** The titles begun beside the categories, or in which the remote is. */
    private val begunShown: MovieList? get() = list?.takeIf { it.of.isBegun && asked?.isBegun == true }

    /** Those of a line of the profile, whichever: they may change under the card of one of them. */
    private val ofProfile: MovieList? get() = shown?.takeIf { !it.of.isOfProvider }

    /** Where the remote goes from the card of a title that was taken out of those begun, or of its list, under it. */
    private var neighbour: MovieEntry? = null

    /**
     * [title] is no longer one of those begun: the remote that is still on it goes to its neighbour, the next one or else the one before.
     * After the last of them, their line goes too, and the remote that was on it, or in it, goes to the first category. Elsewhere, on another
     * title or in a card, it stays, unless nothing is left on the screen; its card leads to that neighbour once it is closed.
     */
    fun leaveBegun(title: MovieEntry) {
        begun = begun?.filter { it.movie.key != title.key }
        val shown = begunShown
        val others = shown?.movies.orEmpty().filter { it.key != title.key }
        val isOfIt = shown != null && level != MoviesLevel.CATEGORIES && movie?.key == title.key
        val isOnIt = isOfIt && level == MoviesLevel.MOVIES
        val isOnTheirLine = level == MoviesLevel.CATEGORIES && line?.isBegun == true
        when {
            isOnIt && others.isEmpty() || begun.isNullOrEmpty() && (isOnTheirLine || categories.isNullOrEmpty()) -> goToFirstCategory()
            // Beside the categories, they are read again by themselves.
            shown == null || level == MoviesLevel.CATEGORIES -> return
            else -> {
                val next = others.getOrNull(shown.movies.indexOfFirst { it.key == title.key }) ?: others.lastOrNull()
                if (isOnIt) movie = next else if (isOfIt) neighbour = next
                list = shown.copy(movies = others)
            }
        }
        callsBack++
    }

    /** The card closes on its title, begun again if it was played from there after it was taken out, else on its [neighbour]. */
    private fun leaveCard() {
        val shown = ofProfile
        fun List<MovieEntry>.hasIt() = any { it.key == movie?.key }
        if (shown != null && !shown.movies.hasIt()) {
            val now = ownOf(shown.of)?.titles ?: begun.orEmpty().take(BEGUN_SHOWN).map { it.movie }
            if (now.hasIt()) list = shown.copy(movies = now) else neighbour?.let { movie = it }
        }
        level = MoviesLevel.MOVIES
    }

    private fun goToFirstCategory() {
        list = null
        asked = null
        line = null
        isStill = false
        level = MoviesLevel.CATEGORIES
    }

    /** [title] is one of those begun again, at the place [index] it had among them, of the line [of]: the remote is on it, if it [stayed] where it was. */
    fun comeBackToBegun(title: BegunMovie, index: Int, of: MovieCategory, stayed: Boolean) {
        fun <T> List<T>.with(one: T) = toMutableList().apply { add(index.coerceIn(0, size), one) }
        val others = begun.orEmpty().filter { it.movie.key != title.movie.key }
        begun = others.with(title)
        val there = begunShown
        when {
            there != null -> list = there.copy(movies = there.movies.filter { it.key != title.movie.key }.with(title.movie))
            !stayed || others.isNotEmpty() || level != MoviesLevel.CATEGORIES -> return
            else -> {
                line = of
                enter(of)
            }
        }
        if (stayed) movie = title.movie
        if (level != MoviesLevel.CATEGORIES) callsBack++
    }

    private val reading = Mutex()

    /** There are categories, and the profile hid them all. */
    var isAllHidden by mutableStateOf(false)
        private set

    /** Reads the categories, one time after the other: what was read before a gesture does not come after what it changed. [then] goes with them. */
    suspend fun readCategories(source: TitlesSource, then: (List<MovieCategory>) -> Unit = {}) = reading.withLock {
        val read = source.categories()
        isAllHidden = read.none { it.isArranged } && source.organizer?.hidesSome() == true
        categories = read
        then(read)
    }

    /** The categories are [now] those of a newer catalogue: the remote stays on its line, by the name it has there, or goes to the first one once it is gone. */
    fun followCategories(now: List<MovieCategory>) {
        val on = line?.takeIf { it.isOfProvider } ?: return
        val its = now.firstOrNull { it.key == on.key }
        if (its == on || level != MoviesLevel.CATEGORIES) return
        if (its == null) return callTo(null)
        if (asked == on) asked = its
        line = its
    }

    /** The remote is on the line of [category], and not in its movies. */
    fun isOn(category: MovieCategory?): Boolean = level == MoviesLevel.CATEGORIES && line == category

    /** The remote goes to [category], null for the first one there is. */
    fun callTo(category: MovieCategory?) {
        line = category
        asked = category
        isStill = false
        level = MoviesLevel.CATEGORIES
        callsBack++
    }

    /** Asks for the catalogue again, after a failure. */
    var attempt by mutableIntStateOf(0)

    /** The movies of a category are being stored: more is to come. */
    val isFilling: Boolean get() = catalogue?.let { it.isReading && it.held !is MoviesHeld.Whole } ?: true

    /** Before another look at a catalogue that fills: a second at most, or as it is whole; the last look is made whenever it comes. */
    suspend fun awaitMore() {
        withTimeoutOrNull(LOOKS_EVERY) { snapshotFlow { isFilling }.first { !it } }
    }

    fun retry() {
        catalogue = null
        attempt++
    }

    /** The line of [categories] the remote starts on: those begun, the favourites if there are some, or else the first category. */
    fun firstOf(categories: List<MovieCategory>): Int =
        categories.indexOfFirst { it.isOfProvider || it.isBegun || it.own == OwnLine.Favourites && ownOf(it)?.titles?.isNotEmpty() == true }.coerceAtLeast(0)

    /** In the list of the movies [of], as soon as there is one; a line of the profile that is empty says so beside it, and nothing is on its way there. */
    fun enter(of: MovieCategory) {
        if (of.own != null && ownOf(of)?.titles.isNullOrEmpty()) return
        asked = of
        isStill = false
        isOnSort = false
        level = MoviesLevel.MOVIES
    }

    /** One level up; false from the top, which the screen leaves. */
    fun up(): Boolean = when (level) {
        MoviesLevel.CARD -> true.also {
            // The last of those begun, or of a list, may have gone under the card.
            val isEmptied = ofProfile?.movies?.isEmpty() == true
            when {
                !isEmptied -> leaveCard()
                asked?.isBegun == true && begun.isNullOrEmpty() -> goToFirstCategory()
                else -> {
                    level = MoviesLevel.CATEGORIES
                    isStill = false
                }
            }
        }
        MoviesLevel.MOVIES -> true.also {
            level = MoviesLevel.CATEGORIES
            isStill = false
        }
        MoviesLevel.CATEGORIES -> false
    }
}

/**
 * The movies of the source, by category: the categories on the left, a wall of the movies of the one the remote is on beside them, then a card
 * where a movie is played, from where it stopped or from its start. What is there of the catalogue shows at once; the provider is asked for the
 * rest, or for a newer one, behind it.
 *
 * Back and the arrow to the start go up one level.
 *
 * @param onTop they were pressed on the categories, or on a sentence in their place: only the rail is above.
 * @param hasRemote false while the rail over it has the keys.
 * @param onPlay a movie is to play from [startMs].
 */
@Composable
internal fun MoviesScreen(
    source: MoviesSource,
    level: RenderLevel,
    place: MoviesPlace,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
    hasRemote: Boolean = true,
    onPlay: (MovieEntry, startMs: Long?) -> Unit,
) = TitlesScreen(source, level, place, onTop, modifier, hasRemote) { movie, category, posters ->
    Card(movie, source, category, posters, level, remember { FocusRequester() }, onPlay = onPlay)
}

/** What a title opens, with the category it is in: it takes the remote by itself. */
internal typealias TitleCard = @Composable (title: MovieEntry, category: MovieCategory?, posters: PosterReads) -> Unit

/** The screen of a catalogue, as [MoviesScreen] is that of the movies: only its [card] and [LocalCatalogueWords] know what its titles are. */
@Composable
internal fun TitlesScreen(
    source: TitlesSource,
    level: RenderLevel,
    place: MoviesPlace,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
    hasRemote: Boolean = true,
    card: TitleCard,
) {
    LaunchedEffect(source, place) { source.begun.collect { place.begun = it } }
    val favourites = stringResource(Res.string.list_favourites)
    LaunchedEffect(source, place, favourites) { source.lists?.all?.collect { all -> place.follow(all.map { if (it.line == OwnLine.Favourites) it.copy(name = favourites) else it }) } }
    LaunchedEffect(source, place) { source.sorting?.shown?.collect { place.sort = it } }
    LaunchedEffect(source, place, place.attempt) { source.catalogue.collect { place.catalogue = it } }
    LaunchedEffect(source, place) {
        var read: CatalogueState? = null
        snapshotFlow { place.catalogue?.takeIf { it.held !is MoviesHeld.Nothing }?.let { it to (place.level == MoviesLevel.CATEGORIES) } }.filterNotNull().conflate().collect { (now, isAmongThem) ->
            val isNewer = now.replaced != (read?.replaced ?: now.replaced)
            // Those of a newer catalogue wait for the remote to be out of the titles.
            if (read != null && now.stored == read?.stored && !(isNewer && isAmongThem)) return@collect
            read = now
            // Known first: their line is above the others, which are not to move for it.
            snapshotFlow { place.begun }.filterNotNull().first()
            if (source.lists != null) snapshotFlow { place.own }.filterNotNull().first()
            place.readCategories(source) { if (isNewer) place.followCategories(it) }
            place.awaitMore()
        }
    }
    val currentOnTop by rememberUpdatedState(onTop)
    val up = { if (!place.up()) currentOnTop() }
    val menus = rememberTitlesMenus()
    val mover = remember(source, place) { CategoryMover() }
    val ticks = remember(source, place) { CategoryTicks() }
    BackHandler(enabled = hasRemote) { if (!mover.cancel() && !menus.onBack() && !ticks.onBack(place.categories.orEmpty())) up() }
    val gestures = remember(source, place, menus) { OwnListGestures(source.lists, place, menus) }
    val kind = LocalCatalogueWords.current.kind
    val sorter = remember(source, place, menus, kind) { TitlesSorter(source, place, menus, kind) }
    val ofCategory = categoryMenus(source, place, menus, mover, ticks)
    val menuOf = TitlesMenusOf(titleMenus(source, place, menus, gestures, sorter)) { category -> if (ticks.isOn) ofCategory(category) else gestures.menuOf(category) ?: ofCategory(category) }
    val menuHere = {
        when (place.level) {
            MoviesLevel.CATEGORIES -> place.line?.let(menuOf.category)
            MoviesLevel.MOVIES -> place.movie?.takeUnless { place.isOnSort }?.let(menuOf.title)
            MoviesLevel.CARD -> null
        }
    }
    val saveMove = categoryMoves(source, place, menus)
    // What the keys do here is fixed, as the settings say.
    val detector = rememberGestureDetector(DefaultMapping) { action, _ -> if (action == RemoteAction.MENU) menuHere()?.let(menus::open) }
    val okMayBeLong = remember { booleanArrayOf(false) }
    val towardsStart = arrowTowardsStart()
    // Back alone ends the ticks.
    val stepBack = rememberStepBack { if (!ticks.isOn) up() }
    val words = LocalCatalogueWords.current
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(MOVIES_TAG).onPreviewKeyEvent {
        place.rest.onKey(it)
        if (mover.onKey(it, saveMove)) return@onPreviewKeyEvent true
        if (it.key in OK_KEYS) {
            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) okMayBeLong[0] = !menus.isOpen && menuHere() != null
            if (okMayBeLong[0] && detector.onKeyEvent(RemoteContext.VOD_BROWSE, it.nativeKeyEvent)) return@onPreviewKeyEvent true
        }
        menus.onKey(it, towardsStart)
    }.onKeyEvent(stepBack::onKey)) {
        if (place.level != MoviesLevel.CARD) ScreenBand {}
        val catalogue = place.catalogue
        val move = mover.move
        val arranged = place.categories.orEmpty().let { all -> remember(all, move) { mover.arranged(all) } }
        val categories = withThoseOfProfile(arranged, place)
        val end = catalogue?.end
        val besideTheBand = Modifier.padding(start = ScreenBand.WIDTH)
        when {
            catalogue != null && catalogue.held !is MoviesHeld.Nothing && categories.isNotEmpty() ->
                CompositionLocalProvider(LocalStepBack provides stepBack) { Browsing(categories, catalogue, source, level, place, hasRemote, menus, menuOf, sorter, mover, saveMove, ticks, onNewPlaylist = { gestures.make() }, card) }
            place.isAllHidden && place.categories != null ->
                Message(stringResource(Res.string.categories_all_hidden, stringResource(Res.string.hidden_items_title)), MOVIES_EMPTY_TAG, hasRemote, besideTheBand)
            end == null || catalogue.held !is MoviesHeld.Nothing && place.categories == null ->
                Message(if (hasLasted()) catalogue.loadingText() else "", MOVIES_LOADING_TAG, hasRemote, besideTheBand)
            end == MoviesLoad.LOADED -> Message(stringResource(words.empty), MOVIES_EMPTY_TAG, hasRemote, besideTheBand)
            else -> Failure(end, place, hasRemote, besideTheBand)
        }
        ticks.Content(place.categories.orEmpty())
        menus.Content(level, noticeBottom = if (ticks.isOn) ABOVE_TICKS else 40.dp)
        gestures.Content()
        // The focus stays on the line as it moves: where it is now is told.
        if (move != null) {
            val told = stringResource(Res.string.list_moving_at, move.category.name, move.to + 1, move.count)
            Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = told })
        }
    }
}

/** What a long OK opens on a [title], and on a [category]: null where there is nothing to do. */
internal class TitlesMenusOf(val title: (MovieEntry) -> TitlesMenu?, val category: (MovieCategory) -> TitlesMenu?)

/** The menu of a title: to take it out of those begun where they show, then what the profile does with it in its lists, then how those of its category are sorted. Null when there is nothing to do. */
@Composable
private fun titleMenus(source: TitlesSource, place: MoviesPlace, menus: TitlesMenus, gestures: OwnListGestures, sorter: TitlesSorter): (MovieEntry) -> TitlesMenu? {
    val name = stringResource(Res.string.movies_begun)
    fun leaveBegun(title: MovieEntry, of: MovieCategory, index: Int, began: BegunMovie) = TitlesMenuLine(Said(Res.string.menu_leave_begun, listOf(name)), isHiding = true) {
        menus.write(Said(Res.string.organize_group_left, listOf(name, title.title))) {
            val putBack = source.leaveBegun(title) ?: return@write TitlesChange(Said(Res.string.organize_failed))
            place.leaveBegun(title)
            TitlesChange(failure = null) {
                val from = place.spot
                putBack().also { if (it) place.comeBackToBegun(began, index, of, stayed = place.spot == from) }
            }
        }
    }
    return { title ->
        val shown = place.shown
        val at = shown?.movies.orEmpty().indexOfFirst { it.key == title.key }
        val index = place.begun.orEmpty().indexOfFirst { it.movie.key == title.key }
        val began = place.begun?.getOrNull(index)
        // On the side of the wall that this title is not on.
        val side = if (at % COLUMNS < COLUMNS / 2) TitlesMenuSide.AT_THE_END else TitlesMenuSide.BESIDE_THE_BAND
        val lines = listOfNotNull(if (shown != null && shown.of.isBegun && began != null) leaveBegun(title, shown.of, index, began) else null) + gestures.linesOf(title, side) + listOfNotNull(sorter.line(side))
        if (shown == null || lines.isEmpty()) null else TitlesMenu(Said { title.title }, lines, side)
    }
}

/**
 * The menu of a category, null for a line that is none of the provider: it is moved, or hidden, alone or with others. While [ticks] are on, that
 * of what is ticked, wherever the remote is among them.
 */
private fun categoryMenus(source: TitlesSource, place: MoviesPlace, menus: TitlesMenus, mover: CategoryMover, ticks: CategoryTicks): (MovieCategory) -> TitlesMenu? {
    val organizer = source.organizer ?: return { null }
    fun hide(those: List<MovieCategory>, done: Said, onNotHidden: () -> Unit = {}) = menus.write(done) { hidden(those, source, organizer, place, onNotHidden) }
    return { category ->
        val all = place.categories.orEmpty()
        if (ticks.isOn) ticks.menu(all) { those ->
            val keys = those.mapNotNullTo(HashSet()) { it.key }
            ticks.end()
            hide(those, Said { pluralStringResource(Res.plurals.batch_categories_hidden, those.size, LocalFormats.current.number(those.size)) }) {
                if (place.level == MoviesLevel.CATEGORIES && !ticks.isOn) ticks.resume(keys)
            }
        } else if (!category.isArranged || category !in all) null else TitlesMenu(
            Said { category.name },
            listOfNotNull(
                TitlesMenuLine(Said(Res.string.menu_move), isHiding = false) { mover.start(category, all) }.takeIf { all.count { it.isArranged } > 1 },
                TitlesMenuLine(Said(Res.string.menu_hide_category, listOf(category.name)), isHiding = true) {
                    hide(listOf(category), Said(Res.string.organize_category_hidden, listOf(category.name)))
                },
                TitlesMenuLine(Said(Res.string.menu_hide_many_categories), isHiding = true) { ticks.start(category) }.takeIf { all.count { it.isArranged } > 1 },
            ),
            TitlesMenuSide.BESIDE_THE_BAND,
        )
    }
}

/**
 * Hides [those], all at once: the remote that was on one of them goes to the next one that stays, or else to the one before. Back shows them
 * all again. [onNotHidden] when they are to be as they were, then or because nothing was written.
 */
private suspend fun hidden(those: List<MovieCategory>, source: TitlesSource, organizer: CategoryOrganizer, place: MoviesPlace, onNotHidden: () -> Unit): TitlesChange {
    val names = those.mapNotNull { category -> category.key?.let { it to category.name } }.toMap()
    val end = organizer.hide(names)
    if (end != GestureEnd.Done) return TitlesChange(end.said()).also { onNotHidden() }
    val before = place.categories.orEmpty()
    val line = place.line
    place.readCategories(source) { left ->
        // Gone elsewhere while it was written, the remote stays there, unless nothing is left there either.
        val isNothingLeft = left.isEmpty() && place.begun.isNullOrEmpty()
        val at = before.indexOf(place.line).coerceAtLeast(0)
        if (those.any(place::isOn) || isNothingLeft) place.callTo((before.drop(at) + before.take(at).asReversed()).firstOrNull { it in left })
    }
    return TitlesChange(failure = null) {
        val from = place.line
        (organizer.show(names.keys) == GestureEnd.Done).also { isDone ->
            if (isDone) place.readCategories(source) { _ ->
                if (place.isOn(from)) {
                    place.callTo(line ?: those.first())
                    onNotHidden()
                }
            }
        }
    }
}

/** What OK does of a category that moved: it stays there, once that is written. */
private fun categoryMoves(source: TitlesSource, place: MoviesPlace, menus: TitlesMenus): (CategoryMove) -> Unit = { move ->
    val key = move.category.key
    if (key != null && move.hasMoved) {
        // At once; as it is written after that, or as it was before.
        place.categories = move.arranged + place.categories.orEmpty().filterNot { it.isArranged }
        menus.write(Said(Res.string.organize_moved)) {
            val end = source.organizer?.move(key, move.after?.key, move.before?.key) ?: GestureEnd.Failed
            place.readCategories(source)
            TitlesChange(if (end == GestureEnd.Done) null else end.said())
        }
    }
}

internal fun GestureEnd.said(): Said = failure() ?: Said(Res.string.organize_failed)

/** The lines of the profile come first: the movies it began, once there is one, its favourites, its playlists and what makes another; alone when it hid every category. */
@Composable
private fun withThoseOfProfile(categories: List<MovieCategory>, place: MoviesPlace): List<MovieCategory> {
    if (categories.isEmpty() && !place.isAllHidden) return categories
    val begun = MovieCategory(null, stringResource(Res.string.movies_begun), isBegun = true).takeIf { place.begun.orEmpty().isNotEmpty() }
    val another = MovieCategory(null, stringResource(Res.string.menu_new_playlist), own = OwnLine.NewPlaylist)
    val own = place.own?.let { lists -> lists.map { it.category } + another }.orEmpty()
    return remember(categories, begun, own) { listOfNotNull(begun) + own + categories }
}

/** False for the instant that what is on the device takes to be read: nothing is said of it. */
@Composable
internal fun hasLasted(): Boolean = produceState(false) {
    delay(TOLD_AFTER)
    value = true
}.value

/** What is said while the catalogue is read and nothing of it shows; why it is not yet, once that lasts. */
@Composable
internal fun CatalogueState?.loadingText(): String =
    stringResource(if (this?.isHeldBack == true) Res.string.load_error_still_open else LocalCatalogueWords.current.loading)

/** A sentence in the middle of what it is given of the screen. */
@Composable
private fun Message(text: String, tag: String, hasRemote: Boolean, modifier: Modifier) {
    val own = remember { FocusRequester() }
    LaunchedEffect(own, hasRemote) { if (hasRemote) own.requestFocus() }
    Box(
        modifier.fillMaxSize().focusRequester(own).focusable().testTag(tag),
        Alignment.Center,
    ) {
        WithBoundedText {
            Text(
                text, Modifier.padding(horizontal = 80.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = CadranColors.TextSecondary, style = cadranText(18.sp), textAlign = TextAlign.Center,
            )
            if (hasRemote && text.isNotEmpty()) Help(Res.string.movies_sentence_help)
        }
    }
}

/** What the keys do where there is a sentence alone: nothing else on the screen says how to leave it. */
@Composable
private fun BoxScope.Help(help: StringResource) = Text(
    helpWithArrows(help), Modifier.align(Alignment.BottomStart).padding(start = ScreenBand.HELP_GAP, bottom = ListGeometry.HELP_BOTTOM, end = 32.dp).testTag(MOVIES_HELP_TAG),
    color = CadranColors.TextSecondary, style = cadranText(11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** The provider did not answer, or has no movies: OK asks again after a failure. */
@Composable
private fun Failure(end: MoviesLoad, place: MoviesPlace, hasRemote: Boolean, modifier: Modifier) {
    val isRetryable = end == MoviesLoad.FAILED
    val text = if (isRetryable) stringResource(LocalCatalogueWords.current.failed) else stringResource(LocalCatalogueWords.current.unsupported)
    val retry = stringResource(Res.string.movies_retry)
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val own = remember { FocusRequester() }
            LaunchedEffect(own, hasRemote) { if (hasRemote) own.requestFocus() }
            WithBoundedText {
                Text(
                    text, Modifier.padding(horizontal = 80.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_FAILED_TAG),
                    color = CadranColors.TextSecondary, style = cadranText(18.sp), textAlign = TextAlign.Center,
                )
            }
            Box(Modifier.padding(top = 18.dp).focusRequester(own)) {
                if (isRetryable) Button(onClick = place::retry, colors = cadranButtonColors()) { Text(retry) } else Box(Modifier.focusable())
            }
        }
        if (hasRemote) WithBoundedText { Help(if (isRetryable) Res.string.movies_failed_help else Res.string.movies_sentence_help) }
    }
}

/** What is read of its name, without the label of its provider: the name is what is searched. */
internal val MovieEntry.title: String get() = MovieTitles.shown(name)

/** 1:23:45, or 23:45 under an hour. */
internal fun shownPosition(positionMs: Long): String {
    val seconds = positionMs / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    fun two(value: Long) = value.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(minutes)}:${two(rest)}" else "$minutes:${two(rest)}"
}

internal const val MOVIES_TAG = "movies"
internal const val MOVIES_LOADING_TAG = "movies-loading"
internal const val MOVIES_EMPTY_TAG = "movies-empty"
internal const val MOVIES_FAILED_TAG = "movies-failed"
internal const val MOVIES_COUNT_TAG = "movies-count"
internal const val MOVIES_NAME_TAG = "movies-name"
internal const val MOVIES_HELP_TAG = "movies-help"
internal const val MOVIES_LETTER_TAG = "movies-letter"
internal const val MOVIES_STATUS_TAG = "movies-status"
internal const val MOVIES_LIST_TAG = "movies-list"
internal const val MOVIES_TITLE_TAG = "movies-title"
internal const val MOVIES_CARD_TAG = "movies-card"
internal const val MOVIES_RESUME_TAG = "movies-resume"
internal const val MOVIES_MISSED_TAG = "movies-missed"
internal const val MOVIES_FROM_START_TAG = "movies-from-start"
internal const val MOVIES_PLAY_TAG = "movies-play"

private val LOOKS_EVERY = 1.seconds

private val TOLD_AFTER = 400.milliseconds

/** Where a notice is clear of how many categories are ticked. */
private val ABOVE_TICKS = 84.dp
