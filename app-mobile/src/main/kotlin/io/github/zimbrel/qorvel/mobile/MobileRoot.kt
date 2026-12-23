package io.github.zimbrel.qorvel.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.GuideGapsScreen
import io.github.zimbrel.qorvel.ui.GuideGapsSource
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
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.reminders.DueReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.search.SearchSource
import io.github.zimbrel.qorvel.ui.live.back

/** The places that work in this version; the others come later and are not offered. */
private val READY = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SEARCH, MainEntry.SETTINGS)

/** What the app shows: the menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
fun MobileRoot(graph: MobileGraph) {
    var entry by rememberSaveable { mutableStateOf(MainEntry.TV) }
    var addsSource by remember { mutableStateOf(false) }
    val front by graph.inFront.collectAsState()
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(graph) { graph.data.sourceFlow.start("") }
    val guide = remember { HeldGuide() }
    val search = remember { HeldSearch() }
    val told = remember { ToldReminders() }
    // Back from another entry goes to the TV, from the TV it is the live screen's own.
    BackHandler(enabled = entry != MainEntry.TV) {
        val leaves = when (entry) {
            MainEntry.GUIDE -> guide.back()
            MainEntry.SEARCH -> search.back()
            else -> true
        }
        if (leaves) entry = MainEntry.TV
    }
    val last = if (front) graph.live.last else null
    // Held here, above what the turn of the phone and the fullscreen lay out again.
    val list = remember { HeldChannelList() }
    val session by graph.live.opened.collectAsState()
    val touch = session?.touch?.collectAsState()
    val isFullscreen = front && entry == MainEntry.TV && touch?.value?.fullscreen == true
    SystemBars(hidden = isFullscreen)
    val room = if (isFullscreen) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = { entry = it; addsSource = false },
            entries = READY,
            isFullscreen = isFullscreen,
            // The guide shows what plays itself, with its picture.
            reduced = last?.takeIf { graph.live.session != null && entry != MainEntry.GUIDE }?.let { channel -> { Reduced(graph, channel, onOpen = { entry = MainEntry.TV }) } },
        ) {
            when (entry) {
                MainEntry.TV -> TvPage(graph, list, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                MainEntry.GUIDE -> GuidePage(graph, guide, list.state.ranking.grouping, onOpen = { entry = MainEntry.TV })
                MainEntry.SEARCH -> SearchPage(graph, search, onOpen = { entry = MainEntry.TV })
                MainEntry.SETTINGS -> AppRoot(graph.data, startOnForm = addsSource, offersGroupModes = false)
                else -> Unit
            }
        }
        if (front) Due(graph, told, list.state.ranking.grouping, onOpen = { entry = MainEntry.TV; addsSource = false })
    }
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
        onWatch = { channel, group -> live.open(channel, group).tune(channel); onOpen() },
    )
}

/** The channel that plays, under another screen. The TV names it once it was shown; until then the list does. */
@Composable
private fun Reduced(graph: MobileGraph, channel: Channel, onOpen: () -> Unit) {
    val known = graph.live.nameOf(channel)
    val read by produceState("", channel, known.isEmpty()) {
        if (known.isEmpty()) graph.data.effectiveList(ListGrouping.COUNTRY).collect { value = it?.channels?.get(channel)?.name.orEmpty() }
    }
    ReducedBar(known.ifEmpty { read }, onOpen)
}

@Composable
private fun GuidePage(graph: MobileGraph, held: HeldGuide, grouping: ListGrouping, onOpen: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val live = graph.live
    val session by live.opened.collectAsState()
    val source = remember(graph) { GuideSource(graph.data) }
    val playing = remember(session) { session?.let { GuidePlaying(it, { modifier -> VideoSurface(live, modifier) }, onOpen) } }
    GuideScreen(
        source, held, grouping, playing,
        onWatch = { channel, group -> live.open(channel, group).tune(channel) },
        onReplay = { channel, replay, group -> live.open(channel, group).tuneReplay(channel, replay) },
        gaps = { onClose -> GuideGapsScreen(remember { GuideGapsSource(graph.data) }, onClose) },
    )
}

@Composable
private fun SearchPage(graph: MobileGraph, held: HeldSearch, onOpen: () -> Unit) {
    val front by graph.inFront.collectAsState()
    if (!front) return
    val live = graph.live
    val source = remember(graph) { SearchSource(graph.data) }
    SearchScreen(
        source, held,
        onWatch = { channel, group -> live.open(channel, group).tune(channel); onOpen() },
        onReplay = { channel, replay, group -> live.open(channel, group).tuneReplay(channel, replay); onOpen() },
    )
}

@Composable
private fun TvPage(graph: MobileGraph, list: HeldChannelList, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    val groups by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
    val hasSources by produceState(false, graph) { graph.data.sourceManager.kept.collect { value = it?.sources?.isNotEmpty() == true } }
    val hidesAdults by remember(graph) { graph.data.hidesAdults() }.collectAsState(false)
    val now = groups
    if (!front) return
    when {
        now == null -> PreparingScreen()
        now.isEmpty() -> if (!hasSources) NoSourceScreen(onAdd) else if (hidesAdults) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AdultsLeftOut() } else PreparingScreen()
        else -> Live(graph, now, list)
    }
}

@Composable
private fun Live(graph: MobileGraph, groups: List<LiveGroup>, held: HeldChannelList) {
    val live = graph.live
    val names = remember(groups) { groups.flatMap { it.channels }.associate { it.channel to it.name } }
    live.names = names
    val own = groups.firstOrNull { g -> g.channels.any { it.channel == live.last } } ?: groups.first()
    val channels = remember(own) { own.channels.map { it.channel } }
    val session = remember(live, channels.firstOrNull()) { live.open(channels.first(), channels) }
    BackHandler { if (session.back(held)) graph.leave() }
    val source = remember(graph) { ChannelListSource(graph.data) }
    val state by session.state.collectAsState()
    // The next and the previous channels are those of the list shown, in its ranking; those of before stay until it is read.
    val ranking = held.state.ranking
    val ranked by produceState<List<LiveGroup>?>(null, source, ranking) { value = null; source.groups(ranking).collect { value = it } }
    LaunchedEffect(ranked, held.state.open, state.channel) { ranked?.let { live.regroup(held.ring(it, state.channel)) } }
    val now by produceState<String?>(null, state.channel) { source.now(state.channel).collect { value = it } }
    LiveScreen(
        session, channels, { names[it] ?: "" }, { modifier -> VideoSurface(live, modifier) },
        programme = { if (it == state.channel) now else null },
        list = { modifier ->
            ChannelListScreen(source, state.channel, session::tune, session::tuneReplay, null, modifier, held)
        },
    )
}
