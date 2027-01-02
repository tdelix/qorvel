package io.github.zimbrel.qorvel.tv.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.menu_hide_help
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.search_found
import io.github.zimbrel.qorvel.resources.search_found_movies
import io.github.zimbrel.qorvel.resources.search_found_movies_series
import io.github.zimbrel.qorvel.resources.search_found_series
import io.github.zimbrel.qorvel.resources.search_help_channels
import io.github.zimbrel.qorvel.resources.search_help_channels_alone
import io.github.zimbrel.qorvel.resources.search_help_menu
import io.github.zimbrel.qorvel.resources.search_help_programmes
import io.github.zimbrel.qorvel.resources.search_help_programmes_alone
import io.github.zimbrel.qorvel.resources.search_help_recent
import io.github.zimbrel.qorvel.resources.search_help_recent_clear
import io.github.zimbrel.qorvel.resources.search_help_tabs
import io.github.zimbrel.qorvel.resources.search_help_text
import io.github.zimbrel.qorvel.resources.search_help_text_alone
import io.github.zimbrel.qorvel.resources.search_help_text_recent
import io.github.zimbrel.qorvel.resources.search_help_titles
import io.github.zimbrel.qorvel.resources.search_help_titles_alone
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.search_none
import io.github.zimbrel.qorvel.resources.search_none_at_all
import io.github.zimbrel.qorvel.resources.search_placeholder
import io.github.zimbrel.qorvel.resources.search_placeholder_movies
import io.github.zimbrel.qorvel.resources.search_placeholder_movies_series
import io.github.zimbrel.qorvel.resources.search_placeholder_series
import io.github.zimbrel.qorvel.resources.search_recent
import io.github.zimbrel.qorvel.resources.search_recent_clear
import io.github.zimbrel.qorvel.resources.search_recent_clear_ask
import io.github.zimbrel.qorvel.resources.search_recent_clear_ask_message
import io.github.zimbrel.qorvel.resources.search_recent_cleared
import io.github.zimbrel.qorvel.resources.search_recent_remove
import io.github.zimbrel.qorvel.resources.search_recent_removed
import io.github.zimbrel.qorvel.resources.search_tab_told
import io.github.zimbrel.qorvel.resources.search_too_short
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.tv.channels.ChannelListCursor
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ListGeometry
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.RowReads
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.channels.shownTitle
import io.github.zimbrel.qorvel.tv.channels.spokenKind
import io.github.zimbrel.qorvel.tv.guide.GuideContext
import io.github.zimbrel.qorvel.tv.guide.GuideSheet
import io.github.zimbrel.qorvel.tv.guide.SheetAction
import io.github.zimbrel.qorvel.tv.guide.rememberSheetScroll
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.MovieSearch
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import io.github.zimbrel.qorvel.tv.movies.TitlesMenu
import io.github.zimbrel.qorvel.tv.movies.TitlesMenuLine
import io.github.zimbrel.qorvel.tv.movies.TitlesMenuSide
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeMenuPanel
import io.github.zimbrel.qorvel.tv.organize.rememberGestureWriting
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.reminders.rememberReminders
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.settings.ConfirmDialog
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.LocalShowsKeyboard
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.SearchSign
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the search takes from the app. */
class SearchSource(
    /** The programmes of the guide whose title answers, in a language (BCP 47), at most [count] on, to see again and to come. */
    val programmes: suspend (query: SearchQuery, language: String, count: Int) -> FoundProgrammes,
    /** All that is known of the programme a channel shows from that time on. */
    val programme: suspend (channel: Channel, start: Instant, language: String) -> ShownProgramme?,
    /** The address of its logo, which may hold credentials. */
    val logoUrl: suspend (channel: Channel) -> String?,
    val logos: suspend () -> LogoLoader,
    val clock: Clock,
    val renderLevel: Flow<RenderLevel>,
    /** What the menu of a channel changes, as from the list. */
    val organizer: ListOrganizer,
    /** Where the names of the channels are looked through: never the main thread, but in the tests. */
    val searching: CoroutineContext = Dispatchers.Default,
    val reminders: ReminderSource = ReminderSource.NONE,
    val movies: MovieSearch = MovieSearch.None,
    val series: MovieSearch = MovieSearch.None,
    /** The last searches of the viewer, on this device alone. */
    val history: SearchHistory = SearchHistory.NONE,
)

/** Where the search is: kept by whoever leaves it for a movie or a series, it opens again there, on what it had found. */
internal class SearchPlace {
    val text = TextFieldState()
    var state by mutableStateOf(SearchState<FoundItem, FoundChannel>())
    var found by mutableStateOf<Found?>(null)

    /** What [found] answers: the text may have gone on since. */
    var answered by mutableStateOf<SearchQuery?>(null)

    /** There are movies to find. */
    var hasMovies by mutableStateOf(false)
    var hasSeries by mutableStateOf(false)

    /** The search is opened to write: the keyboard comes with it, then only when it is asked for. */
    var isTyping by mutableStateOf(true)

    /** The movie whose page is over the search. */
    var movie by mutableStateOf<ShelvedMovie?>(null)

    /** The same for a series. */
    var series by mutableStateOf<ShelvedMovie?>(null)
}

/**
 * The search on the whole screen: the text, and under it, as it is typed, the programmes of the guide, the movies, the series and the channels of [lists] that answer.
 * [lists] may be replaced while it is open. The remote goes through [stepSearch]; the text alone has the focus of the system when the
 * remote is on it, for the keyboard of the device to write there. Without any text, the last searches are under it.
 *
 * @param ranking that of the list, whose groups the menu of a channel is about.
 * @param onPlay a channel is to be watched.
 * @param onReplay the same for a programme of the past.
 * @param onTop the remote goes up from the text, or further than the edge: nothing is above in the search.
 * @param hasRemote false while what is above the search has the keys: the search only shows.
 * @param onMovie the page of a movie is to be shown, [place] kept to come back to.
 * @param onMovies the movies are to be opened: their list was never read.
 * @param onSeries as [onMovie], for a series.
 * @param onAllSeries as [onMovies], for the series.
 * @param band what is before it, in the place the main menu takes.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there but the sheet and its veil.
 */
@Composable
internal fun SearchScreen(
    lists: ChannelLists,
    ranking: ChannelRanking,
    source: SearchSource,
    onPlay: (Channel) -> Unit,
    onReplay: (Channel, programme: ListedProgramme) -> Unit,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
    inset: LiveInset? = null,
    hasRemote: Boolean = true,
    place: SearchPlace = remember { SearchPlace() },
    onMovie: (ShelvedMovie) -> Unit = {},
    onMovies: () -> Unit = {},
    onSeries: (ShelvedMovie) -> Unit = {},
    onAllSeries: () -> Unit = {},
    band: @Composable (RenderLevel) -> Unit = { ScreenBand {} },
) {
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val text = place.text
    val hidden = source.organizer.hidden.collectAsState(emptyList())
    Finding(place, lists, hidden, source, language)
    val found = place.found
    val now = rememberNow(source.clock)
    // As the time goes by, what starts or ends changes part, or goes: only then is anything composed again.
    val parts by remember(found) { derivedStateOf { partsAt(found?.programmes.orEmpty(), now.value, found?.movies, found?.series) } }
    // Null until they are read: nothing is said before.
    val recent by produceState<List<String>?>(null, source) { source.history.recent.collect { value = it } }
    val isEmpty by remember(text) { derivedStateOf { text.text.isEmpty() } }
    val shownRecent = recent.orEmpty().takeIf { isEmpty }.orEmpty()
    val finds = remember(found, parts, shownRecent) {
        if (shownRecent.isNotEmpty()) NOTHING.copy(recent = shownRecent) else found?.let { findsOf(parts, it.channels) } ?: NOTHING
    }
    val isEnough by remember(text) { derivedStateOf { SearchQuery.ofEnough(text.text.toString()) != null } }
    var state by place::state
    val openedAt = remember(state.sheet) { source.clock.now() }
    val reads = remember(source) { RowReads(onAirOf = { _, _ -> emptyFlow() }, source.logoUrl) }
    LaunchedEffect(reads) { reads.run() }

    val keyboard = LocalSoftwareKeyboardController.current
    var isTyping by place::isTyping
    // The text was said to be whole before what it finds was there: the remote goes to it as it comes.
    var awaited by remember { mutableStateOf<String?>(null) }
    val currentFinds by rememberUpdatedState(finds)
    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnTop by rememberUpdatedState(onTop)
    val currentOnMovie by rememberUpdatedState(onMovie)
    val currentOnMovies by rememberUpdatedState(onMovies)
    val currentOnSeries by rememberUpdatedState(onSeries)
    val currentOnAllSeries by rememberUpdatedState(onAllSeries)
    // What was typed was of use: it is among the last searches from then on.
    val isOfUse = { source.history.add(text.text.toString()) }
    val watch = { found: FoundChannel ->
        isOfUse()
        currentOnPlay(found.channel)
    }
    val open = { item: FoundItem ->
        if (item is FoundMovie || item is FoundSeries) isOfUse()
        when (item) {
            is FoundMovie -> currentOnMovie(item.found)
            UnreadMovies -> currentOnMovies()
            is FoundSeries -> currentOnSeries(item.found)
            UnreadSeries -> currentOnAllSeries()
            is FoundLine -> Unit
        }
    }
    val notice = remember { ListNotice() }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val shownLists = rememberUpdatedState(lists)
    // Where the list stands for the menu of a channel, which acts there and is taken back there: the remote is in what was found.
    val menus = remember(hidden, ranking) {
        ChannelListCursor(ChannelListState(ranking, ChannelListFocus.CHANNELS, channel = null), shownLists, hidden, source.organizer.actions - OF_THE_LIST_ALONE, engineOf = source.organizer.engineOf)
    }
    val titleMenus = rememberFoundTitleMenus(source)
    val writing = rememberGestureWriting(menus, source.organizer, shownLists, hidden, notice)
    val pressMenus = { key: ChannelListKey ->
        reads.onMove()
        notice.hide()
        menus.press(key, now = 0, shown = null) { null }.gesture?.let(writing::make)
    }
    // OK, down on a channel or in its menu: it acts as it is let go, for a long one to open the menu without watching the channel first. On a
    // movie or a series too: let go on the page that opens, it would play the movie or an episode.
    var okDown by remember { mutableStateOf<OkDown?>(null) }
    // The key held down closed the menu: it does nothing more to what was found.
    var isSpent by remember { mutableStateOf(false) }
    // The key that went past the edge: the search is left as it is let go, for what is under it not to go on with the key held down.
    var leaving by remember { mutableStateOf<Key?>(null) }
    val sheetScroll = rememberSheetScroll()
    var asksToClear by remember { mutableStateOf(false) }
    // What was just taken out of the last searches, for it to be told; empty for all of them.
    var gone by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isEmpty) { if (!isEmpty) gone = null }
    // The remote goes to what it finds as it comes, as after the end of the text; the keyboard does not open for it.
    val again = { wanted: String ->
        isTyping = false
        keyboard?.hide()
        text.setTextAndPlaceCursorAtEnd(wanted)
        state = SearchState()
        awaited = wanted
        isOfUse()
    }
    val press = press@{ key: SearchKey, on: Key?, isHeld: Boolean ->
        // Up and Down read the summary of an open sheet on; they move nothing else.
        if (state.sheet != null && (key == SearchKey.UP || key == SearchKey.DOWN)) {
            sheetScroll.by(down = key == SearchKey.DOWN, isHeld = isHeld)
            return@press
        }
        reads.onMove()
        notice.hide()
        menus.backToTheList()
        awaited = null
        gone = null
        val sheet = state.sheet as? FoundLine
        val actions = sheet?.let { reminders.actionsOn(it, source.clock.now(), openedAt) }.orEmpty()
        val step = stepSearch(currentFinds, state, key, actions.size, isHeld)
        state = step.state
        if (state.focus != SearchFocus.TEXT) isTyping = false
        if (sheet == null && state.sheet != null) isOfUse()
        when (val outcome = step.outcome) {
            SearchOutcome.Top -> if (on == null) currentOnTop() else leaving = on
            SearchOutcome.Type -> if (isTyping) keyboard?.show() else isTyping = true
            is SearchOutcome.Watch -> watch(outcome.channel)
            is SearchOutcome.Open -> open(outcome.item)
            is SearchOutcome.Act -> if (sheet != null) when (actions[outcome.button.coerceAtMost(actions.lastIndex)]) {
                SheetAction.WATCH -> currentOnPlay(sheet.channel)
                SheetAction.WATCH_AGAIN -> currentOnReplay(sheet.channel, sheet.programme)
                SheetAction.REMIND, SheetAction.FORGET -> reminders.toggle(sheet.channel, sheet.programme)
                SheetAction.PLAYLISTS, SheetAction.REMOVE_FROM_RECENT, SheetAction.CLOSE -> Unit
            }
            is SearchOutcome.Again -> again(outcome.text)
            SearchOutcome.ClearAll -> asksToClear = true
            null -> Unit
        }
    }
    val submit = {
        keyboard?.hide()
        isOfUse()
        val ended = text.text.toString()
        // Never to what the former text had found, which is still shown.
        if (SearchQuery.of(ended) == place.answered) press(SearchKey.FOUND, null, false)
        awaited = ended.takeIf { state.focusIn(currentFinds) == SearchFocus.TEXT }
    }
    // Not once the text went on: whoever types it would lose the next letters.
    LaunchedEffect(found) { if (awaited?.contentEquals(text.text) == true && !finds.isEmpty) press(SearchKey.FOUND, null, false) }
    // A programme changes tab as it starts or ends: the tab it leaves empty gives way to another one.
    LaunchedEffect(finds) { state = state.settledIn(finds) }
    val openTitleMenu = { item: FoundItem ->
        if (menus.menu == null && state.sheet == null && titleMenus.open(item)) {
            notice.hide()
            // What is under the remote stays so as more is found, or its neighbour once it is gone.
            state = state.reachedOn(currentFinds, item)
        }
    }
    val openRecentMenu = { line: String ->
        if (menus.menu == null && !titleMenus.isOpen) {
            notice.hide()
            gone = null
            // Its neighbour has the remote once it is gone.
            state = state.onRecent(currentFinds, line)
            val remove = TitlesMenuLine(Said(Res.string.search_recent_remove), isHiding = true) {
                source.history.remove(line)
                gone = line
            }
            titleMenus.show(TitlesMenu(Said { line }, listOf(remove), TitlesMenuSide.AT_THE_END))
        }
    }
    val openMenu = {
        if (state.focusIn(currentFinds) == SearchFocus.RECENT) state.recentIn(currentFinds)?.let(openRecentMenu)
        if (state.focusIn(currentFinds) == SearchFocus.PROGRAMMES) state.programmeIn(currentFinds)?.let(openTitleMenu)
        if (menus.menu == null && state.sheet == null && state.focusIn(currentFinds) == SearchFocus.CHANNELS) {
            state.channelIn(currentFinds)?.let {
                notice.hide()
                // What is under the remote stays so, or its neighbour once it is hidden.
                if (menus.openMenuOn(it.channel)) state = state.heldOn(currentFinds, it)
            }
        }
    }
    // The lines say by themselves what OK does.
    val channelKeys = rememberLineKeys(onOk = null, onHeld = { if (hasRemote) openMenu() })
    val sheetKeys = rememberLineKeys(onOk = { if (hasRemote) press(SearchKey.OK, null, false) })
    val menuKeys = rememberLineKeys(
        onOk = { pressMenus(ChannelListKey.OK) }, onStep = { by -> repeat(abs(by)) { pressMenus(if (by < 0) ChannelListKey.UP else ChannelListKey.DOWN) } },
    )
    val detector = rememberGestureDetector { action, keyCode ->
        when (action) {
            RemoteAction.GO_BACK -> if (state.sheet == null && titleMenus.onBack()) Unit else if (menus.menu != null || (menus.offersUndo && state.sheet == null)) pressMenus(ChannelListKey.BACK) else press(SearchKey.BACK, null, false)
            // An OK that went down elsewhere, as at the end of the text, is not for the channel it led to.
            RemoteAction.MENU -> {
                val isFromHere = keyCode != RemoteKeys.DPAD_CENTER || okDown != null
                // Long, it is over: its release is not for the screen.
                okDown = null
                if (isFromHere) openMenu()
            }
            else -> Unit
        }
    }
    RemoteBack(RemoteContext.BROWSE, detector, hasRemote)
    val direction = LocalLayoutDirection.current
    val view = LocalView.current
    val showsKeyboard = LocalShowsKeyboard.current
    val focus = state.focusIn(finds)
    // One of the last searches as well: its menu is not to have done it again.
    val actsAsLetGo = focus == SearchFocus.CHANNELS || focus == SearchFocus.RECENT || focus == SearchFocus.CLEAR || (focus == SearchFocus.PROGRAMMES && state.programmeIn(finds)?.let(finds.opens) == true)
    val isInText = focus == SearchFocus.TEXT
    val onText = remember { FocusRequester() }
    val onResults = remember { FocusRequester() }
    LaunchedEffect(isInText, hasRemote) {
        if (!isInText || !hasRemote) keyboard?.hide()
        // Once back, the keyboard waits to be asked for.
        if (!hasRemote) isTyping = false else (if (isInText) onText else onResults).requestFocus()
    }

    val level by source.renderLevel.collectAsState(RenderLevel.STANDARD)
    // Those of the former level are closed.
    val loader by produceState<LogoLoader?>(null, source, level) { value = source.logos() }
    val logos = remember(lists) { RowReads.Logos() }

    Box(
        modifier
            .fillMaxSize()
            .backgroundAround(inset)
            .testTag(SEARCH_TAG)
            .onPreviewKeyEvent(titleMenus::onKey)
            .remoteKeys(RemoteContext.BROWSE, detector)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp && event.key == leaving) {
                    leaving = null
                    // Let go by the system, as another window comes: no press.
                    if (!event.nativeKeyEvent.isCanceled) currentOnTop()
                    return@onPreviewKeyEvent true
                }
                if (event.type == KeyEventType.KeyUp && event.key == okDown?.key) {
                    val isInMenu = okDown?.isInMenu == true
                    okDown = null
                    when {
                        // Nor for what took the place of the menu meanwhile, its channel being gone.
                        event.nativeKeyEvent.isCanceled || isInMenu != (menus.menu != null) -> Unit
                        isInMenu -> pressMenus(ChannelListKey.OK)
                        actsAsLetGo -> press(SearchKey.OK, null, false)
                    }
                    return@onPreviewKeyEvent true
                }
                // Those that write, or move in the text while the keyboard is there, are for it.
                val key = event.searchKey(direction)?.takeIf {
                    !isInText || state.sheet != null || (it in OF_THE_TEXT && event.key !in ENTER) || (it == SearchKey.LEFT && !showsKeyboard(view))
                }
                val isHeld = event.nativeKeyEvent.repeatCount > 0
                if (key != null && !isHeld) {
                    leaving = null
                    isSpent = false
                }
                when {
                    key == null || (isHeld && (isSpent || key == SearchKey.OK)) -> Unit
                    key == SearchKey.OK && state.sheet == null && (menus.menu != null || actsAsLetGo) -> okDown = OkDown(event.key, isInMenu = menus.menu != null)
                    menus.menu != null -> {
                        // Left goes back, here too, but not the one held down since before.
                        val inMenu = when (key) {
                            SearchKey.UP -> ChannelListKey.UP
                            SearchKey.DOWN -> ChannelListKey.DOWN
                            SearchKey.LEFT -> ChannelListKey.BACK.takeUnless { isHeld }
                            else -> null
                        }
                        inMenu?.let(pressMenus)
                        isSpent = key == SearchKey.LEFT
                    }
                    else -> press(key, event.key, isHeld)
                }
                key != null
            },
    ) {
        Spacer(Modifier.fillMaxSize().focusRequester(onResults).focusable())
        WithBoundedText { scale ->
            band(level)
            TextLine(text, place.placeholder(), isInText && hasRemote, isTyping, onSubmit = submit, Modifier.padding(start = LEFT, top = TEXT_TOP).width(PROGRAMMES_WIDTH).height(TEXT_HEIGHT * scale).focusRequester(onText))
            val top = TEXT_TOP + TEXT_HEIGHT * scale + 12.dp
            val context = remember(reads, logos, loader, now, level, scale, lists.showsNumbers) { GuideContext(reads, logos, loader, now, level, scale, lists.showsNumbers) }
            val message = when {
                found == null || shownRecent.isNotEmpty() || (isEmpty && recent == null) -> null
                // Long enough since, as one that is done again: its answer is on its way.
                found.isTooShort -> if (isEnough) null else stringResource(Res.string.search_too_short)
                // One letter less would not be looked for.
                finds.isEmpty -> stringResource(if ((place.answered?.letters ?: 0) > SearchQuery.SHORTEST) Res.string.search_none_at_all else Res.string.search_none)
                else -> null
            }
            if (message != null) {
                Message(message, Modifier.padding(start = LEFT + 8.dp, top = top).width(PROGRAMMES_WIDTH - 8.dp))
            } else if (finds.recent.isNotEmpty()) {
                RecentColumn(
                    finds, state, context, onAgain = again, onHeld = { if (hasRemote) openRecentMenu(it) }, onClearAll = { asksToClear = true },
                    Modifier.padding(start = LEFT, top = top, bottom = BOTTOM).width(PROGRAMMES_WIDTH),
                )
            } else if (!finds.isEmpty) {
                FoundProgrammesColumn(
                    parts, finds, state, context, reminders,
                    onOpen = {
                        if (finds.opens(it)) {
                            state = state.reachedOn(finds, it)
                            open(it)
                        } else {
                            state = state.openedOn(finds, it)
                            isOfUse()
                        }
                    },
                    onHeldOf = { item -> if (hasRemote && titleMenus.isOn(item)) ({ openTitleMenu(item) }) else null },
                    Modifier.padding(start = LEFT, top = top, bottom = BOTTOM).width(PROGRAMMES_WIDTH),
                )
                CompositionLocalProvider(LocalLineKeys provides channelKeys) {
                    FoundChannelsColumn(
                        finds, state, context, onPlay = watch,
                        Modifier.align(Alignment.TopEnd).padding(top = inset?.let { it.bottom + 12.dp } ?: top, end = 20.dp, bottom = BOTTOM).width(CHANNELS_WIDTH),
                    )
                }
            }
            val helpPlace = Modifier.align(Alignment.BottomStart).padding(start = LEFT, end = 20.dp, bottom = 6.dp)
            if (hasRemote) notice.InHelp(helpPlace) {
                Text(
                    helpWithArrows(menus.menu?.let { if (it.isOfHiding) Res.string.menu_hide_help else Res.string.menu_help } ?: if (titleMenus.isOpen) Res.string.menu_help else helpOn(focus, finds, hasMenu = focus == SearchFocus.PROGRAMMES && titleMenus.isOn(state.programmeIn(finds))), back = stringResource(Res.string.search_help_menu)),
                    helpPlace,
                    color = CadranColors.TextSecondary,
                    style = helpText(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            (state.sheet as? FoundLine)?.let {
                val actions = reminders.actionsOn(it, now.value, openedAt)
                CompositionLocalProvider(LocalLineKeys provides sheetKeys) {
                    GuideSheet(it.channel, it.details, it.programme, actions, state.sheetButton.coerceAtMost(actions.lastIndex), rememberAbout(it, source, language), context, scroll = sheetScroll)
                }
            }
            menus.menu?.let {
                CompositionLocalProvider(LocalLineKeys provides menuKeys) {
                    OrganizeMenuPanel(it, menus.ranked, lists, level, scale, Modifier.align(Alignment.TopEnd).padding(top = top, end = 20.dp + CHANNELS_WIDTH + 12.dp, bottom = BOTTOM).width(MENU_WIDTH))
                }
            }
            titleMenus.Content(level, top = inset?.let { it.bottom + 12.dp } ?: LINES_TOP, noticeBottom = 36.dp)
            writing.Questions()
            if (asksToClear) ConfirmDialog(
                Res.string.search_recent_clear_ask, Res.string.search_recent_clear_ask_message, Res.string.settings_clear_recent_confirm,
                onCancel = { asksToClear = false },
                onConfirm = {
                    asksToClear = false
                    source.history.clear()
                    gone = ""
                },
            )
            if (hasRemote) Announcer(parts, finds, state, reminders, message, now, openedAt, lists.showsNumbers, menus.menu?.let { it.spoken(it.selected, menus.ranked, lists) }, gone)
            notice.Content(onGone = menus::dropUndo, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = 36.dp))
        }
    }
}

/** @param hasMenu there is a menu for the line of the programmes the remote is on. */
private fun helpOn(focus: SearchFocus, finds: SearchFinds<*, *>, hasMenu: Boolean): StringResource = when (focus) {
    SearchFocus.TEXT -> if (finds.recent.isNotEmpty()) Res.string.search_help_text_recent else if (finds.isEmpty) Res.string.search_help_text_alone else Res.string.search_help_text
    SearchFocus.TABS -> Res.string.search_help_tabs
    SearchFocus.PROGRAMMES -> if (finds.channels.isEmpty()) {
        if (hasMenu) Res.string.search_help_titles_alone else Res.string.search_help_programmes_alone
    } else {
        if (hasMenu) Res.string.search_help_titles else Res.string.search_help_programmes
    }
    SearchFocus.CHANNELS -> if (finds.programmes.isEmpty()) Res.string.search_help_channels_alone else Res.string.search_help_channels
    SearchFocus.RECENT -> Res.string.search_help_recent
    SearchFocus.CLEAR -> Res.string.search_help_recent_clear
}

/** The OK that went down on a channel, or in its menu, and is not let go yet. */
private class OkDown(val key: Key, val isInMenu: Boolean)

/** The buttons of the sheet of [line] at [now], which was opened at [openedAt]. */
private fun ScreenReminders.actionsOn(line: FoundLine, now: Instant, openedAt: Instant) =
    SheetAction.of(line.kindAt(now), stateOf(line.channel, line.programme.start) != null, wasToCome = line.programme.start > openedAt)

/**
 * Puts in [place] what its text finds, once it rests; null before the first search. What was found stays until the next search is over, for
 * nothing to blink from one letter to the next. What the profile just hid is not found, though [lists] still show it until they are made again.
 */
@Composable
private fun Finding(place: SearchPlace, lists: ChannelLists, hidden: State<List<HiddenItem>>, source: SearchSource, language: String) {
    val current = rememberUpdatedState(lists)
    LaunchedEffect(place, source.movies, source.series) {
        place.hasMovies = source.movies.isThere()
        place.hasSeries = source.series.isThere()
        // Before there is anything to look for: the names of a large catalogue take a while.
        source.movies.prepare()
        source.series.prepare()
    }
    LaunchedEffect(place, source, language, hidden) {
        snapshotFlow { Triple(SearchQuery.of(place.text.text.toString()), current.value, hidden.value) }.collectLatest { (query, shown, hides) ->
            if (query == null || query.letters < SearchQuery.SHORTEST) {
                place.found = Found(emptyList(), emptyList(), isTooShort = true)
                place.answered = query
                return@collectLatest
            }
            // It is long enough now: nothing is to be said until the answer.
            if (place.found?.isTooShort == true) place.found = null
            delay(RESTS_AFTER)
            val found = coroutineScope {
                val movies = async { source.movies.find(query, MOST_MOVIES) }
                val series = async { source.series.find(query, MOST_MOVIES) }
                val programmes = source.programmes(query, language, MOST_IN_PART)
                withContext(source.searching) {
                    val gone = shown.goneWith(hides)
                    findsIn(shown, programmes, shown.search.find(query, MOST, without = gone), movies.await(), series.await(), gone)
                }
            }
            place.found = found
            place.answered = query
        }
    }
}

/** What is said of [line], once its sheet is open; null until then. */
@Composable
private fun rememberAbout(line: FoundLine, source: SearchSource, language: String): State<ShownProgramme?> =
    produceState<ShownProgramme?>(null, line, source, language) { value = source.programme(line.channel, line.programme.start, language) }

/** What may be typed there. */
private fun SearchPlace.placeholder(): StringResource = when {
    hasMovies && hasSeries -> Res.string.search_placeholder_movies_series
    hasSeries -> Res.string.search_placeholder_series
    hasMovies -> Res.string.search_placeholder_movies
    else -> Res.string.search_placeholder
}

/** The text, under the sign of a search. Its keyboard comes with [isTyping], not with the focus alone. */
@Composable
private fun TextLine(text: TextFieldState, placeholder: StringResource, isFocused: Boolean, isTyping: Boolean, onSubmit: () -> Unit, modifier: Modifier) {
    val label = stringResource(Res.string.search_label)
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(percent = 50)
    val style = cadranText(15.sp).copy(color = CadranColors.Text)
    BasicTextField(
        state = text,
        modifier = modifier.testTag(SEARCH_TEXT_TAG).semantics { stateDescription = label },
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style,
        cursorBrush = SolidColor(accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search, showKeyboardOnFocus = isTyping),
        onKeyboardAction = { onSubmit() },
        decorator = { field ->
            Row(
                Modifier.fillMaxSize().background(CadranColors.Surface, shape).border(1.5.dp, if (isFocused) accent else CadranColors.HairlineStrong, shape).padding(horizontal = 16.dp),
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                SearchSign(if (isFocused) accent else CadranColors.TextSecondary)
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (text.text.isEmpty()) {
                        Text(stringResource(placeholder), Modifier.clearAndSetSemantics {}, color = CadranColors.TextSecondary, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    field()
                }
            }
        },
    )
}

/** Tells what the remote reaches, and on the text how much it finds; before it, that [gone] is not among the last searches any more, empty for all of them. */
@Composable
private fun Announcer(parts: List<FoundPart>, finds: SearchFinds<FoundItem, FoundChannel>, state: SearchState<FoundItem, FoundChannel>, reminders: ScreenReminders, message: String?, now: State<Instant>, openedAt: Instant, showsNumbers: Boolean, inMenu: String?, gone: String?) {
    val told = remember { Told() }
    val sheet = state.sheet as? FoundLine
    val spoken = when {
        inMenu != null -> inMenu
        sheet != null -> "${sheet.spoken(now, showsNumbers)}, ${reminders.actionsOn(sheet, now.value, openedAt).let { it[state.sheetButton.coerceAtMost(it.lastIndex)] }.label()}"
        message != null -> message
        finds.recent.isNotEmpty() -> when (state.focusIn(finds)) {
            SearchFocus.RECENT -> state.recentIn(finds)
            SearchFocus.CLEAR -> stringResource(Res.string.search_recent_clear)
            else -> stringResource(Res.string.search_recent)
        }
        finds.isEmpty -> return
        else -> when (state.focusIn(finds)) {
            SearchFocus.TEXT -> {
                fun read(part: SearchPart) = parts.firstOrNull { it.part == part && !it.isUnread }?.lines?.size
                val movies = read(SearchPart.MOVIES)
                val series = read(SearchPart.SERIES)
                val programmes = parts.sumOf { if (it.part.isOfProgrammes) it.lines.size else 0 }
                when {
                    movies != null && series != null -> stringResource(Res.string.search_found_movies_series, programmes, movies, series, finds.channels.size)
                    series != null -> stringResource(Res.string.search_found_series, programmes, series, finds.channels.size)
                    movies != null -> stringResource(Res.string.search_found_movies, programmes, movies, finds.channels.size)
                    else -> stringResource(Res.string.search_found, programmes, finds.channels.size)
                }
            }
            SearchFocus.TABS -> state.tabIn(finds)?.let { tab ->
                told.reach(parts[tab].part, line = null)
                stringResource(Res.string.search_tab_told, stringResource(parts[tab].part.title), parts[tab].told())
            }
            SearchFocus.PROGRAMMES -> state.programmeIn(finds)?.let { line ->
                val part = when (line) {
                    is FoundLine -> line.partAt(now.value)
                    is FoundMovie, UnreadMovies -> SearchPart.MOVIES
                    is FoundSeries, UnreadSeries -> SearchPart.SERIES
                }
                // The name of the tab says what the line is: it is told with it when the tab was not, and its tag is not told again, but for a reminder.
                listOfNotNull(
                    part?.takeIf { told.reach(it, line) }?.let { stringResource(it.title) },
                    line.spokenItem(now, showsNumbers),
                    if (line is FoundLine && part == SearchPart.TO_COME) spokenKind(ProgrammeKind.TO_COME, reminders.stateOf(line.channel, line.programme.start)) else null,
                ).joinToString(", ")
            }
            SearchFocus.CHANNELS -> state.channelIn(finds)?.details?.shownTitle(showsNumbers, " ")
            SearchFocus.RECENT, SearchFocus.CLEAR -> null
        }
    }
    val before = when {
        // Not while what was asked for is still shown.
        gone == null || gone in finds.recent || (gone.isEmpty() && finds.recent.isNotEmpty()) -> null
        gone.isEmpty() -> stringResource(Res.string.search_recent_cleared)
        else -> stringResource(Res.string.search_recent_removed)
    }
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = listOfNotNull(before, spoken).joinToString(", ") })
}

/** What was last told of the programmes: the tab, the line if it is one, and whether the tab was entered on it. */
private class Told(private var part: SearchPart? = null, private var line: FoundItem? = null, private var isEntered: Boolean = false) {

    /** Whether [part] is entered on [line]: its name is told with it alone, not again at each minute, nor on the lines of the tab it was told on. */
    fun reach(part: SearchPart, line: FoundItem?): Boolean {
        if (this.line != line || this.part != part) {
            isEntered = this.part != part
            this.part = part
            this.line = line
        }
        return isEntered
    }
}

/** Right to left, the channels are on the left of the programmes: each arrow goes to what it points at. */
private fun KeyEvent.searchKey(direction: LayoutDirection): SearchKey? = if (type != KeyEventType.KeyDown) null else when (key) {
    Key.DirectionUp -> SearchKey.UP
    Key.DirectionDown -> SearchKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) SearchKey.LEFT else SearchKey.RIGHT
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) SearchKey.RIGHT else SearchKey.LEFT
    in OK_KEYS -> SearchKey.OK
    else -> null
}

/** The OK of some remotes and of the keyboards; in the text, it ends it. */
private val ENTER = setOf(Key.Enter, Key.NumPadEnter)
private val OF_THE_TEXT = setOf(SearchKey.UP, SearchKey.DOWN, SearchKey.OK)
private val NOTHING = SearchFinds<FoundItem, FoundChannel>(emptyList(), emptyList(), FoundChannel::channel)

/** A place in a group, leaving the channels watched last, what is ticked in the list and what it hides have no sense where a channel was found. */
private val OF_THE_LIST_ALONE = setOf(MenuAction.MOVE, MenuAction.REMOVE_FROM_RECENT, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS)

/** Of the channels: beyond, another letter is quicker than the arrows. */
private const val MOST = 30

/** Of the programmes of each part, on, to see again and to come. */
private const val MOST_IN_PART = 20

/** Of the movies and of the series, which have one tab each for all: the same one often comes in several qualities and languages. */
private const val MOST_MOVIES = 50

/** Longer than between two letters of who knows the keyboard. */
private val RESTS_AFTER = 300.milliseconds

private val LEFT = ScreenBand.WIDTH + ScreenBand.HELP_GAP

/** As high as the list and the picture of what plays. */
private val TEXT_TOP = ListGeometry.TOP
private val TEXT_HEIGHT = 38.dp
private val BOTTOM = 28.dp
private val PROGRAMMES_WIDTH = 416.dp
private val CHANNELS_WIDTH = 320.dp
private val MENU_WIDTH = 320.dp

internal const val SEARCH_TAG = "search"
internal const val SEARCH_TEXT_TAG = "search-text"
