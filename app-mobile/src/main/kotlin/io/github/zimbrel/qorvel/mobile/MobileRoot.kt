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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.GuideGapsScreen
import io.github.zimbrel.qorvel.ui.GuideGapsSource
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.NoSourceScreen
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.guide.GuidePlaying
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.GuideSource
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.live.AdultsLeftOut
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.TvPlace
import io.github.zimbrel.qorvel.ui.live.back
import io.github.zimbrel.qorvel.ui.live.tvPlace
import io.github.zimbrel.qorvel.ui.reminders.DueReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.search.SearchSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** The places that work in this version; the others come later and are not offered. */
private val READY = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SEARCH, MainEntry.SETTINGS)

/** What the app shows: the menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
internal fun MobileRoot(graph: MobileGraph, smallWindow: SmallWindow) {
    var entry by rememberSaveable { mutableStateOf(MainEntry.TV) }
    var addsSource by remember { mutableStateOf(false) }
    val open = { to: MainEntry -> entry = to; addsSource = false }
    val steps = remember { BackSteps() }
    val front by graph.inFront.collectAsState()
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(graph) { graph.data.sourceFlow.start("") }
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
    // Read once for all: the picture is there as soon as the TV is gone back to.
    val groups by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
    val session by graph.live.opened.collectAsState()
    val touch = session?.touch?.collectAsState()
    val isFullscreen = front && entry == MainEntry.TV && touch?.value?.fullscreen == true
    // The small window has the picture alone too; what the screen was is kept, and comes back with it.
    val isSmall by graph.inSmallWindow.collectAsState()
    var isPictureInGuide by remember { mutableStateOf(false) }
    SmallWindowOf(graph.live, smallWindow, isShown = front && (entry == MainEntry.TV || isPictureInGuide))
    session?.let { Zaps(graph, it, list) }
    SystemBars(hidden = isFullscreen)
    // On a small phone the keyboard would leave what is found no room under the menu and the channel that plays: both are back with it closed.
    val isTyping = entry == MainEntry.SEARCH && keyboardShows()
    val room = if (isFullscreen || isSmall) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = open,
            entries = READY,
            isFullscreen = isFullscreen || isSmall || isTyping,
            // The guide shows what plays itself, with its picture.
            reduced = last?.takeIf { graph.live.session != null && entry != MainEntry.GUIDE && !isTyping }?.let { channel -> { Reduced(graph, channel, onOpen = { open(MainEntry.TV) }) } },
        ) {
            CompositionLocalProvider(LocalBackSteps provides steps) {
                when (entry) {
                    MainEntry.TV -> TvPage(graph, groups, smallWindow, list, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                    MainEntry.GUIDE -> GuidePage(graph, smallWindow, guide, list.state.ranking.grouping, onPicture = { isPictureInGuide = it }, onOpen = { open(MainEntry.TV) })
                    MainEntry.SEARCH -> SearchPage(graph, search, list, onOpen = { open(MainEntry.TV) })
                    MainEntry.SETTINGS -> AppRoot(graph.data, startOnForm = addsSource, offersGroupModes = false)
                    else -> Unit
                }
            }
        }
        // No finger reaches inside the small window: what is due is told once the app is back.
        if (front && !isSmall) Due(graph, told, list, onOpen = { open(MainEntry.TV) })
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
        fun grouping() = zaps.guideGrouping ?: list.state.ranking.grouping
        val read = snapshotFlow { grouping() }.flatMapLatest { own -> graph.data.liveGroups(own).filterNotNull().map { own to it } }
        combine(read, snapshotFlow { zaps.launches }, session.state.map { it.channel }.distinctUntilChanged()) { it, _, _ -> it }.collect { (own, groups) ->
            // Launched since from groups that are not read yet: they come next.
            if (own == grouping()) graph.live.regroup(zaps.of(groups, session.state.value.channel))
        }
    }
}

/** The reminders over any entry, the picture in fullscreen included. */
@Composable
private fun Due(graph: MobileGraph, told: ToldReminders, list: HeldChannelList, onOpen: () -> Unit) {
    val live = graph.live
    val session by live.opened.collectAsState()
    val playing = session?.state?.collectAsState()?.value
    DueReminders(
        remember(graph) { ReminderSource(graph.data) }, told, { graph.data.effectiveList(list.state.ranking.grouping) },
        // Paused, nobody watches it.
        live = playing?.takeIf { it.replay == null && !it.paused }?.channel,
        onWatch = { channel, group -> graph.zaps.launchedInList(list.state.open); graph.watch(channel, group); onOpen() },
    )
}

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
        gaps = { onClose -> GuideGapsScreen(remember { GuideGapsSource(graph.data) }, onClose) },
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
private fun TvPage(graph: MobileGraph, groups: List<LiveGroup>?, smallWindow: SmallWindow, list: HeldChannelList, onAdd: () -> Unit) {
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
            ChannelListScreen(remember(graph) { ChannelListSource(graph.data) }, null, {}, { _, _ -> }, null, held = list)
        }
        TvPlace.ADULTS_ALONE -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AdultsLeftOut() }
        TvPlace.CHANNELS -> Live(graph, smallWindow, groups.orEmpty(), list)
    }
}

@Composable
private fun Live(graph: MobileGraph, smallWindow: SmallWindow, groups: List<LiveGroup>, held: HeldChannelList) {
    val live = graph.live
    val names = remember(groups) { groups.flatMap { it.channels }.associate { it.channel to it.name } }
    live.names = names
    // None once everything was hidden while a channel plays: it plays on, and the list leads to what is hidden.
    val own = groups.firstOrNull { g -> g.channels.any { it.channel == live.last } } ?: groups.firstOrNull()
    val channels = remember(own) { own?.channels.orEmpty().map { it.channel } }
    // Made anew where the app went behind and came back between two drawings of this screen, which then never went; never made behind.
    val front by graph.inFront.collectAsState()
    val opened by live.opened.collectAsState()
    val session = remember(live, channels.firstOrNull(), opened == null, front) {
        live.session ?: channels.firstOrNull()?.takeIf { graph.inFront.value }?.let { live.open(it, channels) }
    } ?: return
    BackHandler { if (session.back(held)) graph.leave() }
    val source = remember(graph) { ChannelListSource(graph.data) }
    val isSmall by graph.inSmallWindow.collectAsState()
    // Gone with this screen, with the app behind another or in the small window: no provider is asked for a programme nobody looks at.
    LaunchedEffect(graph, isSmall) { if (!isSmall) graph.data.whileProgrammesShown() }
    val state by session.state.collectAsState()
    val now by produceState<String?>(null, state.channel) { source.now(state.channel).collect { value = it } }
    val launched = { graph.zaps.launchedInList(held.state.open) }
    LiveScreen(
        session, channels, { live.nameOf(it) }, { modifier -> VideoSurface(live, modifier, smallWindow::pictureAt) },
        programme = { if (it == state.channel) now else null },
        pictureAlone = isSmall,
        list = { modifier ->
            ChannelListScreen(source, state.channel, { launched(); graph.playsNow(); session.tune(it) }, { channel, replay -> launched(); session.tuneReplay(channel, replay) }, null, modifier, held)
        },
    )
}
