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
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.NoSourceScreen
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.live.AdultsLeftOut
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.TvPlace
import io.github.zimbrel.qorvel.ui.live.back
import io.github.zimbrel.qorvel.ui.live.tvPlace

/** The places that work in this version; the guide, the movies and the search come later and are not offered. */
private val READY = listOf(MainEntry.TV, MainEntry.SETTINGS)

/** What the app shows: the menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
internal fun MobileRoot(graph: MobileGraph, smallWindow: SmallWindow) {
    var entry by rememberSaveable { mutableStateOf(MainEntry.TV) }
    var addsSource by remember { mutableStateOf(false) }
    val front by graph.inFront.collectAsState()
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(graph) { graph.data.sourceFlow.start("") }
    // Back from another entry goes to the TV, from the TV it is the live screen's own.
    BackHandler(enabled = entry != MainEntry.TV) { entry = MainEntry.TV }
    val last = if (front) graph.live.last else null
    // Held here, above what the turn of the phone and the fullscreen lay out again.
    val list = remember { HeldChannelList() }
    val session by graph.live.opened.collectAsState()
    val touch = session?.touch?.collectAsState()
    val isFullscreen = front && entry == MainEntry.TV && touch?.value?.fullscreen == true
    // The small window has the picture alone too; what the screen was is kept, and comes back with it.
    val isSmall by graph.inSmallWindow.collectAsState()
    SmallWindowOf(graph.live, smallWindow, isShown = front && entry == MainEntry.TV)
    SystemBars(hidden = isFullscreen)
    val room = if (isFullscreen || isSmall) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).then(room)) {
        MainFrame(
            selected = entry,
            onSelect = { entry = it; addsSource = false },
            entries = READY,
            isFullscreen = isFullscreen || isSmall,
            reduced = last?.takeIf { graph.live.session != null }?.let { channel -> { ReducedBar(graph.live.nameOf(channel), { entry = MainEntry.TV }) } },
        ) {
            when (entry) {
                MainEntry.TV -> TvPage(graph, smallWindow, list, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                MainEntry.SETTINGS -> AppRoot(graph.data, startOnForm = addsSource, offersGroupModes = false)
                else -> Unit
            }
        }
    }
}

@Composable
private fun TvPage(graph: MobileGraph, smallWindow: SmallWindow, list: HeldChannelList, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    val groups by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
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
    val session = remember(live, channels.firstOrNull()) { live.session ?: live.open(channels.first(), channels) }
    BackHandler { if (session.back(held)) graph.leave() }
    val source = remember(graph) { ChannelListSource(graph.data) }
    val isSmall by graph.inSmallWindow.collectAsState()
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
        programme = { if (it == state.channel) now else null },
        pictureAlone = isSmall,
        list = { modifier ->
            ChannelListScreen(source, state.channel, session::tune, session::tuneReplay, null, modifier, held)
        },
    )
}
