package io.github.zimbrel.qorvel.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.GuideGapsScreen
import io.github.zimbrel.qorvel.ui.GuideGapsSource
import io.github.zimbrel.qorvel.ui.ListOfChannelAsked
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalChannelLogos
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.NoSourceScreen
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.OtherListsOnceShown
import io.github.zimbrel.qorvel.ui.OverItsData
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.SubscriptionNotice
import io.github.zimbrel.qorvel.ui.WhoSettings
import io.github.zimbrel.qorvel.ui.WhoWatchesScreen
import io.github.zimbrel.qorvel.ui.around
import io.github.zimbrel.qorvel.ui.firstLine
import io.github.zimbrel.qorvel.ui.guide.GuidePlaying
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.GuideSource
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.isTooLate
import io.github.zimbrel.qorvel.ui.knownGroups
import io.github.zimbrel.qorvel.ui.lineOf
import io.github.zimbrel.qorvel.ui.listSource
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import io.github.zimbrel.qorvel.ui.live.HeldProgramme
import io.github.zimbrel.qorvel.ui.live.IdleWarning
import io.github.zimbrel.qorvel.ui.live.KeepSettingsOrigin
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.LiveMenu
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.LiveWithProgramme
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.NoChannel
import io.github.zimbrel.qorvel.ui.live.NoChannelSideways
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.TvPlace
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.live.back
import io.github.zimbrel.qorvel.ui.live.isCatalogue
import io.github.zimbrel.qorvel.ui.live.isSideways
import io.github.zimbrel.qorvel.ui.live.liveQualities
import io.github.zimbrel.qorvel.ui.live.lacksSources
import io.github.zimbrel.qorvel.ui.live.liveZap
import io.github.zimbrel.qorvel.ui.live.menuOf
import io.github.zimbrel.qorvel.ui.live.programmesFor
import io.github.zimbrel.qorvel.ui.live.rememberLastCatalogue
import io.github.zimbrel.qorvel.ui.live.shareAnEntry
import io.github.zimbrel.qorvel.ui.live.tvPlace
import io.github.zimbrel.qorvel.ui.movies.HeldMovies
import io.github.zimbrel.qorvel.ui.movies.MoviesScreen
import io.github.zimbrel.qorvel.ui.movies.TitlesTabs
import io.github.zimbrel.qorvel.ui.movies.isMovieWhole
import io.github.zimbrel.qorvel.ui.movies.showsMovies
import io.github.zimbrel.qorvel.ui.playingLogo
import io.github.zimbrel.qorvel.ui.rememberProfileSwitch
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import io.github.zimbrel.qorvel.ui.reminders.DueReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchMovies
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.search.SearchSource
import io.github.zimbrel.qorvel.ui.series.HeldSeries
import io.github.zimbrel.qorvel.ui.series.SeriesScreen
import io.github.zimbrel.qorvel.ui.settings.InputHelp
import io.github.zimbrel.qorvel.ui.settings.InterfaceSettings
import io.github.zimbrel.qorvel.ui.settings.OfferedLanguage
import io.github.zimbrel.qorvel.ui.settings.RenderingSettings
import io.github.zimbrel.qorvel.ui.qualityName
import io.github.zimbrel.qorvel.ui.show
import io.github.zimbrel.qorvel.ui.vault.TwinsNotice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * What the app shows, made again for another profile, with or without its adult channels, under another rating cap, or once it is a child's: a
 * list, the guide or a search may hold what the viewer is not to see any more, and a child has no movies.
 *
 * @param startsOnAppearance whether it opens on the settings the interface was chosen in, rather than on the TV.
 * @param isCovered whether another question is over it: who watches is asked once that one is answered, never under it.
 */
@Composable
internal fun MobileRoot(graph: MobileGraph, smallWindow: SmallWindow, startsOnAppearance: Boolean = false, isCovered: Boolean = false) {
    val viewer by graph.data.viewers.current.collectAsState()
    val nobody by graph.data.viewers.nobody.collectAsState()
    // The place alone is kept: it names nothing.
    val entry = rememberSaveable { mutableStateOf(if (startsOnAppearance) MainEntry.SETTINGS else MainEntry.TV) }
    val origin = rememberSaveable { mutableStateOf<MainEntry?>(null) }
    // For the first screens alone: once left, the settings open as they always do.
    val opensAppearance = remember { mutableStateOf(startsOnAppearance) }
    if (startsOnAppearance) remember(graph) { graph.start.skip() }
    // The small window shows no more than its picture, which goes on: the screens around are made again once the app is back.
    val isSmall by graph.inSmallWindow.collectAsState()
    val now = listOf(viewer?.profile?.id, viewer?.adults, viewer?.profile?.ratingCap, viewer?.profile?.isChild)
    val made = remember { mutableStateOf(now) }
    if (!isSmall) made.value = now
    // What stands in place of the screens has its own steps.
    val steps = remember { BackSteps() }
    BackHandler(enabled = steps.isOpen) { steps.back() }
    val context = LocalContext.current
    val qrReader = remember(context) { qrReaderOf(context) }
    CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides graph.departures, LocalQrReader provides qrReader) {
        OverItsData(graph.data, Modifier.background(LocalUiAppColors.current.background).windowInsetsPadding(WindowInsets.safeDrawing), onRetry = graph.who::ask) {
            val isAsked = graph.who.isAsked.collectAsState().value
            // Without anybody in use, no screen is made even for the time it takes to ask.
            when (if (nobody != null) true else isAsked) {
                // Not the screens, then the question.
                null -> Unit
                true -> Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).windowInsetsPadding(WindowInsets.safeDrawing)) { if (!isCovered) WhoWatchesScreen(graph.data.viewers, graph.who::answered) }
                false -> {
                    key(made.value) { Screens(graph, smallWindow, entry, origin, opensAppearance) }
                    UpdateMessages(graph)
                }
            }
        }
    }
}

/** The menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
private fun Screens(graph: MobileGraph, smallWindow: SmallWindow, place: MutableState<MainEntry>, origin: MutableState<MainEntry?>, opensAppearance: MutableState<Boolean>) {
    var entry by place
    var addsSource by remember { mutableStateOf(false) }
    // Each time they are asked for, the settings open anew on the profiles; 0 once they are to open as they always do.
    var profilesAsked by remember { mutableIntStateOf(0) }
    // The same for what the household has twice.
    var twinsAsked by remember { mutableIntStateOf(0) }
    val steps = remember { BackSteps() }
    val open = { to: MainEntry ->
        val go = { entry = to; addsSource = false; profilesAsked = 0; twinsAsked = 0 }
        // The settings that are there already stay as they are.
        if (to == entry && profilesAsked == 0 && twinsAsked == 0) go() else steps.leave(go)
    }
    val addSource = { graph.data.sourceFlow.edit(); addsSource = true; profilesAsked = 0; twinsAsked = 0; entry = MainEntry.SETTINGS }
    val profiles = rememberProfileSwitch(graph.data.viewers) { steps.leave { addsSource = false; twinsAsked = 0; profilesAsked++; entry = MainEntry.SETTINGS } }
    LaunchedEffect(entry) { if (entry != MainEntry.SETTINGS) opensAppearance.value = false }
    val front by graph.inFront.collectAsState()
    val guide = remember { HeldGuide() }
    val search = remember { HeldSearch() }
    val told = remember { ToldReminders() }
    val movies = remember { HeldMovies() }
    val series = remember { HeldSeries() }
    val movieSource = remember(graph) { graph.data.viewers.current.value?.takeIf(::showsMovies)?.let(graph.data.movieData::shownTo) }
    val seriesSource = remember(graph) { graph.data.viewers.current.value?.let(graph.data.seriesData::shownTo) }
    val entries = if (movieSource == null) WITHOUT_TITLES else MainEntry.entries
    val movie by graph.movie.opened.collectAsState()
    if (movieSource == null && entry.isCatalogue) entry = MainEntry.TV
    val size = rememberWindowSizeClass()
    val isShared = shareAnEntry(size)
    val lastCatalogue = rememberLastCatalogue(graph.data)
    val chosen = { to: MainEntry ->
        graph.start.skip()
        // By the menu, a title found by the search is one as any other.
        movies.settle()
        series.settle()
        open(lastCatalogue.behind(to, entry, isShared))
    }
    val tabs = if (isShared) TitlesTabs(entry) { to -> lastCatalogue.choose(to); open(to) } else null
    graph.start.Open(front, guide, onOpen = { open(it) })
    LaunchedEffect(entry) { graph.start.at(entry) }
    val isStarting = graph.start.isPending()
    OneAtATime(graph, entry)
    // Back closes what is over the entry, then goes to the TV, or from the settings to the movies they were opened from; from the TV it is the live screen's own.
    BackHandler(enabled = entry != MainEntry.TV) {
        val leaves = !steps.back() && when (entry) {
            MainEntry.GUIDE -> guide.back()
            MainEntry.SEARCH -> search.back()
            else -> true
        }
        if (leaves) open(origin.value?.takeIf { entry == MainEntry.SETTINGS } ?: MainEntry.TV)
    }
    val last = if (front) graph.live.last else null
    // Held here, above what the turn of the phone and the fullscreen lay out again.
    val list = remember { HeldChannelList() }
    val session by graph.live.opened.collectAsState()
    KeepSettingsOrigin(origin, entry, plays = session != null)
    val touch = session?.touch?.collectAsState()
    // Composed whether the app is in front or not: called behind that condition, it had all the screens below made again at each return.
    val isMovieWhole = isMovieWhole(movie)
    val isFullscreen = front && (entry == MainEntry.TV && touch?.value?.fullscreen == true || entry.isCatalogue && isMovieWhole)
    // The small window has the picture alone too; what the screen was is kept, and comes back with it.
    val isSmall by graph.inSmallWindow.collectAsState()
    // Read once for all: the picture is there as soon as the TV is gone back to. The list is read again as the adult channels are locked: the
    // picture in the small window does not wait for it.
    val read by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
    val before = remember { mutableStateOf(read) }
    if (!isSmall) before.value = read
    val groups = read ?: before.value
    var isPictureInGuide by remember { mutableStateOf(false) }
    val wantsSmall by graph.wantsSmallWindow.collectAsState()
    // It stays over the other apps: never on an adult channel. The system opens it on what was said before the app is left.
    val mayStayOver by graph.mayStayOver.collectAsState()
    val isOrdinary = mayStayOver != null && mayStayOver == session?.state?.collectAsState()?.value?.channel
    if (entry.isCatalogue) MovieSmallWindow(graph, smallWindow, isWanted = wantsSmall && front)
    else SmallWindowOf(graph.live, smallWindow, isShown = wantsSmall && isOrdinary && front && (entry == MainEntry.TV || isPictureInGuide))
    session?.let { Zaps(graph, it, list) }
    val scope = rememberCoroutineScope()
    val pin = remember(graph) { graph.pin() }
    val source = listSource(graph.data, groups)
    val editing = remember(graph, source) {
        ListEditing(graph.data.hiddenItems(), ListEdits(scope) { graph.data.organize(it.over(source)) }, graph.data::correctionsOf, pin, graph.data.engines::choiceOf, graph.data.sameChannels(), source)
    }
    // What was ticked is of the list before.
    LaunchedEffect(source) { list.endArranging() }
    OnDeparture {
        editing.edits.leave()
        list.endArranging()
    }
    // A phone held sideways shows the picture alone: its menu is in the drawer of the channels.
    val isSideways = front && !isSmall && entry == MainEntry.TV && groups?.any { it.channels.isNotEmpty() } == true && size.isSideways
    // While channels are ticked or moved there, the list has the place of the picture, beside the menu, whatever was asked for upright.
    val isWhole = if (isSideways) !list.isArranging else isFullscreen
    // The list of the channels says by itself that it shows.
    if (entry != MainEntry.TV || isWhole || isSmall) OtherListsOnceShown(graph.data, groups)
    SystemBars(hidden = isWhole)
    // On a small phone the keyboard would leave what is found no room under the menu and the channel that plays: both are back with it closed.
    val isKeyboardShown = keyboardShows()
    val isTyping = entry == MainEntry.SEARCH && isKeyboardShown
    val room = if (isWhole || isSmall) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = chosen,
            entries = entries,
            isFullscreen = isWhole || isSmall || isTyping,
            profiles = profiles,
            // The guide shows what plays itself, with its picture. The channel stopped for the movies is a touch away all the same.
            reduced = last?.takeIf { !isTyping && (entry.isCatalogue && !isFullscreen && !isSmall || graph.live.session != null && entry != MainEntry.GUIDE) }?.let { channel -> { Reduced(graph, channel, onOpen = { graph.start.goesOn(); open(MainEntry.TV) }) } },
        ) {
            CompositionLocalProvider(LocalBackSteps provides steps, LocalChannelLogos provides graph.logos.collectAsState().value) {
                if (isStarting) PreparingScreen() else when (entry) {
                    MainEntry.TV -> TvPage(graph, groups, smallWindow, list, editing, LiveMenu(menuOf(entries, size), chosen), isSideways, onAdd = addSource)
                    MainEntry.GUIDE -> GuidePage(graph, smallWindow, guide, list.state.ranking, onPicture = { isPictureInGuide = it }, onOpen = { open(MainEntry.TV) }, groups, editing.edits, addSource)
                    MainEntry.SEARCH -> SearchPage(
                        graph, search, list, onOpen = { open(MainEntry.TV) },
                        movies = remember(movieSource) { movieSource?.let { SearchMovies(it.finder(), { found -> movies.open(found, onLeft = { open(MainEntry.SEARCH) }); open(MainEntry.MOVIES) }, { open(MainEntry.MOVIES) }, it.lists) } },
                        series = remember(seriesSource) {
                            seriesSource?.let { SearchMovies(it.titles.finder(), { found -> series.open(found, onLeft = { open(MainEntry.SEARCH) }); open(MainEntry.SERIES) }, { open(MainEntry.SERIES) }, it.titles.lists) }
                        },
                    )
                    MainEntry.MOVIES -> movieSource?.let { TitlesPage(graph, smallWindow) { playing -> MoviesScreen(it, movies, playing, addSource, tabs = tabs, editing = editing) } }
                    MainEntry.SERIES -> seriesSource?.let { TitlesPage(graph, smallWindow) { playing -> SeriesScreen(it, series, playing, addSource, tabs = tabs, editing = editing) } }
                    MainEntry.SETTINGS -> key(profilesAsked, twinsAsked) {
                        AppRoot(
                            graph.data, startOnForm = addsSource, startOnAppearance = opensAppearance.value, editing = editing,
                            playback = remember(graph) { PlaybackSettings(graph.data, hasSmallWindow = smallWindow.isOffered, pin, offersTracks = true) }, offersProfiles = true,
                            languages = remember { OfferedLanguage.all() }, export = graph.channelExport, help = InputHelp.TOUCH,
                            rendering = remember(graph, pin) { RenderingSettings.of(graph.data, pin) },
                            interfaces = remember(graph, pin) { InterfaceSettings.of(graph.data, graph.interfaces, pin) },
                            startOnProfiles = profilesAsked > 0, startOnTwins = twinsAsked > 0,
                            who = remember(graph, pin) { WhoSettings(graph.asksWhoWatches, graph::askWhoWatches, pin) },
                            updates = graph.updateSettings, crashes = graph.crashExport,
                        )
                    }
                }
            }
        }
        // No finger reaches inside the small window: what is due is told once the app is back.
        if (front && !isSmall) {
            val isTellingFirst = SubscriptionNotice(graph.data, isStarting || told.isTelling)
            if (!graph.data.subscriptionsHeld.isTelling) Due(graph, told, list, steps, onOpen = { open(MainEntry.TV) })
            val isCovered = isWhole || isStarting || told.isTelling
            TwinsNotice(graph.data, isCovered || isTellingFirst) {
                graph.start.skip()
                steps.leave { addsSource = false; profilesAsked = 0; twinsAsked++; entry = MainEntry.SETTINGS }
            }
        }
        if (front) Idle(graph, told, isSmall)
        if (front) MovieIdle(graph, told, isSmall)
    }
}

/** Read again as the keyboard comes or goes, not at each step of its way. */
@Composable
private fun keyboardShows(): Boolean {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    return remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }.value
}

/**
 * Keeps the next and the previous channels those of the group the channel was launched from, whatever the screen and as the lists are made
 * again; those of before stay until it is read. Nothing of it asks a provider.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun Zaps(graph: MobileGraph, session: LiveSession<Channel>, list: HeldChannelList) {
    LaunchedEffect(graph, session) {
        val zaps = graph.zaps
        fun grouping() = zaps.guideGrouping ?: list.state.ranking
        val read = snapshotFlow { grouping() }.flatMapLatest { own -> graph.data.groupsWithRecent(own).map { own to it } }
        combine(read, snapshotFlow { zaps.launches }, session.state.map { it.channel }.distinctUntilChanged()) { it, _, _ -> it }.collect { (own, groups) ->
            // Launched since from groups that are not read yet, or being read again for another viewer: they come next.
            if (groups != null && own == grouping()) graph.live.regroup(zaps.of(groups, session.state.value.channel))
        }
    }
}

/** Stops what plays once nobody touched the screen for as long as the settings say, over any entry and in the small window too. */
@Composable
private fun Idle(graph: MobileGraph, told: ToldReminders, isSmall: Boolean) {
    val session = graph.live.opened.collectAsState().value ?: return
    val idle = remember(session) { IdleStop(IdleSource(graph.data.idleStop(), graph.touches) { told.isTelling }, session.state, session.playback) }
    LaunchedEffect(idle) { idle.run { graph.leave() } }
    idle.left?.let { IdleWarning(it, idle::touch, isSmall = isSmall) }
}

/** The reminders over any entry, the picture in fullscreen included. */
@Composable
private fun Due(graph: MobileGraph, told: ToldReminders, list: HeldChannelList, steps: BackSteps, onOpen: () -> Unit) {
    val live = graph.live
    val session by live.opened.collectAsState()
    val playing = session?.state?.collectAsState()?.value
    DueReminders(
        LocalViewerLocale.current.language.let { remember(graph, it) { ReminderSource(graph.data, it) } }, told, { graph.data.listOfAll(list.state.ranking) },
        // Paused, nobody watches it.
        live = playing?.takeIf { it.replay == null && !it.paused }?.channel,
        onWatch = { channel, group -> steps.leave { graph.zaps.launchedInList(list.state.open); graph.watch(channel, group); graph.data.opensWithItsSource(channel); onOpen() } },
    )
}

/** How the PIN of the profile in use is asked for: the screens are made again for another one. */
private fun MobileGraph.pin(): PinSource? = data.viewers.current.value?.let { data.viewers.pin(it.profile.id) }

/** The channel that plays, under another screen. The TV names it once it was shown; until then the list does. */
@Composable
private fun Reduced(graph: MobileGraph, channel: Channel, onOpen: () -> Unit) {
    val known = graph.live.nameOf(channel)
    val read by produceState("", channel, known.isEmpty()) {
        if (known.isEmpty()) graph.data.listOfAll(ListGrouping.COUNTRY).collect { value = it?.channels?.get(it.lineOf(channel))?.let { own -> own.name.ifBlank { own.number.toString() } }.orEmpty() }
    }
    ReducedBar(known.ifEmpty { read }, onOpen)
}

/** The guide. [onPicture] is told whether the picture of what plays is on it: the small window may open from there too, with that picture alone. */
@Composable
private fun GuidePage(graph: MobileGraph, smallWindow: SmallWindow, held: HeldGuide, grouping: ListGrouping, onPicture: (Boolean) -> Unit, onOpen: () -> Unit, groups: List<LiveGroup>?, edits: ListEdits, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    if (lacksSources(graph.data, groups)) return NoSourceScreen(onAdd)
    val live = graph.live
    val session by live.opened.collectAsState()
    val language = LocalViewerLocale.current.language
    val source = remember(graph, language) { GuideSource(graph.data, language) }
    val isSmall by graph.inSmallWindow.collectAsState()
    val playing = remember(session) {
        session?.let {
            GuidePlaying(it, { modifier ->
                VideoSurface(live, modifier, smallWindow::pictureAt)
                DisposableEffect(Unit) {
                    onPicture(true)
                    onDispose { onPicture(false) }
                }
            }, onOpen)
        }
    }
    GuideScreen(
        source, held, grouping, playing,
        onWatch = { channel, group -> graph.zaps.launchedInGuide(grouping, group.key); graph.watch(channel, group.channels) },
        onReplay = { channel, replay, group -> graph.zaps.launchedInGuide(grouping, group.key); graph.watch(channel, replay, group.channels) },
        gaps = { onClose -> GuideGapsScreen(remember { GuideGapsSource(graph.data) }, onClose, pin = remember { graph.pin() }) },
        pictureAlone = isSmall, edits = edits,
    )
}

@Composable
private fun SearchPage(graph: MobileGraph, held: HeldSearch, list: HeldChannelList, onOpen: () -> Unit, movies: SearchMovies?, series: SearchMovies?) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val language = LocalViewerLocale.current.language
    val source = remember(graph, language) { SearchSource(graph.data, language) }
    SearchScreen(
        source, held,
        onWatch = { channel, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, group); onOpen() },
        onReplay = { channel, replay, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, replay, group); onOpen() },
        movies = movies, series = series,
    )
}

@Composable
private fun TvPage(graph: MobileGraph, groups: List<LiveGroup>?, smallWindow: SmallWindow, list: HeldChannelList, editing: ListEditing, menu: LiveMenu, isSideways: Boolean, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    val hasSources by produceState(false, graph) { graph.data.sourceManager.kept.collect { value = it?.sources?.isNotEmpty() == true } }
    val hidesAdults by remember(graph) { graph.data.hidesAdults() }.collectAsState(false)
    val hidden by remember(graph) { graph.data.hiddenItems() }.collectAsState(emptyList())
    if (!front) return
    when (tvPlace(groups, hasSources, hidden.isNotEmpty(), hidesAdults, isPlaying = graph.live.session != null)) {
        TvPlace.PREPARING -> PreparingScreen()
        TvPlace.NO_SOURCE -> NoSourceScreen(onAdd)
        TvPlace.ALL_HIDDEN -> {
            BackHandler(enabled = list.showsHidden || list.isArranging) { list.putAway() }
            ChannelListScreen(LocalViewerLocale.current.language.let { remember(graph, it) { ChannelListSource(graph.data, it) } }, null, {}, { _, _ -> }, editing, held = list)
        }
        TvPlace.ADULTS_ALONE -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            OtherListsOnceShown(graph.data, groups)
            NoChannel()
        }
        TvPlace.CHANNELS -> Live(graph, smallWindow, groups.orEmpty(), list, editing, menu, isSideways)
    }
}

@Composable
private fun Live(graph: MobileGraph, smallWindow: SmallWindow, groups: List<LiveGroup>, held: HeldChannelList, editing: ListEditing, menu: LiveMenu, isSideways: Boolean) {
    val live = graph.live
    // What plays may be of another source than the list.
    val known = knownGroups(graph.data, groups)
    val names = remember(known) { known.groups.flatMap { it.channels }.flatMap { line -> (line.qualities + line.channel).map { it to line.name } }.toMap() }
    val isSmall by graph.inSmallWindow.collectAsState()
    if (!isSmall) live.names = names
    // None once everything was hidden while a channel plays: it plays on, and the list leads to what is hidden.
    // After the app was closed, or for another profile: the last channel it watched that its list still has.
    val isNew = live.last == null && live.session == null
    val viewer by graph.data.viewers.current.collectAsState()
    var watched by remember(isNew, viewer?.profile?.id) { mutableStateOf<List<Channel>?>(null) }
    LaunchedEffect(isNew, viewer?.profile?.id) { if (isNew) watched = graph.data.lastWatched() }
    val before = if (isNew) watched ?: return PreparingScreen() else emptyList()
    val first = if (isNew) firstLine(graph.data, known, groups, before) ?: return PreparingScreen() else null
    val start = live.last ?: first?.channel
    val own = known.groups.firstOrNull { g -> g.channels.any { it.has(start) } } ?: groups.firstOrNull { it.channels.isNotEmpty() }
    val channels = remember(own, start) { own?.around(start).orEmpty() }
    // Made anew where the app went behind and came back between two drawings of this screen, which then never went; never made behind.
    val front by graph.inFront.collectAsState()
    val opened by live.opened.collectAsState()
    // Whether it may come back is not known while its list is still to come.
    val awaited = live.last?.takeIf { opened == null && known.awaits(it) }
    awaited?.let { ListOfChannelAsked(graph.data, it, groups) }
    if (awaited != null && !isTooLate(awaited)) return PreparingScreen()
    // Nor under a message of the update, which was there first.
    val isHeld = graph.updates?.isShown?.collectAsState()?.value == true
    // Opened on the list, nor before a channel of it is asked for.
    val isQuiet by graph.start.isQuiet.collectAsState()
    // Hidden since it played, by a parent maybe: it plays on until it is left, and does not come back.
    val isHidden = opened == null && live.last?.let(known.groups::show) == false
    LaunchedEffect(isHidden) { if (isHidden) graph.start.leavesHidden() }
    val session = remember(live, channels.firstOrNull(), opened == null, front, isHeld, isQuiet, isHidden) {
        live.session ?: (start ?: channels.firstOrNull())?.takeIf { graph.inFront.value && !isHeld && !isQuiet && !isHidden }?.let { live.open(it, channels) }
    }
    val language = LocalViewerLocale.current.language
    val source = remember(graph, language) { ChannelListSource(graph.data, language) }
    val launched = { graph.zaps.launchedInList(held.state.open) }
    if (session == null) {
        // Nothing to watch, not even a channel to begin with: sideways, the list is there at once rather than an empty picture.
        if (isSideways || isQuiet) {
            BackHandler(enabled = held.showsHidden || held.isArranging || held.state.programmesOf != null) { if (!held.putAway()) held.state = held.state.programmesFor(null) }
            LaunchedEffect(graph, isSmall) { if (isQuiet && !isSmall) graph.data.whileProgrammesShown() }
            val list: @Composable (Modifier) -> Unit = { modifier ->
                ChannelListScreen(
                    source, null, { launched(); graph.watch(it, listOf(it)) }, { channel, replay -> launched(); graph.watch(channel, replay, listOf(channel)) },
                    editing, modifier, held, rankingsOnOneLine = isSideways,
                )
            }
            if (isSideways) NoChannelSideways(menu, hasChannels = isQuiet, list = list) else list(Modifier)
        }
        return
    }
    val programme = remember(session) { HeldProgramme() }
    BackHandler { if (!programme.putAway() && session.back(held, isSideways)) graph.leave() }
    // Gone with this screen, with the app behind another or in the small window: no provider is asked for a programme nobody looks at.
    LaunchedEffect(graph, isSmall) { if (!isSmall) graph.data.whileProgrammesShown() }
    val state by session.state.collectAsState()
    val sources by remember(graph) { graph.data.sourceNames() }.collectAsState(emptyMap())
    val onZap = liveZap(session, graph::playsNow)
    LiveWithProgramme(graph.data, known.groups, session, programme, isReachable = !isSmall) { about ->
        LiveScreen(
            session, channels, { live.nameOf(it) }, { modifier -> VideoSurface(live, modifier, smallWindow::pictureAt) },
            logo = { playingLogo(it, live.nameOf(it)) },
            about = about,
            pictureAlone = isSmall,
            pin = editing.pin,
            menu = menu,
            onZap = onZap,
            listAlone = held.isArranging,
            source = { known.groups.qualityName(state.channel, it) ?: sources[it.sourceId] },
            qualities = liveQualities(graph.data, known.groups, state.channel, sources),
            list = { modifier ->
                ChannelListScreen(source, state.channel, { launched(); graph.playsNow(); session.tune(it) }, { channel, replay -> launched(); session.tuneReplay(channel, replay) }, editing, modifier, held, rankingsOnOneLine = isSideways)
            },
        )
    }
}
