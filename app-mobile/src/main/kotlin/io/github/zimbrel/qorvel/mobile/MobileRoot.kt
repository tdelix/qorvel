package io.github.zimbrel.qorvel.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.NoChannel
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.TvPlace
import io.github.zimbrel.qorvel.ui.live.back
import io.github.zimbrel.qorvel.ui.live.tvPlace
import io.github.zimbrel.qorvel.ui.playingLogo
import io.github.zimbrel.qorvel.ui.reminders.DueReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.search.SearchSource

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
    var isPictureInGuide by remember { mutableStateOf(false) }
    val wantsSmall by graph.wantsSmallWindow.collectAsState()
    // It stays over the other apps: never on an adult channel. The system opens it on what was said before the app is left.
    val mayStayOver by graph.mayStayOver.collectAsState()
    val isOrdinary = mayStayOver != null && mayStayOver == session?.state?.collectAsState()?.value?.channel
    SmallWindowOf(graph.live, smallWindow, isShown = wantsSmall && isOrdinary && front && (entry == MainEntry.TV || isPictureInGuide))
    val scope = rememberCoroutineScope()
    val pin = remember(graph) { graph.pin() }
    val editing = remember(graph) { ListEditing(graph.data.hiddenItems(), ListEdits(scope, graph.data::organize), graph.data::correctionsOf, pin) }
    OnDeparture(editing.edits::leave)
    SystemBars(hidden = isFullscreen)
    val room = if (isFullscreen || isSmall) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = open,
            entries = READY,
            isFullscreen = isFullscreen || isSmall,
            // The guide shows what plays itself, with its picture.
            reduced = last?.takeIf { graph.live.session != null && entry != MainEntry.GUIDE }?.let { channel -> { Reduced(graph, channel, onOpen = { open(MainEntry.TV) }) } },
        ) {
            CompositionLocalProvider(LocalBackSteps provides steps, LocalChannelLogos provides graph.logos) {
                when (entry) {
                    MainEntry.TV -> TvPage(graph, smallWindow, list, editing, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                    MainEntry.GUIDE -> GuidePage(graph, smallWindow, guide, list.state.ranking, onPicture = { isPictureInGuide = it }, onOpen = { open(MainEntry.TV) })
                    MainEntry.SEARCH -> SearchPage(graph, search, onOpen = { open(MainEntry.TV) })
                    MainEntry.SETTINGS -> AppRoot(
                        graph.data, startOnForm = addsSource, offersGroupModes = false, editing = editing,
                        playback = remember(graph) { PlaybackSettings(graph.data, hasSmallWindow = smallWindow.isOffered, pin) }, offersProfiles = true,
                    )
                    else -> Unit
                }
            }
        }
        // No finger reaches inside the small window: what is due is told once the app is back.
        if (front && !isSmall) Due(graph, told, list.state.ranking, onOpen = { open(MainEntry.TV) })
        if (front) Idle(graph, told, isSmall)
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
private fun Due(graph: MobileGraph, told: ToldReminders, grouping: ListGrouping, onOpen: () -> Unit) {
    val live = graph.live
    val session by live.opened.collectAsState()
    val playing = session?.state?.collectAsState()?.value
    DueReminders(
        remember(graph) { ReminderSource(graph.data) }, told, { graph.data.effectiveList(grouping) },
        // Paused, nobody watches it.
        live = playing?.takeIf { it.replay == null && !it.paused }?.channel,
        onWatch = { channel, group -> graph.watch(channel, group); onOpen() },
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
        onWatch = graph::watch,
        onReplay = graph::watch,
        gaps = { onClose -> GuideGapsScreen(remember { GuideGapsSource(graph.data) }, onClose, pin = remember { graph.pin() }) },
        pictureAlone = isSmall,
    )
}

@Composable
private fun SearchPage(graph: MobileGraph, held: HeldSearch, onOpen: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val source = remember(graph) { SearchSource(graph.data) }
    SearchScreen(
        source, held,
        onWatch = { channel, group -> graph.watch(channel, group); onOpen() },
        onReplay = { channel, replay, group -> graph.watch(channel, replay, group); onOpen() },
    )
}

@Composable
private fun TvPage(graph: MobileGraph, smallWindow: SmallWindow, list: HeldChannelList, editing: ListEditing, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    val read by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
    val isSmall by graph.inSmallWindow.collectAsState()
    // The list is read again as the adult channels are locked: the picture in the small window does not wait for it.
    val before = remember { mutableStateOf(read) }
    if (!isSmall) before.value = read
    val groups = read ?: before.value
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
        TvPlace.CHANNELS -> Live(graph, smallWindow, groups.orEmpty(), list, editing)
    }
}

@Composable
private fun Live(graph: MobileGraph, smallWindow: SmallWindow, groups: List<LiveGroup>, held: HeldChannelList, editing: ListEditing) {
    val live = graph.live
    val names = remember(groups) { groups.flatMap { it.channels }.associate { it.channel to it.name } }
    val isSmall by graph.inSmallWindow.collectAsState()
    if (!isSmall) live.names = names
    // None once everything was hidden while a channel plays: it plays on, and the list leads to what is hidden.
    val own = groups.firstOrNull { g -> g.channels.any { it.channel == live.last } } ?: groups.firstOrNull { it.channels.isNotEmpty() }
    val channels = remember(own) { own?.channels.orEmpty().map { it.channel } }
    // Made anew where the app went behind and came back between two drawings of this screen, which then never went; never made behind.
    val front by graph.inFront.collectAsState()
    val opened by live.opened.collectAsState()
    val session = remember(live, channels.firstOrNull(), opened == null, front) {
        live.session ?: channels.firstOrNull()?.takeIf { graph.inFront.value }?.let { live.open(it, channels) }
    } ?: return
    BackHandler { if (session.back(held)) graph.leave() }
    val source = remember(graph) { ChannelListSource(graph.data) }
    // Gone with this screen, with the app behind another or in the small window: no provider is asked for a programme nobody looks at.
    LaunchedEffect(graph, isSmall) { if (!isSmall) graph.data.whileProgrammesShown() }
    val state by session.state.collectAsState()
    // The next and the previous channels are those of the list shown, in its ranking; those of before stay until it is read.
    val ranking = held.state.ranking
    val ranked by produceState<List<LiveGroup>?>(null, source, ranking) { value = null; source.groups(ranking).collect { value = it } }
    LaunchedEffect(ranked, held.state.open, state.channel) { ranked?.let { live.regroup(held.ring(it, state.channel)) } }
    val now by produceState<String?>(null, state.channel) { source.now(state.channel).collect { value = it } }
    LiveScreen(
        session, channels, { live.nameOf(it) }, { modifier -> VideoSurface(live, modifier, smallWindow::pictureAt) },
        logo = { playingLogo(it, live.nameOf(it)) },
        programme = { if (it == state.channel) now else null },
        pictureAlone = isSmall,
        pin = editing.pin,
        list = { modifier ->
            ChannelListScreen(source, state.channel, { graph.playsNow(); session.tune(it) }, session::tuneReplay, editing, modifier, held)
        },
    )
}
