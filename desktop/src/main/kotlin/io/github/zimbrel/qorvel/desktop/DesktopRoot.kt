package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.desktop.picture.ComposePicture
import io.github.zimbrel.qorvel.desktop.picture.PictureView
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.desktop_key_warning
import io.github.zimbrel.qorvel.resources.live_muted
import io.github.zimbrel.qorvel.resources.settings_export_folder
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.organize.over
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.GuideGapsScreen
import io.github.zimbrel.qorvel.ui.GuideGapsSource
import io.github.zimbrel.qorvel.ui.ListOfChannelAsked
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalChannelLogos
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.LocalMissingPlayer
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.NoSourceScreen
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.OtherListsOnceShown
import io.github.zimbrel.qorvel.ui.OverItsData
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.SubscriptionNotice
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.UiFormats
import io.github.zimbrel.qorvel.ui.ViewerLanguage
import io.github.zimbrel.qorvel.ui.WhoSettings
import io.github.zimbrel.qorvel.ui.WhoWatchesScreen
import io.github.zimbrel.qorvel.ui.firstLine
import io.github.zimbrel.qorvel.ui.guide.GuidePlaying
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.GuideSource
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.isTooLate
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.Shortcut
import io.github.zimbrel.qorvel.ui.knownGroups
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
import io.github.zimbrel.qorvel.ui.live.Touch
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
import io.github.zimbrel.qorvel.ui.live.takesReplayKey
import io.github.zimbrel.qorvel.ui.live.tvPlace
import io.github.zimbrel.qorvel.ui.movies.HeldMovies
import io.github.zimbrel.qorvel.ui.movies.LocalMoviePosters
import io.github.zimbrel.qorvel.ui.movies.MoviesScreen
import io.github.zimbrel.qorvel.ui.movies.TitlesTabs
import io.github.zimbrel.qorvel.ui.movies.isMovieWhole
import io.github.zimbrel.qorvel.ui.movies.showsMovies
import io.github.zimbrel.qorvel.ui.playingLogo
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
import io.github.zimbrel.qorvel.ui.settings.OfferedLanguage
import io.github.zimbrel.qorvel.ui.qualityName
import io.github.zimbrel.qorvel.ui.settings.RenderingSettings
import io.github.zimbrel.qorvel.ui.show
import io.github.zimbrel.qorvel.ui.vault.TwinsNotice
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** How long a channel or a movie that opens again is waited for before the window leaves the fullscreen. */
private val REOPENED_WITHIN = 1.seconds

/** The keys that lead to a screen. */
private val SOMEWHERE = setOf(Shortcut.HELP, Shortcut.GUIDE, Shortcut.SEARCH, Shortcut.LIST)

/** What the key for Back closes: the last thing opened on the screen, first. On the thread of the windows. */
class DesktopBack {
    private val steps = mutableListOf<() -> Unit>()

    /** False when nothing is left to go back from. */
    fun back(): Boolean {
        steps.lastOrNull()?.invoke() ?: return false
        return true
    }

    /** While [isOpen], Back does [action], before whatever asked for it earlier. */
    @Composable
    internal fun On(isOpen: Boolean = true, action: () -> Unit) {
        val latest by rememberUpdatedState(action)
        if (isOpen) DisposableEffect(Unit) {
            val step = { latest() }
            steps += step
            onDispose { steps -= step }
        }
    }
}

/**
 * All the window shows, in the colours and the language of the profile in use, and made again for another profile, with or without its adult
 * channels, under another rating cap, or once it is a child's: a list, the guide or a search may hold what the viewer is not to see any more, and a child has no movies.
 *
 * @param onFullscreen whether the picture is to have the whole screen.
 */
@Composable
internal fun DesktopRoot(session: DesktopSession, back: DesktopBack, onFullscreen: (Boolean) -> Unit = {}) {
    val viewer = session.data.viewers.current.collectAsState().value
    val nobody = session.data.viewers.nobody.collectAsState().value
    val profile = viewer?.profile
    // The place alone is kept: it names nothing.
    val entry = remember { mutableStateOf(MainEntry.TV) }
    val origin = remember { mutableStateOf<MainEntry?>(null) }
    val steps = remember { BackSteps() }
    val keys = remember { KeyActions().apply { on = { if (it == Shortcut.BACK) back.back() } } }
    back.On(steps.isOpen) { steps.back() }
    UiAppTheme(ChosenColors.of(profile?.accent, profile?.background)) {
        ViewerLanguage(profile?.uiLanguage, listOf(session.deviceLocale)) { locale ->
            CompositionLocalProvider(
                LocalUiFormats provides remember(locale) { UiFormats(locale) },
                LocalBackSteps provides steps, LocalDepartures provides session.playing.departures,
            ) {
                Keys(keys, Modifier.background(LocalUiAppColors.current.background).toldTouches(session.playing)) {
                    val accent = LocalUiAppColors.current.accent
                    val aim = LocalKeyAim.current
                    CompositionLocalProvider(LocalIndication provides remember(accent, aim) { FocusMark(accent, aim) }) {
                        OverItsData(session.data, onRetry = session.who::ask) {
                            val isAsked = session.who.isAsked.collectAsState().value
                            when (if (nobody != null) true else isAsked) {
                                // Not the screens, then the question.
                                null -> Unit
                                true -> WhoWatchesScreen(session.data.viewers, session.who::answered)
                                false -> key(profile?.id, viewer?.adults, profile?.ratingCap, profile?.isChild) { Screens(session, back, entry, origin, keys, onFullscreen) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A mouse that moves over the window is somebody who is there. */
private fun Modifier.toldTouches(playing: DesktopPlaying) = pointerInput(playing) {
    awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); playing.touches.touch() } }
}

/** The menu, and in it the live TV, the guide, the movies, the series, the search and the settings. */
@Composable
private fun Screens(session: DesktopSession, back: DesktopBack, place: MutableState<MainEntry>, origin: MutableState<MainEntry?>, keys: KeyActions, onFullscreen: (Boolean) -> Unit) {
    val data = session.data
    val playing = session.playing
    var entry by place
    var addsSource by remember { mutableStateOf(false) }
    // Each time they are asked for, the settings open on the page of the keys; 0 once another place is.
    var keysAsked by remember { mutableIntStateOf(0) }
    // The same for what the household has twice.
    var twinsAsked by remember { mutableIntStateOf(0) }
    val steps = remember { BackSteps() }
    val open = { to: MainEntry ->
        val go = { entry = to; addsSource = false; keysAsked = 0; twinsAsked = 0 }
        // The settings that are there already stay as they are.
        if (to == entry && keysAsked == 0 && twinsAsked == 0) go() else steps.leave(go)
    }
    val addSource = { data.sourceFlow.edit(); addsSource = true; twinsAsked = 0; entry = MainEntry.SETTINGS }
    val front by session.inFront.collectAsState()
    val guide = remember { HeldGuide() }
    val search = remember { HeldSearch() }
    val told = remember { ToldReminders() }
    val movies = remember { HeldMovies() }
    val series = remember { HeldSeries() }
    val movieSource = remember(data) { data.viewers.current.value?.takeIf(::showsMovies)?.let(data.movieData::shownTo) }
    val seriesSource = remember(data) { data.viewers.current.value?.let(data.seriesData::shownTo) }
    val entries = if (movieSource == null) WITHOUT_TITLES else MainEntry.entries
    val movie by playing.movie.opened.collectAsState()
    if (movieSource == null && entry.isCatalogue) entry = MainEntry.TV
    val size = rememberWindowSizeClass()
    val isShared = shareAnEntry(size)
    val lastCatalogue = rememberLastCatalogue(data)
    val chosen = { to: MainEntry ->
        playing.opensOn.skip()
        // By the menu, a title found by the search is one as any other.
        movies.settle()
        series.settle()
        open(lastCatalogue.behind(to, entry, isShared))
    }
    val tabs = if (isShared) TitlesTabs(entry) { to -> lastCatalogue.choose(to); open(to) } else null
    playing.opensOn.Open(front, guide, onOpen = { open(it) })
    LaunchedEffect(entry) { playing.opensOn.at(entry) }
    val isStarting = playing.opensOn.isPending()
    OneAtATime(playing, entry)
    // Back closes what is over the entry, then goes to the TV, or from the settings to the movies they were opened from; from the TV it is the live screen's own.
    back.On(entry != MainEntry.TV) {
        val leaves = !steps.back() && when (entry) {
            MainEntry.GUIDE -> guide.back()
            MainEntry.SEARCH -> search.back()
            else -> true
        }
        if (leaves) open(origin.value?.takeIf { entry == MainEntry.SETTINGS } ?: MainEntry.TV)
    }
    // Held here, above what the size of the window and the fullscreen lay out again.
    val list = remember { HeldChannelList() }
    val aim = LocalKeyAim.current
    val opened by playing.live.opened.collectAsState()
    KeepSettingsOrigin(origin, entry, plays = opened != null)
    val touch = opened?.touch?.collectAsState()
    // Read once for all: the picture is there as soon as the TV is gone back to.
    val groups by remember(data) { data.liveGroups() }.collectAsState(null)
    opened?.let { Zaps(session, it, list) }
    val scope = rememberCoroutineScope()
    val pin = remember(data) { session.pin() }
    val source = listSource(data, groups)
    val editing = remember(data, source) { ListEditing(data.hiddenItems(), ListEdits(scope) { data.organize(it.over(source)) }, data::correctionsOf, pin, same = data.sameChannels(), source = source) }
    // What was ticked is of the list before.
    LaunchedEffect(source) { list.endArranging() }
    OnDeparture {
        editing.edits.leave()
        list.endArranging()
    }
    val isSideways = entry == MainEntry.TV && groups?.any { it.channels.isNotEmpty() } == true && size.isSideways
    val wantsMovieAlone = movie?.fullscreen?.collectAsState()?.value == true
    val isAlone = if (entry.isCatalogue) wantsMovieAlone else entry == MainEntry.TV && touch?.value?.fullscreen == true
    // As of this picture of the window: what opens again may be there before what follows runs, which then knows nothing of its fullscreen yet.
    val opensAgain = opened == null && entry == MainEntry.TV || entry.isCatalogue && movie == null && playing.movie.isLeft
    // While the window is minimised, or what it showed opens again, it stays as it is.
    LaunchedEffect(isAlone, front, opened == null, movie == null) {
        if (!front) return@LaunchedEffect
        if (opensAgain) delay(REOPENED_WITHIN)
        onFullscreen(isAlone)
        // The list came back without what the keys were on.
        if (!isAlone && entry == MainEntry.TV && aim.isOn) list.aimAtPlaying()
    }
    DisposableEffect(keys) {
        keys.place = { place.value }
        // Arranged or ticked, the list is not one to go through.
        keys.takesNumbers = { place.value == MainEntry.GUIDE || place.value == MainEntry.TV && !list.isArranging }
        keys.replay = { key, isHeld, isFree ->
            val live = playing.live.session?.takeIf { place.value == MainEntry.TV && !list.isArranging }
            live != null && (isFree || live.touch.value.fullscreen) && live.takesReplayKey(key, isHeld)
        }
        keys.enter = {
            when (place.value) {
                MainEntry.TV -> playing.live.session?.touch?.value?.fullscreen == false && true.also { list.aimAtPlaying() }
                MainEntry.GUIDE -> true.also { guide.aimAtPlaying() }
                else -> false
            }
        }
        keys.on = { shortcut ->
            // As the menu: the viewer goes there, whatever the app was about to open on.
            if (shortcut in SOMEWHERE) playing.opensOn.skip()
            when (shortcut) {
                Shortcut.BACK -> back.back()
                Shortcut.PAUSE -> playing.movie.session?.toggle() ?: playing.live.session?.togglePause()
                Shortcut.NEXT, Shortcut.PREVIOUS -> playing.live.session?.let { playing.playsNow(); it.zap(forward = shortcut == Shortcut.NEXT) }
                Shortcut.NOW -> guide.goToNow()
                Shortcut.MUTE -> playing.toggleSound()
                Shortcut.HELP -> steps.leave { val times = keysAsked; open(MainEntry.SETTINGS); keysAsked = times + 1 }
                Shortcut.GUIDE -> open(MainEntry.GUIDE)
                Shortcut.SEARCH -> open(MainEntry.SEARCH)
                Shortcut.LIST -> steps.leave {
                    playing.live.session?.touched(Touch.LEAVE_FULLSCREEN)
                    open(MainEntry.TV)
                    aim.isOn = true
                    list.aimAtPlaying()
                }
                Shortcut.FULLSCREEN -> playing.movie.session?.let { it.showWhole(!it.fullscreen.value) } ?: playing.live.session?.let { live ->
                    playing.opensOn.skip()
                    steps.leave {
                        if (place.value == MainEntry.TV) live.toggleFullscreen() else live.touched(Touch.ENTER_FULLSCREEN)
                        open(MainEntry.TV)
                    }
                }
            }
        }
        onDispose { keys.replay = { _, _, _ -> false }; keys.enter = { false }; keys.takesNumbers = { false }; keys.numbers.drop() }
    }
    val isWhole = when {
        isSideways -> !list.isArranging
        entry.isCatalogue -> isMovieWhole(movie)
        else -> isAlone
    }
    // The list of the channels says by itself that it shows.
    if (entry != MainEntry.TV || isWhole) OtherListsOnceShown(data, groups)
    MainFrame(
        selected = entry,
        onSelect = chosen,
        entries = entries,
        isFullscreen = front && isWhole,
        // The guide shows what plays itself, with its picture. The channel stopped for the movies is a click away all the same.
        reduced = playing.live.last?.takeIf { front && (entry.isCatalogue && !isWhole || opened != null && entry != MainEntry.GUIDE) }?.let { channel -> { Reduced(session, channel, onOpen = { playing.opensOn.goesOn(); open(MainEntry.TV) }) } },
    ) {
        CompositionLocalProvider(
            LocalBackSteps provides steps, LocalMissingPlayer provides remember(opened, movie) { playing.missingPlayer },
            LocalChannelLogos provides session.logos.collectAsState().value, LocalMoviePosters provides session.posters.collectAsState().value,
        ) {
            Column {
                KeyWarning(session, isInSettings = entry == MainEntry.SETTINGS, plays = opened != null || movie != null)
                if (!front) return@Column
                if (isStarting) PreparingScreen() else when (entry) {
                    MainEntry.TV -> TvPage(session, back, groups, list, editing, LiveMenu(menuOf(entries, size), chosen), isSideways, addSource)
                    MainEntry.GUIDE -> GuidePage(session, guide, list.state.ranking, onOpen = { open(MainEntry.TV) }, groups, editing.edits, addSource)
                    MainEntry.SEARCH -> SearchPage(
                        session, search, list, onOpen = { open(MainEntry.TV) },
                        movies = remember(movieSource) { movieSource?.let { SearchMovies(it.finder(), { found -> movies.open(found, onLeft = { open(MainEntry.SEARCH) }); open(MainEntry.MOVIES) }, { open(MainEntry.MOVIES) }, it.lists) } },
                        series = remember(seriesSource) {
                            seriesSource?.let { SearchMovies(it.titles.finder(), { found -> series.open(found, onLeft = { open(MainEntry.SEARCH) }); open(MainEntry.SERIES) }, { open(MainEntry.SERIES) }, it.titles.lists) }
                        },
                    )
                    MainEntry.SETTINGS -> key(keysAsked, twinsAsked) {
                        val folderAsked = stringResource(Res.string.settings_export_folder)
                        AppRoot(
                            data, startOnForm = addsSource, editing = editing,
                            playback = remember(data) { PlaybackSettings(data, hasSmallWindow = false, pin, offersTracks = true) }, offersProfiles = true,
                            who = remember(session, pin) { WhoSettings(session.asksWhoWatches, session::askWhoWatches, pin) },
                            languages = remember { OfferedLanguage.all() }, export = remember(session, folderAsked) { session.channelExport(folderAsked) }, crashes = remember(session, folderAsked) { session.crashExport(folderAsked) },
                            rendering = remember(data, pin) { RenderingSettings.of(data, pin, isMeasured = false) }, help = InputHelp.KEYS, startOnHelp = keysAsked > 0, startOnTwins = twinsAsked > 0,
                        )
                    }
                    MainEntry.MOVIES -> movieSource?.let { TitlesPage(playing) { shown -> MoviesScreen(it, movies, shown, addSource, tabs = tabs, editing = editing) } }
                    MainEntry.SERIES -> seriesSource?.let { TitlesPage(playing) { shown -> SeriesScreen(it, series, shown, addSource, tabs = tabs, editing = editing) } }
                }
            }
        }
    }
    if (front) {
        NumberTyped(keys.numbers) { if (place.value == MainEntry.GUIDE) guide.numbers(session, list.state.ranking, aim) else numbers(session, list) }
        val isTellingFirst = SubscriptionNotice(data, isStarting || told.isTelling)
        if (!data.subscriptionsHeld.isTelling) Due(session, told, list, steps, onOpen = { open(MainEntry.TV) })
        val isCovered = isWhole || isStarting || told.isTelling
        TwinsNotice(data, isCovered || isTellingFirst) {
            playing.opensOn.skip()
            steps.leave { addsSource = false; keysAsked = 0; twinsAsked++; entry = MainEntry.SETTINGS }
        }
        Idle(session, told)
        MovieIdle(session, told)
    }
}

/** On the TV, a number plays its channel, once, in the group it is found in; the channel that plays comes first where several have it. */
private fun numbers(session: DesktopSession, list: HeldChannelList): NumberedPlace {
    val playing = session.playing
    val zaps = playing.zaps
    val ofGuide = zaps.guideGrouping
    return NumberedPlace(
        session.data.listWithRecent(ofGuide ?: list.state.ranking),
        { shown, number -> ChannelNumbers.find(number, shown.groups, shown.channels, playing.live.session?.state?.value?.channel ?: playing.live.last, zaps.group) },
        { shown, found ->
            if (ofGuide == null) zaps.launchedInList(found.group) else zaps.launchedInGuide(ofGuide, found.group)
            playing.watch(found.channel, found.variant, shown.groups.first { it.key == found.group }.channels)
        },
    )
}

/** In the guide, the keys alone go to its channel, which stands for the one that plays: nothing is played. */
private fun HeldGuide.numbers(session: DesktopSession, grouping: ListGrouping, aims: KeyAim) = NumberedPlace(
    session.data.listWithRecent(grouping),
    { shown, number -> ChannelNumbers.find(number, shown.groups, shown.channels, channelAimed ?: session.playing.live.session?.state?.value?.channel, groupShown) },
    { _, found ->
        aims.isOn = true
        aimAt(found.channel, found.group, session.data.clock.now())
    },
)

/** Where the key is, when that is a file: said at the first launch until a channel plays, then in the settings alone. */
@Composable
private fun KeyWarning(session: DesktopSession, isInSettings: Boolean, plays: Boolean) {
    val place by session.key.place.collectAsState()
    if (place != KeyPlace.FILE) return
    val isFirst = session.keyNotice.due && !plays
    if (!isInSettings && !isFirst) return
    BasicText(
        stringResource(Res.string.desktop_key_warning),
        style = TextStyle(color = CadranColors.TextSecondary, fontSize = 12.sp, fontFamily = LocalUiAppFont.current),
        modifier = Modifier.fillMaxWidth().background(CadranColors.Surface).padding(horizontal = 16.dp, vertical = 6.dp),
    )
    if (session.keyNotice.due) LaunchedEffect(Unit) { withContext(Dispatchers.IO) { session.keyNotice.shown() } }
}

/** Keeps the next and the previous channels those of the group the channel was launched from, as the lists are made again. */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun Zaps(session: DesktopSession, live: LiveSession<Channel>, list: HeldChannelList) {
    LaunchedEffect(session, live) {
        val zaps = session.playing.zaps
        fun grouping() = zaps.guideGrouping ?: list.state.ranking
        val read = snapshotFlow { grouping() }.flatMapLatest { own -> session.data.groupsWithRecent(own).map { own to it } }
        combine(read, snapshotFlow { zaps.launches }, live.state.map { it.channel }.distinctUntilChanged()) { it, _, _ -> it }.collect { (own, groups) ->
            // Launched since from groups that are not read yet: they come next.
            if (groups != null && own == grouping()) session.playing.live.regroup(zaps.of(groups, live.state.value.channel))
        }
    }
}

/** Stops what plays once nobody touched the window for as long as the settings say, over any entry. */
@Composable
private fun Idle(session: DesktopSession, told: ToldReminders) {
    val live = session.playing.live.opened.collectAsState().value ?: return
    val idle = remember(live) { IdleStop(IdleSource(session.data.idleStop(), session.playing.touches) { told.isTelling }, live.state, live.playback) }
    LaunchedEffect(idle) { idle.run { session.playing.leave() } }
    idle.left?.let { IdleWarning(it, idle::touch) }
}

/** The reminders over any entry, the picture in fullscreen included. */
@Composable
private fun Due(session: DesktopSession, told: ToldReminders, list: HeldChannelList, steps: BackSteps, onOpen: () -> Unit) {
    val live by session.playing.live.opened.collectAsState()
    val state = live?.state?.collectAsState()?.value
    val language = LocalViewerLocale.current.language
    DueReminders(
        remember(session, language) { ReminderSource(session.data, language) }, told, { session.data.listOfAll(list.state.ranking) },
        // Paused, nobody watches it.
        live = state?.takeIf { it.replay == null && !it.paused }?.channel,
        onWatch = { channel, group -> steps.leave { session.playing.zaps.launchedInList(list.state.open); session.playing.watch(channel, group); session.data.opensWithItsSource(channel); onOpen() } },
    )
}

/** How the PIN of the profile in use is asked for: the screens are made again for another one. */
private fun DesktopSession.pin(): PinSource? = data.viewers.current.value?.let { data.viewers.pin(it.profile.id) }

/** The channel that plays, under another screen. */
@Composable
private fun Reduced(session: DesktopSession, channel: Channel, onOpen: () -> Unit) {
    val known = session.playing.live.nameOf(channel)
    val read by produceState("", channel, known.isEmpty()) {
        if (known.isEmpty()) session.data.listOfAll(ListGrouping.COUNTRY).collect { value = it?.channels?.get(channel)?.let { own -> own.name.ifBlank { own.number.toString() } }.orEmpty() }
    }
    val isMuted by session.playing.isMuted.collectAsState()
    val plays = session.playing.live.opened.collectAsState().value != null
    // What is heard under the other screens has no picture to say it over.
    ReducedBar(listOfNotNull(known.ifEmpty { read }, if (isMuted && plays) soundOffText() else null).joinToString(" · "), onOpen)
}

/** The picture of what plays, black before the first one and where a programme is not to be seen: the last picture may be one of it. */
@Composable
private fun DesktopVideo(playing: DesktopPlaying, modifier: Modifier) {
    val playback = playing.live.opened.collectAsState().value?.playback?.collectAsState()?.value
    Picture(playing.live::bind, playing.live::unbind, modifier, playing.isMuted, isShown = playback !is LivePlayback.Blocked)
}

/** A picture, black before the first one: given by [bind] to what draws on it, and taken back by [unbind] as it goes. Over it, whether the sound [isMuted]. */
@Composable
internal fun Picture(bind: (owner: Any, PictureOutput) -> Unit, unbind: (owner: Any) -> Unit, modifier: Modifier, isMuted: StateFlow<Boolean>, isShown: Boolean = true) {
    val picture = remember { ComposePicture() }
    DisposableEffect(Unit) {
        bind(picture, picture)
        onDispose {
            unbind(picture)
            picture.close()
        }
    }
    Box(modifier.background(Color.Black)) {
        if (isShown) PictureView(picture, Modifier.fillMaxSize())
        if (isMuted.collectAsState().value) SoundOff(Modifier.align(Alignment.TopEnd))
    }
}

/** Why nothing is heard, for as long as it is so, with the key that gives the sound back. */
@Composable
private fun SoundOff(modifier: Modifier) = BasicText(
    "${soundOffText()} (${Shortcut.MUTE.character?.uppercase()})",
    modifier.padding(12.dp).background(CadranColors.Banner.copy(alpha = 0.85f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
    style = TextStyle(color = CadranColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = LocalUiAppFont.current),
)

@Composable
private fun soundOffText(): String = stringResource(Res.string.live_muted)

@Composable
private fun GuidePage(session: DesktopSession, held: HeldGuide, grouping: ListGrouping, onOpen: () -> Unit, groups: List<LiveGroup>?, edits: ListEdits, onAdd: () -> Unit) {
    if (lacksSources(session.data, groups)) return NoSourceScreen(onAdd)
    val playing = session.playing
    val live by playing.live.opened.collectAsState()
    val language = LocalViewerLocale.current.language
    val source = remember(session, language) { GuideSource(session.data, language) }
    val shown = remember(live) { live?.let { GuidePlaying(it, { modifier -> DesktopVideo(playing, modifier) }, onOpen) } }
    GuideScreen(
        source, held, grouping, shown,
        onWatch = { channel, group -> playing.zaps.launchedInGuide(grouping, group.key); playing.watch(channel, group.channels) },
        onReplay = { channel, replay, group -> playing.zaps.launchedInGuide(grouping, group.key); playing.watch(channel, replay, group.channels) },
        gaps = { onClose -> GuideGapsScreen(remember { GuideGapsSource(session.data) }, onClose, pin = remember { session.pin() }) },
        edits = edits,
    )
}

@Composable
private fun SearchPage(session: DesktopSession, held: HeldSearch, list: HeldChannelList, onOpen: () -> Unit, movies: SearchMovies?, series: SearchMovies?) {
    val playing = session.playing
    val language = LocalViewerLocale.current.language
    val source = remember(session, language) { SearchSource(session.data, language) }
    SearchScreen(
        source, held,
        onWatch = { channel, group -> playing.zaps.launchedInList(list.state.open); playing.watch(channel, group); onOpen() },
        onReplay = { channel, replay, group -> playing.zaps.launchedInList(list.state.open); playing.watch(channel, replay, group); onOpen() },
        movies = movies, series = series,
    )
}

@Composable
private fun TvPage(session: DesktopSession, back: DesktopBack, groups: List<LiveGroup>?, list: HeldChannelList, editing: ListEditing, menu: LiveMenu, isSideways: Boolean, onAdd: () -> Unit) {
    val data = session.data
    val hasSources by produceState(false, data) { data.sourceManager.kept.collect { value = it?.sources?.isNotEmpty() == true } }
    val hidesAdults by remember(data) { data.hidesAdults() }.collectAsState(false)
    val hidden by remember(data) { data.hiddenItems() }.collectAsState(emptyList())
    when (tvPlace(groups, hasSources, hidden.isNotEmpty(), hidesAdults, isPlaying = session.playing.live.session != null)) {
        TvPlace.PREPARING -> PreparingScreen()
        TvPlace.NO_SOURCE -> NoSourceScreen(onAdd)
        TvPlace.ALL_HIDDEN -> {
            back.On(list.showsHidden || list.isArranging) { list.putAway() }
            val language = LocalViewerLocale.current.language
            ChannelListScreen(remember(data, language) { ChannelListSource(data, language) }, null, {}, { _, _ -> }, editing, held = list)
        }
        TvPlace.ADULTS_ALONE -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            OtherListsOnceShown(data, groups)
            NoChannel()
        }
        TvPlace.CHANNELS -> Live(session, back, groups.orEmpty(), list, editing, menu, isSideways)
    }
}

/** The channel, and its list beside it where the window is wide enough: the one watched last, or the first of the list. */
@Composable
private fun Live(session: DesktopSession, back: DesktopBack, groups: List<LiveGroup>, held: HeldChannelList, editing: ListEditing, menu: LiveMenu, isSideways: Boolean) {
    val data = session.data
    val playing = session.playing
    val live = playing.live
    // What plays may be of another source than the list.
    val known = knownGroups(data, groups)
    val names = remember(known) { known.groups.flatMap { it.channels }.associate { it.channel to it.name } }
    live.names = names
    val isNew = live.last == null && live.session == null
    val viewer by data.viewers.current.collectAsState()
    var watched by remember(isNew, viewer?.profile?.id) { mutableStateOf<List<Channel>?>(null) }
    LaunchedEffect(isNew, viewer?.profile?.id) { if (isNew) watched = data.lastWatched() }
    val before = if (isNew) watched ?: return PreparingScreen() else emptyList()
    val first = if (isNew) firstLine(data, known, groups, before) ?: return PreparingScreen() else null
    val start = live.last ?: first?.channel
    val own = known.groups.firstOrNull { g -> g.channels.any { it.channel == start } } ?: groups.firstOrNull { it.channels.isNotEmpty() }
    val channels = remember(own) { own?.channels.orEmpty().map { it.channel } }
    val opened by live.opened.collectAsState()
    // Whether it may come back is not known while its list is still to come.
    val awaited = live.last?.takeIf { opened == null && known.awaits(it) }
    awaited?.let { ListOfChannelAsked(data, it, groups) }
    if (awaited != null && !isTooLate(awaited)) return PreparingScreen()
    // Opened on the list, none plays before a channel of it is asked for.
    val isQuiet by playing.opensOn.isQuiet.collectAsState()
    // Hidden since it played, by a parent maybe: it plays on until it is left, and does not come back.
    val isHidden = opened == null && live.last?.let(known.groups::show) == false
    LaunchedEffect(isHidden) { if (isHidden) playing.opensOn.leavesHidden() }
    val shown = remember(live, channels.firstOrNull(), opened == null, isQuiet, isHidden) {
        live.session ?: (start ?: channels.firstOrNull())?.takeIf { session.inFront.value && !isQuiet && !isHidden }?.let { live.open(it, channels) }
    }
    val language = LocalViewerLocale.current.language
    val source = remember(data, language) { ChannelListSource(data, language) }
    val launched = { playing.zaps.launchedInList(held.state.open) }
    if (shown == null) {
        if (isQuiet) {
            back.On(held.showsHidden || held.isArranging || held.state.programmesOf != null) { if (!held.putAway()) held.state = held.state.programmesFor(null) }
            LaunchedEffect(data) { data.whileProgrammesShown() }
            val list: @Composable (Modifier) -> Unit = { modifier ->
                ChannelListScreen(
                    source, null, { launched(); playing.watch(it, listOf(it)) }, { channel, replay -> launched(); playing.watch(channel, replay, listOf(channel)) },
                    editing, modifier, held,
                )
            }
            if (isSideways) NoChannelSideways(menu, hasChannels = true, list = list) else list(Modifier)
        }
        return
    }
    val programme = remember(shown) { HeldProgramme() }
    back.On { if (!programme.putAway()) shown.back(held, isSideways) }
    // Gone with this screen, or the window minimised: no provider is asked for a programme nobody looks at.
    LaunchedEffect(data) { data.whileProgrammesShown() }
    val state by shown.state.collectAsState()
    val sources by remember(data) { data.sourceNames() }.collectAsState(emptyMap())
    val onZap = liveZap(shown, playing::playsNow)
    LiveWithProgramme(data, known.groups, shown, programme) { about ->
        LiveScreen(
            shown, channels, { live.nameOf(it) }, { modifier -> DesktopVideo(playing, modifier) },
            logo = { playingLogo(it, live.nameOf(it)) },
            about = about,
            pin = editing.pin,
            menu = menu,
            onZap = onZap,
            isTouched = false,
            listAlone = held.isArranging,
            banner = held.banner,
            source = { known.groups.qualityName(state.channel, it) ?: sources[it.sourceId] },
            qualities = liveQualities(data, known.groups, state.channel, sources),
            list = { modifier ->
                ChannelListScreen(source, state.channel, { launched(); playing.playsNow(); shown.tune(it) }, { channel, replay -> launched(); shown.tuneReplay(channel, replay) }, editing, modifier, held, onWhole = { shown.touched(Touch.ENTER_FULLSCREEN) })
            },
        )
    }
}
