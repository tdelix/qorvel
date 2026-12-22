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
import io.github.zimbrel.qorvel.ui.live.ChannelListState
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.Touch

/** The places that work in this version; the guide, the movies and the search come later and are not offered. */
private val READY = listOf(MainEntry.TV, MainEntry.SETTINGS)

/** What the app shows: the menu, and in it the live TV, the sources and the guides, and the entries that come later. */
@Composable
fun MobileRoot(graph: MobileGraph) {
    var entry by rememberSaveable { mutableStateOf(MainEntry.TV) }
    var addsSource by remember { mutableStateOf(false) }
    val front by graph.inFront.collectAsState()
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(graph) { graph.data.sourceFlow.start("") }
    // Back from another entry goes to the TV, from the TV it is the live screen's own.
    BackHandler(enabled = entry != MainEntry.TV) { entry = MainEntry.TV }
    val last = if (front) graph.live.last else null
    Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        MainFrame(
            selected = entry,
            onSelect = { entry = it; addsSource = false },
            entries = READY,
            reduced = last?.takeIf { graph.live.session != null }?.let { channel -> { ReducedBar(graph.live.nameOf(channel), { entry = MainEntry.TV }) } },
        ) {
            when (entry) {
                MainEntry.TV -> TvPage(graph, onAdd = { graph.data.sourceFlow.edit(); addsSource = true; entry = MainEntry.SETTINGS })
                MainEntry.SETTINGS -> AppRoot(graph.data, startOnForm = addsSource)
                else -> Unit
            }
        }
    }
}

@Composable
private fun TvPage(graph: MobileGraph, onAdd: () -> Unit) {
    val front by graph.inFront.collectAsState()
    val groups by remember(graph) { graph.data.liveGroups() }.collectAsState(null)
    val hasSources by produceState(false, graph) { graph.data.sourceManager.kept.collect { value = it?.sources?.isNotEmpty() == true } }
    val hidesAdults by remember(graph) { graph.data.hidesAdults() }.collectAsState(false)
    val now = groups
    if (!front) return
    when {
        now == null -> PreparingScreen()
        now.isEmpty() -> if (!hasSources) NoSourceScreen(onAdd) else if (hidesAdults) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AdultsLeftOut() } else PreparingScreen()
        else -> Live(graph, now)
    }
}

@Composable
private fun Live(graph: MobileGraph, groups: List<LiveGroup>) {
    val live = graph.live
    val names = remember(groups) { groups.flatMap { it.channels }.associate { it.channel to it.name } }
    live.names = names
    val own = groups.firstOrNull { g -> g.channels.any { it.channel == live.last } } ?: groups.first()
    val channels = remember(own) { own.channels.map { it.channel } }
    val session = remember(live, channels.firstOrNull()) { live.open(channels.first(), channels) }
    LaunchedEffect(channels) { live.regroup(channels) }
    BackHandler { if (session.touched(Touch.BACK)) graph.leave() }
    val source = remember(graph) { ChannelListSource(graph.data) }
    val state by session.state.collectAsState()
    val now by produceState<String?>(null, state.channel) { source.now(state.channel).collect { value = it } }
    LiveScreen(
        session, channels, { names[it] ?: "" }, { modifier -> VideoSurface(live, modifier) },
        programme = { if (it == state.channel) now else null },
        list = { modifier ->
            ChannelListScreen(source, state.channel, session::tune, session::tuneReplay, null, modifier, ChannelListState(open = own.key))
        },
    )
}
