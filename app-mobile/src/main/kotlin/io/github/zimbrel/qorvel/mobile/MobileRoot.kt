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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.GuideGapsScreen
import io.github.zimbrel.qorvel.ui.GuideGapsSource
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalChannelLogos
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.NoSourceScreen
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.OverItsData
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.guide.GuidePlaying
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.GuideSource
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import io.github.zimbrel.qorvel.ui.live.IdleWarning
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.LiveMenu
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.NoChannel
import io.github.zimbrel.qorvel.ui.live.NoChannelSideways
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.TvPlace
import io.github.zimbrel.qorvel.ui.live.back
import io.github.zimbrel.qorvel.ui.live.isSideways
import io.github.zimbrel.qorvel.ui.live.programmeProgress
import io.github.zimbrel.qorvel.ui.live.programmesFor
import io.github.zimbrel.qorvel.ui.live.tvPlace
import io.github.zimbrel.qorvel.ui.playingLogo
import io.github.zimbrel.qorvel.ui.reminders.DueReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import io.github.zimbrel.qorvel.ui.search.SearchSource
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** The places that work in this version; the others come later and are not offered. */
private val READY = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SEARCH, MainEntry.SETTINGS)

/**
 * What the app shows, made again for another profile, with or without its adult channels, or under another rating cap: a list, the guide or
 * a search may hold what the viewer is not to see any more.
 */
@Composable
internal fun MobileRoot(graph: MobileGraph, smallWindow: SmallWindow) {
    val viewer by graph.data.viewers.current.collectAsState()
    // The place alone is kept: it names nothing.
    val entry = rememberSaveable { mutableStateOf(MainEntry.TV) }
    // The small window shows no more than its picture, which goes on: the screens around are made again once the app is back.
    val isSmall by graph.inSmallWindow.collectAsState()
    val now = Triple(viewer?.profile?.id, viewer?.adults, viewer?.profile?.ratingCap)
    val made = remember { mutableStateOf(now) }
    if (!isSmall) made.value = now
    // What stands in place of the screens has its own steps.
    val steps = remember { BackSteps() }
    BackHandler(enabled = steps.isOpen) { steps.back() }
    CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides graph.departures) {
        OverItsData(graph.data, Modifier.background(LocalUiAppColors.current.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
            key(made.value) { Screens(graph, smallWindow, entry) }
        }
    }
}

/** The menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
private fun Screens(graph: MobileGraph, smallWindow: SmallWindow, place: MutableState<MainEntry>) {
    var entry by place
    var addsSource by remember { mutableStateOf(false) }
    val open = { to: MainEntry -> entry = to; addsSource = false }
    val steps = remember { BackSteps() }
    val front by graph.inFront.collectAsState()
    val guide = remember { HeldGuide() }
    val search = remember { HeldSearch() }
    val told = remember { ToldReminders() }
    // Back closes what is over the entry, then goes to the TV; from the TV it is the live screen's own.
    BackHandler(enabled = entry != MainEntry.TV) {
        val leaves = !steps.back() && when (entry) {
            MainEntry.GUIDE -> guide.back()
            MainEntry.SEARCH -> search.back()
            else -> true
        }
        if (leaves) open(MainEntry.TV)
    }
    val last = if (front) graph.live.last else null
    // Held here, above what the turn of the phone and the fullscreen lay out again.
    val list = remember { HeldChannelList() }
    val session by graph.live.opened.collectAsState()
    val touch = session?.touch?.collectAsState()
    val isFullscreen = front && entry == MainEntry.TV && touch?.value?.fullscreen == true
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
    SmallWindowOf(graph.live, smallWindow, isShown = wantsSmall && isOrdinary && front && (entry == MainEntry.TV || isPictureInGuide))
    session?.let { Zaps(graph, it, list) }
    val scope = rememberCoroutineScope()
    val pin = remember(graph) { graph.pin() }
    val editing = remember(graph) { ListEditing(graph.data.hiddenItems(), ListEdits(scope, graph.data::organize), graph.data::correctionsOf, pin) }
    OnDeparture(editing.edits::leave)
    // A phone held sideways shows the picture alone: its menu is in the drawer of the channels.
    val isSideways = front && !isSmall && entry == MainEntry.TV && groups?.any { it.channels.isNotEmpty() } == true && !list.isArranged && rememberWindowSizeClass().isSideways
    val isWhole = isFullscreen || isSideways
    SystemBars(hidden = isWhole)
    // On a small phone the keyboard would leave what is found no room under the menu and the channel that plays: both are back with it closed.
    val isTyping = entry == MainEntry.SEARCH && keyboardShows()
    val room = if (isWhole || isSmall) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = open,
            entries = READY,
            isFullscreen = isWhole || isSmall || isTyping,
            // The guide shows what plays itself, with its picture.
            reduced = last?.takeIf { graph.live.session != null && entry != MainEntry.GUIDE && !isTyping }?.let { channel -> { Reduced(graph, channel, onOpen = { open(MainEntry.TV) }) } },
        ) {
            CompositionLocalProvider(LocalBackSteps provides steps, LocalChannelLogos provides graph.logos) {
                when (entry) {
                    MainEntry.TV -> TvPage(graph, groups, smallWindow, list, editing, LiveMenu(READY, open), isSideways, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                    MainEntry.GUIDE -> GuidePage(graph, smallWindow, guide, list.state.ranking, onPicture = { isPictureInGuide = it }, onOpen = { open(MainEntry.TV) })
                    MainEntry.SEARCH -> SearchPage(graph, search, list, onOpen = { open(MainEntry.TV) })
                    MainEntry.SETTINGS -> AppRoot(
                        graph.data, startOnForm = addsSource, offersGroupModes = false, editing = editing,
                        playback = remember(graph) { PlaybackSettings(graph.data, hasSmallWindow = smallWindow.isOffered, pin) }, offersProfiles = true,
                    )
                    else -> Unit
                }
            }
        }
        // No finger reaches inside the small window: what is due is told once the app is back.
        if (front && !isSmall) Due(graph, told, list, onOpen = { open(MainEntry.TV) })
        if (front) Idle(graph, told, isSmall)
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
        val read = snapshotFlow { grouping() }.flatMapLatest { own -> graph.data.liveGroups(own).map { own to it } }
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
private fun Due(graph: MobileGraph, told: ToldReminders, list: HeldChannelList, onOpen: () -> Unit) {
    val live = graph.live
    val session by live.opened.collectAsState()
    val playing = session?.state?.collectAsState()?.value
    DueReminders(
        remember(graph) { ReminderSource(graph.data) }, told, { graph.data.effectiveList(list.state.ranking) },
        // Paused, nobody watches it.
        live = playing?.takeIf { it.replay == null && !it.paused }?.channel,
        onWatch = { channel, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, group); onOpen() },
    )
}

/** How the PIN of the profile in use is asked for: the screens are made again for another one. */
private fun MobileGraph.pin(): PinSource? = data.viewers.current.value?.let { data.viewers.pin(it.profile.id) }

/** The channel that plays, under another screen. The TV names it once it was shown; until then the list does. */
@Composable
private fun Reduced(graph: MobileGraph, channel: Channel, onOpen: () -> Unit) {
    val known = graph.live.nameOf(channel)
    val read by produceState("", channel, known.isEmpty()) {
        if (known.isEmpty()) graph.data.effectiveList(ListGrouping.COUNTRY).collect { value = it?.channels?.get(channel)?.let { own -> own.name.ifBlank { own.number.toString() } }.orEmpty() }
    }
    ReducedBar(known.ifEmpty { read }, onOpen)
}

/** The guide. [onPicture] is told whether the picture of what plays is on it: the small window may open from there too, with that picture alone. */
@Composable
private fun GuidePage(graph: MobileGraph, smallWindow: SmallWindow, held: HeldGuide, grouping: ListGrouping, onPicture: (Boolean) -> Unit, onOpen: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val live = graph.live
    val session by live.opened.collectAsState()
    val source = remember(graph) { GuideSource(graph.data) }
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
        pictureAlone = isSmall,
    )
}

@Composable
private fun SearchPage(graph: MobileGraph, held: HeldSearch, list: HeldChannelList, onOpen: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val source = remember(graph) { SearchSource(graph.data) }
    SearchScreen(
        source, held,
        onWatch = { channel, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, group); onOpen() },
        onReplay = { channel, replay, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, replay, group); onOpen() },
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
            BackHandler(enabled = list.showsHidden) { list.showsHidden = false }
            ChannelListScreen(remember(graph) { ChannelListSource(graph.data) }, null, {}, { _, _ -> }, editing, held = list)
        }
        TvPlace.ADULTS_ALONE -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { NoChannel() }
        TvPlace.CHANNELS -> Live(graph, smallWindow, groups.orEmpty(), list, editing, menu, isSideways)
    }
}

@Composable
private fun Live(graph: MobileGraph, smallWindow: SmallWindow, groups: List<LiveGroup>, held: HeldChannelList, editing: ListEditing, menu: LiveMenu, isSideways: Boolean) {
    val live = graph.live
    val names = remember(groups) { groups.flatMap { it.channels }.associate { it.channel to it.name } }
    val isSmall by graph.inSmallWindow.collectAsState()
    if (!isSmall) live.names = names
    // None once everything was hidden while a channel plays: it plays on, and the list leads to what is hidden.
    // After the app was closed, or for another profile: the last channel it watched that its list still has.
    val isNew = live.last == null && live.session == null
    var watched by remember(isNew) { mutableStateOf<List<Channel>?>(null) }
    LaunchedEffect(isNew) { if (isNew) watched = graph.data.lastWatched() }
    val before = if (isNew) watched ?: return PreparingScreen() else emptyList()
    val start = live.last ?: before.firstOrNull { it in names }
    val own = groups.firstOrNull { g -> g.channels.any { it.channel == start } } ?: groups.firstOrNull { it.channels.isNotEmpty() }
    val channels = remember(own) { own?.channels.orEmpty().map { it.channel } }
    // Made anew where the app went behind and came back between two drawings of this screen, which then never went; never made behind.
    val front by graph.inFront.collectAsState()
    val opened by live.opened.collectAsState()
    val session = remember(live, channels.firstOrNull(), opened == null, front) {
        live.session ?: (start ?: channels.firstOrNull())?.takeIf { graph.inFront.value }?.let { live.open(it, channels) }
    }
    val source = remember(graph) { ChannelListSource(graph.data) }
    val launched = { graph.zaps.launchedInList(held.state.open) }
    if (session == null) {
        // Nothing to watch, not even a channel to begin with: sideways, the list is there at once rather than an empty picture.
        if (isSideways) {
            BackHandler(enabled = held.showsHidden || held.state.programmesOf != null) { if (held.showsHidden) held.showsHidden = false else held.state = held.state.programmesFor(null) }
            NoChannelSideways(menu) { modifier ->
                ChannelListScreen(
                    source, null, { launched(); graph.watch(it, listOf(it)) }, { channel, replay -> launched(); graph.watch(channel, replay, listOf(channel)) },
                    editing, modifier, held, rankingsOnOneLine = true,
                )
            }
        }
        return
    }
    BackHandler { if (session.back(held, isSideways)) graph.leave() }
    // Gone with this screen, with the app behind another or in the small window: no provider is asked for a programme nobody looks at.
    LaunchedEffect(graph, isSmall) { if (!isSmall) graph.data.whileProgrammesShown() }
    val state by session.state.collectAsState()
    val onAir by produceState<ShownProgramme?>(null, state.channel) { graph.data.onAir(state.channel, Locale.getDefault().language).collect { value = it.current } }
    LiveScreen(
        session, channels, { live.nameOf(it) }, { modifier -> VideoSurface(live, modifier, smallWindow::pictureAt) },
        logo = { playingLogo(it, live.nameOf(it)) },
        programme = { if (it == state.channel) onAir?.title else null },
        pictureAlone = isSmall,
        pin = editing.pin,
        menu = menu,
        progress = { programmeProgress(onAir?.start, onAir?.stop, graph.data.clock) },
        listAlone = held.isArranged,
        list = { modifier ->
            ChannelListScreen(source, state.channel, { launched(); graph.playsNow(); session.tune(it) }, { channel, replay -> launched(); session.tuneReplay(channel, replay) }, editing, modifier, held, rankingsOnOneLine = isSideways)
        },
    )
}
