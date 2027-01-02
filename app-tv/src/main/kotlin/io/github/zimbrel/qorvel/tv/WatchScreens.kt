package io.github.zimbrel.qorvel.tv

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.ResumeLine
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeReplay
import io.github.zimbrel.qorvel.core.device.ResumeScreen
import io.github.zimbrel.qorvel.core.device.ResumedPlaying
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartTarget
import io.github.zimbrel.qorvel.core.device.target
import io.github.zimbrel.qorvel.core.epg.ShortGuides
import io.github.zimbrel.qorvel.core.model.Channel as PlayableChannel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.askedOnlyIf
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WhoWatchesStore
import io.github.zimbrel.qorvel.core.remote.leadsOutOfLive
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.child_channel_stopped
import io.github.zimbrel.qorvel.resources.list_preparing
import io.github.zimbrel.qorvel.resources.movies_uncategorised
import io.github.zimbrel.qorvel.resources.profiles_not_changed
import io.github.zimbrel.qorvel.resources.profiles_not_deleted
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListSections
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.channels.intoTheColumn
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.entry.touched
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.guide.GuideScreen
import io.github.zimbrel.qorvel.tv.guide.GuideSource
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.LiveEngines
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.PositionSink
import io.github.zimbrel.qorvel.tv.live.RatingCap
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.WatchedChannels
import io.github.zimbrel.qorvel.tv.live.goingOnFrom
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.live.mayPlay
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.openReplay
import io.github.zimbrel.qorvel.tv.live.reopenedFrom
import io.github.zimbrel.qorvel.tv.live.withoutVariant
import io.github.zimbrel.qorvel.tv.menu.ShortMenuEntry
import io.github.zimbrel.qorvel.tv.menu.ShortMenuScreen
import io.github.zimbrel.qorvel.tv.movies.FoundMovieHost
import io.github.zimbrel.qorvel.tv.movies.LastCategory
import io.github.zimbrel.qorvel.tv.movies.MovieSearch
import io.github.zimbrel.qorvel.tv.movies.MoviesHost
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.isShownNoMovie
import io.github.zimbrel.qorvel.tv.movies.movieSearch
import io.github.zimbrel.qorvel.tv.movies.moviesSource
import io.github.zimbrel.qorvel.tv.organize.OverList
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.profiles.ProfileChooser
import io.github.zimbrel.qorvel.tv.profiles.ProfilesDialog
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.rail.RestingRail
import io.github.zimbrel.qorvel.tv.reminders.RemindedScreens
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.search.SearchPlace
import io.github.zimbrel.qorvel.tv.search.SearchScreen
import io.github.zimbrel.qorvel.tv.search.SearchSource
import io.github.zimbrel.qorvel.tv.series.FoundSeriesHost
import io.github.zimbrel.qorvel.tv.series.SeriesHost
import io.github.zimbrel.qorvel.tv.series.seriesSearch
import io.github.zimbrel.qorvel.tv.series.seriesTitles
import io.github.zimbrel.qorvel.tv.settings.RemoteTroubleDialog
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.SettingsPlace
import io.github.zimbrel.qorvel.tv.settings.SettingsScreen
import io.github.zimbrel.qorvel.tv.settings.SettingsSource
import io.github.zimbrel.qorvel.tv.sources.FormRequest
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourcesScreen
import io.github.zimbrel.qorvel.tv.startup.FirstScreenShown
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.ui.live.played
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * The list of the channels, with a window in a corner: OK puts a channel there, OK on what it shows gives it the whole screen. It
 * opens on the first channel of [watching], then on the one that plays or played last.
 *
 * The search, the settings, the guide, the movies and the page of the series come over the list; the rail is above each of them.
 *
 * A list once shown stays until the next one is read, however long the database takes: only the first is waited for.
 * But for a child, where each source has its list: once the source of what shows is refused and no other list is there, it goes.
 *
 * @param reminded told what shows and plays here, and gives the channel a reminder leads to.
 * @param onPlaying whether a channel plays, in the window or not; [onFullScreen], whether it has the whole screen.
 * @param profile the one in use, the same for as long as these screens are there, but for its name.
 * @param onQuit Back where nothing is left to go up to: on the rail, on the short menu, during the wait.
 * @param onForm leaves for the form of the sources, with the pass that was given from a child's profile and where these screens were left.
 * @param onProfile another profile is to be used, or this one deleted: these screens are then left, for new ones, and the change is made meanwhile.
 * @param isMenuShort they open on a short menu, which Back on the list gives back.
 * @param back they were left for the form of a source to add, which Back left: they open as they were, on the sources in the settings.
 * @param places where these screens are kept for the ones that take their place when the adult channels are locked again: they open on
 *   it, but for what showed an adult channel.
 * @param start the app was just opened, or came back after a long absence: they open on the screen chosen for it, told by [onStarted] once
 *   it is known, which is once for each request; null where they open as usual. A reminder that opens a channel goes before it.
 * @param areTwinsAsked what the household has twice is to open in the place of what shows, told by [onTwinsOpened] once it does.
 */
@Composable
internal fun WatchScreens(
    graph: AppGraph,
    watching: SourceState.Watching,
    profile: ViewerProfile,
    reminded: RemindedScreens,
    onPlaying: (Boolean) -> Unit,
    onQuit: () -> Unit,
    onForm: (FormRequest, PinPass?, WatchPlace) -> Unit,
    onProfile: (ProfileSwitch) -> Unit,
    isMenuShort: Boolean,
    back: WatchPlace? = null,
    onFullScreen: (Boolean) -> Unit = {},
    start: StartRequest? = null,
    onStarted: () -> Unit = {},
    places: PlaceKeeper? = null,
    areTwinsAsked: Boolean = false,
    onTwinsOpened: () -> Unit = {},
) {
    // Taken once: the screens after these open as usual.
    val returned = remember { back }
    val asked = remember { start }
    val language = { graph.language.tag.value ?: Locale.getDefault().toLanguageTag() }
    val kept = remember { places?.take()?.takeIf { asked == null } }
    var read by remember { mutableStateOf<ChannelLists?>(null) }
    var ranking by remember { mutableStateOf<ChannelRanking?>(null) }
    // The source whose ranking that is: each has its own.
    var rankedFor by remember { mutableStateOf<String?>(null) }
    var first by remember { mutableStateOf<Opened?>(null) }
    // Whether there is no list to show now, and the sources that the profile may be shown, null as long as that is not known.
    var isAbsent by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf<Allowed?>(null) }
    val isChild by rememberUpdatedState(profile.isChild)
    // The lists of the other sources are only read once the first one shows, or as soon as what opens may be in one of them.
    val areOthersAsked = remember { MutableStateFlow(returned != null || kept != null || reminded.wanted != null) }
    // Once the list went, null before: what comes after opens as usual, for what these screens were left on was opened already.
    var gone by remember { mutableStateOf<Gone?>(null) }
    val lastPlayed = remember { LastPlayed() }
    // One that is only late leaves the former one there, as for everybody. One that is refused is not to come back as it was, were its source allowed again at once.
    fun leaveWhatIsRefused() {
        val source = read?.sourceId ?: return
        val those = allowed?.takeIf { it.isOfAChild } ?: return
        if (!isChild || !isAbsent || source in those.sources) return
        gone = Gone(isStopped = lastPlayed.live?.played?.sourceId?.let { it !in those.sources } == true)
        read = null
        first = null
    }
    // Nothing is asked of a source for a child until it is known to be allowed: the list there may still be the one of before it was refused, or of when the profile was an adult's. What
    // plays goes on meanwhile.
    val mayAsk = remember<(String) -> Boolean>(graph) { { source -> !graph.isListPerSource || !isChild || allowed?.let { it.isOfAChild && source in it.sources } == true } }
    // Read anew once the profile is a child's: what it was shown as an adult's tells nothing.
    LaunchedEffect(graph, profile.isChild) {
        graph.shownSource().collect { its ->
            allowed = its?.let { Allowed(profile.isChild, it.choices) }
            leaveWhatIsRefused()
        }
    }
    var watched by remember { mutableStateOf<List<Channel>?>(null) }
    var removed by remember { mutableStateOf<Set<Channel>?>(null) }
    // Before the list too: a remote that goes to the column at once opens it on that one.
    var columnOn by remember { mutableStateOf<LastPlaylist?>(null) }
    LaunchedEffect(graph) {
        // While the lists are read: what is to be known of the guides is, by the time a channel would play.
        if (asked != null && !isMenuShort && reminded.wanted == null && graph.startScreen.value in ON_A_CHANNEL) graph.opensOnAChannel() else graph.releaseRefreshes()
        val saved = async { graph.ranking() }
        val history = async { graph.latestWatched(profile.id).first() }
        val place = async { if (asked != null && graph.startScreen.value == StartScreen.WHERE_I_WAS) graph.resumePlace(profile.id) else null }
        launch { watched = history.await() }
        launch { removed = graph.removedFromRecent(profile.id).first() }
        launch { columnOn = LastPlaylist(graph.lastPlaylist(profile.id).first()) }
        graph.channelLists(areOthersAsked).collect { lists ->
            if (lists == null) {
                isAbsent = true
                leaveWhatIsRefused()
                return@collect
            }
            isAbsent = false
            val its = ranking?.takeIf { rankedFor == lists.sourceId } ?: if (lists.sourceId == null) saved.await() else graph.ranking()
            if (first == null) {
                val seen = history.await()
                val found = withContext(Dispatchers.Default) {
                    opening(lists, its, lists.sourceId ?: watching.source.id)?.let { list -> startTarget(graph, asked.takeIf { gone == null }, isMenuShort, reminded, seen, place.await(), lists)?.let { Opened(list, it) } }
                }
                // It opens over the list of its source, which comes next; over the one there is where it may no longer be shown.
                val isElsewhere = found?.target?.sourceId.let { it != null && lists.sourceId != null && it != lists.sourceId }
                if (isElsewhere && graph.chooseSource(checkNotNull(found?.target?.sourceId)).await() == SettingEnd.DONE) return@collect
                val opened = found?.let { if (isElsewhere) Opened(it.list, StartTarget.List) else it }?.let { found ->
                    // Its title is read in the guide: the place kept holds none.
                    val replay = (found.target as? StartTarget.Resume)?.playing?.takeIf { it.replay != null }
                    if (replay == null) found else Opened(found.list, found.target, graph.programme(replay.channel, checkNotNull(replay.replay).start, language())?.title)
                }
                // A channel that plays asks for the connection: the refreshes are held back before the screens that make it ask for anything.
                if (opened?.target?.plays == true) onPlaying(true)
                if (opened != null && asked != null && gone == null) onStarted()
                first = opened
                if (opened == null) areOthersAsked.value = true
            }
            // In one go: the list of a source is not to show in the order of another.
            ranking = its
            rankedFor = lists.sourceId
            read = lists
        }
    }

    val lists = read
    val ranked = ranking
    val opened = first
    val latest = watched
    val left = removed
    val onPlaylist = columnOn
    if (lists == null || ranked == null || opened == null || latest == null || left == null || onPlaylist == null) {
        gone?.let {
            // In one go with the screens that go: what played closed its stream with them.
            SideEffect { onFullScreen(false) }
            LaunchedEffect(it) {
                onPlaying(false)
                if (it.isStopped) graph.passing.emit(Said(Res.string.child_channel_stopped))
            }
        }
        Preparing(onQuit)
    } else {
        FirstScreenShown()
        LaunchedEffect(Unit) {
            // The next frame: this one is then drawn.
            withFrameNanos {}
            areOthersAsked.value = true
        }
        CompositionLocalProvider(LocalRemoteControls provides graph.remote.collectAsState().value) {
            Watching(
                graph, watching, profile, reminded, lists, latest, left, onPlaylist, ranked, opened, onRanking = { ranking = it; graph.chooseRanking(it, lists.sourceId) }, onRankingShared = { ranking = it }, onPlaying, onQuit, onForm, onProfile, isMenuShort,
                returned.takeIf { gone == null }, onFullScreen, kept.takeIf { gone == null }, places, areTwinsAsked, onTwinsOpened, lastPlayed, mayAsk,
            )
            graph.remoteTrouble.collectAsState().value?.let { RemoteTroubleDialog(it, onClose = graph::remoteTroubleTold) }
        }
    }
}

/** The list of a child went with its source, which is refused; [isStopped] when what played was of one that is. */
private class Gone(val isStopped: Boolean)

/** The sources the profile may be shown, read when it was a child's or not. */
private class Allowed(val isOfAChild: Boolean, val sources: List<String>)

/** What plays, or played until the screens went. */
private class LastPlayed {
    var live: LiveState<Channel>? = null
}

/** The playlist watched last, null for none, once that is known. */
private class LastPlaylist(val id: String?)

/** Where the list first opens, and what is over it or in place of it, from the start. */
private class Opened(val list: ChannelListState<Channel>, val target: StartTarget, val replayTitle: String? = null)

/**
 * What opens first. Nothing but the list where this is not the opening of the app, with a short menu, and over a reminder that opens a
 * channel. Null while the channels watched may be in a list that is about to be made again: it is waited for.
 */
private fun startTarget(
    graph: AppGraph,
    asked: StartRequest?,
    isMenuShort: Boolean,
    reminded: RemindedScreens,
    seen: List<Channel>,
    place: ResumePlace?,
    lists: ChannelLists,
): StartTarget? {
    if (asked == null || isMenuShort || reminded.wanted != null) return StartTarget.List
    val choice = graph.startScreen.value
    if (!lists.isCurrent && (seen.isNotEmpty() || place != null) && choice != StartScreen.LIST) return null
    val canLeaveLive = graph.remote.value.mapping.leadsOutOfLive()
    if (choice == StartScreen.WHERE_I_WAS && place != null) {
        val now = graph.clock.now()
        val replayable = { channel: Channel, slot: ReplaySlot ->
            lists.everywhere[channel]?.let { canReplay(slot.start, slot.end, replayFrom(it.hasReplay, it.replayDays, now), now) } == true
        }
        // With no key out of the picture, a channel on the whole screen would lock the viewer in.
        return (place.target(lists.everywhere.keys, replayable, lists::isAwaited) ?: return null).takeUnless { !canLeaveLive && (it as? StartTarget.Resume)?.screen == ResumeScreen.PICTURE } ?: StartTarget.List
    }
    // The guide is that of the source chosen: another channel does not change it.
    return if (choice == StartScreen.GUIDE) choice.target(seen, lists.channels.keys, canLeaveLive) else choice.target(seen, lists.everywhere.keys, canLeaveLive, lists::isAwaited)
}

/** The choices that may open the app on something that plays. */
private val ON_A_CHANNEL = setOf(StartScreen.LAST_CHANNEL, StartScreen.WHERE_I_WAS)

/** Whether something plays at once on what opens. */
private val StartTarget.plays: Boolean get() = this is StartTarget.Live || (this is StartTarget.Resume && playing != null)

/** Where the list first opens, null as long as [lists] are those from before the source [sourceId] was imported. */
private fun opening(lists: ChannelLists, ranking: ChannelRanking, sourceId: String): ChannelListState<Channel>? {
    val (group, channel) = lists.of(ranking).firstOf(sourceId) ?: (null to null)
    if (channel?.sourceId != sourceId && !lists.isCurrent) return null
    return ChannelListState(ranking, ChannelListFocus.CHANNELS, channel, group)
}

/** This place of the list in [lists] and in [ranking], which are those of another source than the one it was left in, maybe. */
private fun ChannelListState<Channel>.over(lists: ChannelLists, ranking: ChannelRanking): ChannelListState<Channel> {
    val source = lists.sourceId
    val isElsewhere = source != null && channel != null && channel.sourceId != source && group?.let(lists::playlistOf) == null
    if (isElsewhere) return lists.of(ranking).firstOf(source).let { ChannelListState(ranking, ChannelListFocus.CHANNELS, it?.second, it?.first) }
    return if (this.ranking == ranking) this else ChannelListState(ranking, ChannelListFocus.CHANNELS, channel)
}

@Composable
private fun Watching(
    graph: AppGraph,
    watching: SourceState.Watching,
    profile: ViewerProfile,
    reminded: RemindedScreens,
    read: ChannelLists,
    watched: List<Channel>,
    removedFromRecent: Set<Channel>,
    playlistWatched: LastPlaylist,
    ranking: ChannelRanking,
    first: Opened,
    onRanking: (ChannelRanking) -> Unit,
    onRankingShared: (ChannelRanking) -> Unit,
    onPlaying: (Boolean) -> Unit,
    onQuit: () -> Unit,
    onForm: (FormRequest, PinPass?, WatchPlace) -> Unit,
    onProfile: (ProfileSwitch) -> Unit,
    isMenuShort: Boolean,
    returned: WatchPlace?,
    onFullScreen: (Boolean) -> Unit,
    kept: KeptPlace?,
    places: PlaceKeeper?,
    areTwinsAsked: Boolean,
    onTwinsOpened: () -> Unit,
    lastPlayed: LastPlayed,
    mayAsk: (sourceId: String) -> Boolean,
) {
    val reminders = remember(graph, profile.id) { graph.reminders(profile.id) }
    val short = remember(graph, watching) { graph.shortGuides(watching.playbacks, mayAsk) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(short, lifecycle) { lifecycle.inFront().collectLatest { if (it) short.whileShown() } }
    // What played when the form was asked for plays again, as it was, unless it left the list meanwhile.
    val restored = remember { kept?.within(read.channels, first.list, read.everywhere) }
    var live by remember {
        mutableStateOf(
            returned?.playing?.within(read.everywhere)?.let { MutableStateFlow(it) }
                // Under the movies that open again: it plays once they are gone.
                ?: restored?.playing?.takeIf { restored?.movies == null }?.let { MutableStateFlow(it) }
                ?: (first.target as? StartTarget.Live)?.let { MutableStateFlow(openLive(it.channel)) }
                ?: (first.target as? StartTarget.Resume)?.playing?.let { MutableStateFlow(it.opened(first.replayTitle)) },
        )
    }
    val resumed = first.target as? StartTarget.Resume
    // In one go with the screen that plays, as [play] does: the refreshes are to be held back before it asks for anything. What opens on
    // a channel was told already, before these screens were made.
    if (returned?.playing != null || restored?.playing != null) LaunchedEffect(Unit) { if (live != null) onPlaying(true) }
    val backGuide = remember { returned?.guide?.takeIf { it.channel == null || it.channel in read.channels } }
    // Where the list is open, null over a channel that has the screen to itself.
    var list by remember {
        mutableStateOf<ChannelListState<Channel>?>(
            if (returned != null) returned.list ?: first.list.takeIf { backGuide == null && returned.search == null && returned.movies == null } else if (restored != null) restored.list else when {
                first.target is StartTarget.Live || resumed?.screen == ResumeScreen.PICTURE -> null
                resumed?.screen == ResumeScreen.LIST -> ChannelListState(ranking, ChannelListFocus.CHANNELS, resumed.line, resumed.lineGroup)
                else -> first.list
            },
        )
    }
    // What the guide was opened on, null without it. It is over the list too, which is then as it was.
    var guide by remember {
        mutableStateOf(
            restored?.guide ?: backGuide ?: resumed?.takeIf { it.screen == ResumeScreen.GUIDE }?.let { GuidePlace(it.line, it.lineGroup) } ?: (first.target as? StartTarget.Guide)?.let { on -> if (on.channel != null) GuidePlace(on.channel, null) else GuidePlace(first.list.channel, first.list.group) },
        )
    }
    // Over any of them: the list is then as it was, the guide opens again on the line it was on.
    var isSearching by remember { mutableStateOf(returned?.search != null) }
    var profiles by remember { mutableStateOf<OpenProfiles?>(null) }
    // Over the screen they were opened from, which stays as it is under them.
    var areSettingsOpen by remember { mutableStateOf(returned != null) }
    val settingsPlace = remember { SettingsPlace() }
    // Over the settings, which they give back.
    var sources by remember { mutableStateOf(returned?.let { OpenSources(it.pass) }) }
    var isBackFromSources by remember { mutableStateOf(false) }
    var isBackFromForm by remember { mutableStateOf(returned != null) }
    // Over any of them, which stays as it is under it, on the entry of that screen.
    var isRailOpen by remember { mutableStateOf(false) }
    // Where the short menu is open, over the list too; null without it.
    var menu by remember { mutableStateOf(ShortMenuEntry.WATCH.takeIf { isMenuShort }) }
    // Whether the guide was left for the whole screen: Back there opens it again.
    var isFromGuide by remember { mutableStateOf(false) }
    // What played before the movies or the series, once they were left for the search: it plays again when the viewer goes back to the TV, not
    // under a screen that was not opened from it.
    var waiting by remember { mutableStateOf(returned?.takeIf { it.movies == null }?.waiting) }
    // The movies or the series, over everything: the live that played before them is closed, and opened again as they leave for the TV.
    val keptMovies = restored?.movies ?: returned?.movies
    val lastMovies = remember(watching.source.id, profile.id) { keptMovies?.takeIf { !it.areSeries }.let { LastCategory(it?.category, it?.playing) } }
    val lastSeries = remember(watching.source.id, profile.id) { LastCategory(keptMovies?.takeIf { it.areSeries }?.category) }
    var movies by remember {
        mutableStateOf(keptMovies?.let { MoviesOpened(if (returned != null) returned.waiting?.within(read.everywhere) else restored?.playing, if (it.areSeries) OpenTitles(RailEntry.SERIES, MoviesPlace(lastSeries)) else OpenTitles(RailEntry.MOVIES, MoviesPlace(lastMovies))) })
    }
    // Each time it opens, it is a new one; a movie found there gives it back as it was.
    val backSearch = remember { listOfNotNull(returned?.search).toMutableList() }
    val searchPlace = remember(isSearching) { backSearch.removeFirstOrNull() ?: SearchPlace() }
    var isWatchingMovie by remember { mutableStateOf(false) }
    val playing = live
    // Each source has its own list and its own ranking: once another one shows, it opens on its first channel.
    val open = remember(list, ranking, read.sourceId) { list?.over(read, ranking) }
    val openGuide = guide
    // The same lists for as long as the order of the channels watched last is kept: the screens keep what they made of them.
    val order = remember { RecentOrder(watched) }
    val latest by remember(graph, profile.id) { graph.latestWatched(profile.id) }.collectAsState(watched)
    val removed by remember(graph, profile.id) { graph.removedFromRecent(profile.id) }.collectAsState(removedFromRecent)
    val recent = order.at(isBrowsing = open != null || openGuide != null, latest, removed)
    val lists = remember(read, recent) { ListSections.traced(ListSections.RECENT) { read.withRecent(recent) } }
    // On the row the zap is at: it may be one of several of that channel.
    val openOn = { on: LiveState<Channel> -> list = ChannelListState(ranking, ChannelListFocus.CHANNELS, on.channel, on.group) }
    // On the group of the channel, or on its country folded: the rail is one more Back from there.
    val openOnTheColumn = { on: LiveState<Channel> ->
        list = ChannelListState(ranking, ChannelListFocus.CHANNELS, on.channel, on.group).intoTheColumn(lists.shown(ranking).groups)
    }

    val positions = remember(graph) { PositionSink(graph.elapsed, graph::keepPosition) }
    // Where the cursors are: the screens that hold them tell it, nothing here is composed again for it.
    val cursors = remember { Cursors() }
    LaunchedEffect(open == null) { if (open == null) cursors.list.value = null }
    LaunchedEffect(openGuide == null) { if (openGuide == null) cursors.guide.value = null }
    val inView = {
        val on = open?.let { cursors.list.value ?: it }
        val over = openGuide?.let { place -> cursors.guide.value?.let { GuidePlace(it.first, it.second) } ?: place }
        on to over
    }
    // Under the settings, the list and the guide go on in the new ranking, on their channel.
    val rankedAgain = { its: ChannelRanking ->
        guide = inView().second?.let { if (it.channel == null) it else GuidePlace(it.channel, null) }
        cursors.guide.value = null
        cursors.list.value = null
        list = open?.let { if (it.ranking == its) it else ChannelListState(its, ChannelListFocus.CHANNELS, it.channel) }
    }
    // A movie the search found goes with the search, which is not kept: what was before it comes back.
    val watchPlace = {
        val (on, over) = inView()
        val titles = movies?.titles?.let { KeptMovies(it.place.last.category, it.place.last.playing, areSeries = it.entry == RailEntry.SERIES) }
        WatchPlace(on, playing?.value, sources?.pass, waiting ?: movies?.before, over, titles, searchPlace.takeIf { isSearching })
    }
    SideEffect { places?.reader = { inView().let { (on, over) -> KeptPlace(on, over, playing?.value?.goingOnFrom(positions.seen()) ?: movies?.before, movies?.titles?.let { KeptMovies(it.place.last.category, it.place.last.playing, areSeries = it.entry == RailEntry.SERIES) }) } } }
    // What takes the whole screen for the settings; their panel leaves the picture where it is.
    val isSettingsPage = { areSettingsOpen && (sources != null || settingsPlace.isPage) }
    val inset = if (isSearching || isSettingsPage() || openGuide != null) GUIDE_INSET else LIST_INSET.takeIf { open != null }
    val isFullScreen = playing != null && inset == null
    SideEffect { onFullScreen(isFullScreen || isWatchingMovie) }
    if (playing != null) {
        LiveScreen(
            lists, ranking, playing, remember(graph, watching, short, profile.id, reminded) { liveSource(graph, watching, short, profile, reminded, positions, mayAsk) },
            onList = { openOn(playing.value) },
            onLeave = {
                // In a window, the screen over it stays as it is: only the window goes empty.
                if (isFullScreen) openOn(playing.value)
                live = null
                onPlaying(false)
            },
            inset = inset,
            onGuide = { guide = GuidePlace(playing.value.channel, playing.value.group) },
            isReminded = reminded.isTelling,
            onProgramme = { guide = GuidePlace(playing.value.channel, playing.value.group, opensSheet = true) },
            onSearch = { isSearching = true },
            onProfiles = { profiles = OpenProfiles.CARDS },
            onBack = {
                // Back to the guide it was left from, the list under it as it was; otherwise to the column, near the rail.
                if (isFromGuide) {
                    openOn(playing.value)
                    guide = GuidePlace(playing.value.channel, playing.value.group)
                } else {
                    openOnTheColumn(playing.value)
                }
            },
        )
    }
    // Where the viewer is, kept for the next time when the app opens there; what is over the screens is not: the one under it comes back.
    val choice by graph.startScreen.collectAsState()
    val playingNow = playing?.collectAsState()?.value
    SideEffect { lastPlayed.live = playingNow }
    // What is only hidden since plays on until it is left. A source that a parent refused is not to be seen any longer.
    val isRefused = profile.isChild && playingNow != null && !lists.mayShow(playingNow.channel.sourceId)
    val isStandInRefused = profile.isChild && !isRefused && playingNow?.variant?.let { lists.mayShow(it.sourceId) } == false
    LaunchedEffect(isRefused, isStandInRefused) {
        if (isRefused && playing != null) {
            if (isFullScreen) openOn(playing.value)
            live = null
            onPlaying(false)
            graph.passing.emit(Said(Res.string.child_channel_stopped))
        }
        if (isStandInRefused) playing?.update { it.withoutVariant() }
    }
    val isOver = isSearching || areSettingsOpen || movies != null || profiles != null || menu != null
    if (choice == StartScreen.WHERE_I_WAS && !isOver) {
        LaunchedEffect(profile.id, open == null, openGuide == null, playingNow) {
            // At once for what changed, then for the line the cursor moves to, once it stays a moment.
            fun keep() = inView().let { (on, over) -> placeOf(profile.id, on, over, playingNow)?.let(graph::keepPlace) }
            keep()
            combine(cursors.list, cursors.guide) { _, _ -> Unit }.drop(1).collectLatest {
                delay(CURSOR_STAYS)
                keep()
            }
        }
    }
    playingNow?.group?.let(EffectivePlaylist::idOf)?.let { playlist -> LaunchedEffect(profile.id, playlist) { graph.playlistWatched(profile.id, playlist) } }
    val lastPlaylist by remember(graph, profile.id) { graph.lastPlaylist(profile.id) }.collectAsState(playlistWatched.id)
    val same by remember(graph) { graph.variants() }.collectAsState(null)
    // What the window shows: OK on it again gives it the whole screen. A quality put apart since is no longer its line, which OK then plays.
    val shown = playing?.collectAsState()?.value?.let { on ->
        InsetShows(on.played.takeIf { !lists.mayPlay(on.channel, it, same) } ?: on.channel, on.replay?.slot?.start?.toEpochMilliseconds())
    }
    // The window shows it, the screen over it stays. The one before is closed first: one stream at a time.
    val playHere = { wanted: LiveState<Channel> ->
        waiting = null
        if (playing == null) {
            live = MutableStateFlow(wanted)
            // In one go with the screen that plays: the refreshes are to be held back before it asks for anything.
            onPlaying(true)
        } else {
            // The line playing, asked for again, keeps the quality chosen: nothing is closed nor asked.
            playing.value = wanted.reopenedFrom(playing.value) { lists.mayPlay(wanted.channel, it, same) }
        }
    }
    // One stream at a time: the live goes before the movies open, and comes back after they are gone.
    val openMovies = { entry: RailEntry ->
        if (!profile.isShownNoMovie()) {
            // From the movies to the series, it is still what played before the first of them.
            movies = MoviesOpened(playing?.value?.goingOnFrom(positions.seen()) ?: movies?.before ?: waiting, OpenTitles(entry, MoviesPlace(if (entry == RailEntry.SERIES) lastSeries else lastMovies)))
            waiting = null
            live = null
            onPlaying(false)
        }
    }
    // The same for a movie found by the search, which plays at once: the refreshes are held back all along. Played again, what was before it stays.
    val startFoundMovie = {
        if (movies == null) movies = MoviesOpened(playing?.value?.goingOnFrom(positions.seen()), titles = null)
        live = null
        onPlaying(true)
    }
    // The page of a series is about its episodes, which its provider is asked for: the live is closed as over the movies, and comes back with the search.
    val openFoundSeries = {
        if (movies == null) movies = MoviesOpened(playing?.value?.goingOnFrom(positions.seen()), titles = null)
        live = null
        onPlaying(false)
    }
    // A movie or a series the search found gives the search back as it was, what played beside it included.
    val closeFound = {
        val opened = movies
        movies = null
        isWatchingMovie = false
        // The live that comes back plays again: what plays holds the refreshes back.
        opened?.before?.let { live = MutableStateFlow(it); onPlaying(true) }
    }
    // The same player: nothing is asked for again. It is in [group] from there on, which the zap goes round; null leaves it in its own.
    val fullScreen = { group: String? ->
        isFromGuide = guide != null
        list = null
        guide = null
        menu = null
        isRailOpen = false
        if (playing != null) playing.value = playing.value.let { it.copy(bannerVisible = true, group = group ?: it.group) }
    }
    // All that is over what plays, wherever it was opened from: Back from the whole screen then opens no guide again.
    val closeAll = {
        isFromGuide = false
        list = null
        guide = null
        isSearching = false
        profiles = null
        areSettingsOpen = false
        sources = null
        menu = null
        // Its stream is closed as it goes, and the live waits for that.
        movies = null
        waiting = null
        isRailOpen = false
    }
    val play = { wanted: LiveState<Channel> ->
        playHere(wanted)
        closeAll()
    }
    ToLive { fromDialog ->
        val isCovered = !isFullScreen || menu != null
        val before = movies?.before ?: waiting?.takeIf { playing == null }?.within(read.everywhere)
        when {
            // Out of the movies, or of what was opened from them, to the live that played before.
            before != null -> {
                isWatchingMovie = false
                play(before)
                true
            }
            playing == null -> false
            !isCovered && !fromDialog -> false
            else -> {
                closeAll()
                // The same player here too.
                if (isCovered) playing.value = playing.value.copy(bannerVisible = true)
                true
            }
        }
    }
    val screen = movies?.titles?.entry ?: when {
        isSearching -> RailEntry.SEARCH
        else -> RailEntry.TV
    }
    val railEntries = remember(profile.isShownNoMovie()) { if (profile.isShownNoMovie()) RailEntry.entries - RailEntry.MOVIES - RailEntry.SERIES else RailEntry.entries }
    val hasRemote = !isRailOpen && !areSettingsOpen
    // Under the rail and the settings, what reads the screen finds nothing. Under a page of the settings, it is not drawn, and is as it was once that closes;
    // under any of them, the remote does not come up on it, even where what is over it lets go of it for a moment.
    val covered by rememberUpdatedState(isSettingsPage)
    val underThem = remember {
        Modifier.drawWithContent { if (!covered()) drawContent() }.focusProperties { onEnter = { if (areSettingsOpen) cancelFocusChange() } }.focusGroup()
    }
    val under = (if (hasRemote) Modifier else Modifier.clearAndSetSemantics {}).then(underThem)
    // What is under the settings that were not opened from it, or that may no longer be: the list, without what played before the movies, which waits for them to close.
    val listUnderSettings = {
        if (movies != null) {
            waiting = movies?.before ?: waiting
            movies = null
            isWatchingMovie = false
            onPlaying(false)
        }
        isFromGuide = false
        guide = null
        isSearching = false
        if (list == null) list = (playing?.value ?: waiting?.within(read.everywhere))?.let { ChannelListState(ranking, ChannelListFocus.CHANNELS, it.channel, it.group) } ?: first.list
    }
    val closeSettings = {
        areSettingsOpen = false
        if (movies == null && !isSearching && guide == null) waiting?.within(read.everywhere)?.let {
            playHere(it)
            openOn(it)
        }
    }
    // One screen in the place of another: none is left under it to come back to. What plays plays on, but under the movies: what they stopped waits for the TV.
    val openFromRail = { entry: RailEntry ->
        when {
            // Over the rail, which it gives back.
            entry == RailEntry.PROFILE -> profiles = OpenProfiles.CARDS
            // Over the screen, which they give back.
            entry == RailEntry.SETTINGS -> {
                isBackFromSources = false
                sources = null
                areSettingsOpen = true
                isRailOpen = false
            }
            // It is there as it was left.
            entry == screen && !(entry == RailEntry.TV && openGuide != null) -> isRailOpen = false
            else -> {
                val opensTitles = entry == RailEntry.MOVIES || entry == RailEntry.SERIES
                if (!opensTitles && movies != null) {
                    waiting = movies?.before ?: waiting
                    movies = null
                    isWatchingMovie = false
                    onPlaying(false)
                }
                if (entry == RailEntry.TV) {
                    // The channel may have left the list meanwhile.
                    val on = playing?.value ?: waiting?.within(read.everywhere)?.also(playHere)
                    waiting = null
                    if (on != null) openOn(on)
                    else {
                        val last = open ?: openGuide?.channel?.let { ChannelListState(ranking, ChannelListFocus.CHANNELS, it, openGuide.group) } ?: first.list
                        // Its group is one of its ranking, which may have changed since.
                        list = if (last.ranking == ranking) last.copy(focus = ChannelListFocus.CHANNELS) else ChannelListState(ranking, ChannelListFocus.CHANNELS, last.channel)
                    }
                }
                isFromGuide = false
                guide = null
                isSearching = entry == RailEntry.SEARCH
                if (opensTitles) openMovies(entry)
                isRailOpen = false
            }
        }
    }
    // Made a child's elsewhere, the profile is shown them no more: what played before them is back, as from the rail.
    LaunchedEffect(profile.isShownNoMovie()) { if (profile.isShownNoMovie() && movies != null) { if (areSettingsOpen) listUnderSettings() else openFromRail(RailEntry.TV) } }
    // Whatever was there is left: a movie may be playing.
    LaunchedEffect(areTwinsAsked) {
        if (!areTwinsAsked) return@LaunchedEffect
        profiles = null
        menu = null
        listUnderSettings()
        areSettingsOpen = true
        isBackFromSources = false
        sources = OpenSources(pass = null, areTwinsOpen = true)
        isBackFromForm = false
        isRailOpen = false
        onTwinsOpened()
    }
    // While one plays, the list and the guide are on it.
    val columnPlaylist = lastPlaylist?.takeIf { playing == null }?.let(EffectivePlaylist::keyOf)
    SideEffect { reminded.lists = lists }
    // Paused, nobody watches it.
    LaunchedEffect(playing) {
        if (playing == null) reminded.live = null
        else playing.collect { screen -> reminded.live = screen.channel.takeIf { screen.replay == null && !screen.paused } }
    }
    DisposableEffect(reminded) {
        onDispose {
            reminded.lists = null
            reminded.live = null
        }
    }
    val isWantedAwaited = reminded.wanted?.let(lists::awaits) == true
    LaunchedEffect(reminded.wanted, isWantedAwaited) {
        // It plays once the list of its source is there.
        if (isWantedAwaited) return@LaunchedEffect
        // Locked or refused since it was answered, it is no longer to play.
        val line = reminded.wanted?.let(lists::lineAnywhere)
        reminded.wanted = null
        if (line == null) return@LaunchedEffect
        play(openLive(line))
        // It was said yes to: its source is the one chosen from then on, as at the start.
        if (lists.sourceId != null && line.sourceId != lists.sourceId) graph.chooseSource(line.sourceId)
    }
    // As long as the search, the page of a movie or of a series included. A short menu leads neither to the movies nor to the series: the search under it does not either.
    val searched = remember(graph, reminders, watching, profile, isMenuShort, searchPlace) { if (isMenuShort) searchSource(graph, profile.id, reminders, MovieSearch.None, MovieSearch.None) else searchSource(graph, profile.id, reminders, movieSearch(graph, watching, profile), seriesSearch(graph, watching, profile)) }
    val foundMovie = searchPlace.movie?.takeIf { isSearching && !profile.isShownNoMovie() }
    val foundSeries = searchPlace.series?.takeIf { isSearching && !profile.isShownNoMovie() }
    val titles = movies?.titles
    // The live that takes the place of a movie has said that it plays, before the movie is gone.
    val onMoviePlaying = { plays: Boolean -> isWatchingMovie = plays; onPlaying(plays || live != null) }
    if (titles != null && profile.isShownNoMovie()) {
        // Nothing until they are left, at once: the list under them, shown too early, would keep the remote where the rail was opened from.
    } else if (titles != null && titles.entry == RailEntry.SERIES) {
        val uncategorised = stringResource(Res.string.movies_uncategorised)
        SeriesHost(
            remember(graph, watching, profile, uncategorised) { seriesTitles(graph, watching, profile, uncategorised) },
            graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            titles.place,
            onTop = { isRailOpen = true },
            onPlaying = onMoviePlaying,
            modifier = under,
            hasRemote = hasRemote,
        )
    } else if (titles != null) {
        val uncategorised = stringResource(Res.string.movies_uncategorised)
        MoviesHost(
            remember(graph, watching, profile, uncategorised) { moviesSource(graph, watching, profile, uncategorised) },
            graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            titles.place,
            onTop = { isRailOpen = true },
            onPlaying = onMoviePlaying,
            modifier = under,
            hasRemote = hasRemote,
        )
    } else if (foundMovie != null) {
        val uncategorised = stringResource(Res.string.movies_uncategorised)
        FoundMovieHost(
            remember(graph, watching, profile, uncategorised) { moviesSource(graph, watching, profile, uncategorised) },
            foundMovie,
            graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onBack = {
                searchPlace.movie = null
                closeFound()
            },
            onStart = startFoundMovie,
            onPlaying = onMoviePlaying,
            inset = GUIDE_INSET.takeIf { playing != null },
        )
    } else if (foundSeries != null) {
        val uncategorised = stringResource(Res.string.movies_uncategorised)
        FoundSeriesHost(
            remember(graph, watching, profile, uncategorised) { seriesTitles(graph, watching, profile, uncategorised) },
            foundSeries,
            graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onBack = {
                searchPlace.series = null
                closeFound()
            },
            onPlaying = onMoviePlaying,
        )
    } else if (isSearching) OverList(lists.sourceId) {
        SearchScreen(
            lists, ranking, searched,
            // The short menu is no band: it is a screen of its own, before the search.
            band = { level -> if (isMenuShort) ScreenBand {} else RestingRail(RailEntry.SEARCH, profileDisplayName(profile.name), level, railEntries) },
            onPlay = { channel -> play(openLive(channel, lists.onlyPlaylistOf(channel)?.key)) },
            onReplay = { channel, programme -> play(openReplay(channel, programme.replay(), lists.onlyPlaylistOf(channel)?.key)) },
            // The short menu stands for the rail.
            onTop = { if (isMenuShort) isSearching = false else isRailOpen = true },
            modifier = under,
            inset = GUIDE_INSET.takeIf { playing != null },
            hasRemote = hasRemote,
            place = searchPlace,
            onMovie = { searchPlace.movie = it },
            onMovies = { openFromRail(RailEntry.MOVIES) },
            // What was found before the profile was made a child's shows for a moment still.
            onSeries = {
                if (!profile.isShownNoMovie()) {
                    openFoundSeries()
                    searchPlace.series = it
                }
            },
            onAllSeries = { openFromRail(RailEntry.SERIES) },
        )
    } else if (openGuide != null) OverList(lists.sourceId) { key(ranking) {
        GuideScreen(
            lists, ranking, openGuide.channel, openGuide.group, remember(graph, reminders) { guideSource(graph, reminders) },
            opensSheet = openGuide.opensSheet,
            onSheetBack = if (openGuide.opensSheet) ({ guide = null }) else null,
            onPlay = { channel, group -> playHere(openLive(channel, group)) },
            onReplay = { channel, group, programme -> playHere(openReplay(channel, programme.replay(), group)) },
            onAt = { channel, group -> cursors.guide.value = channel to group },
            onTop = { if (isMenuShort) guide = null else isRailOpen = true },
            modifier = under,
            inset = GUIDE_INSET,
            onSearch = { channel, group ->
                guide = GuidePlace(channel, group)
                isSearching = true
            },
            onProfiles = { profiles = OpenProfiles.CARDS },
            shown = shown,
            onFullScreen = fullScreen,
            isWindowEmpty = playing == null,
            hasRemote = hasRemote,
            isUnderPanel = areSettingsOpen,
            lastPlaylist = columnPlaylist,
        )
    } } else if (menu != null) {
        ShortMenuScreen(
            menu ?: ShortMenuEntry.WATCH, graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onOpen = { entry ->
                menu = entry.takeIf { it != ShortMenuEntry.WATCH }
                when (entry) {
                    ShortMenuEntry.WATCH -> Unit
                    ShortMenuEntry.GUIDE -> guide = GuidePlace(open?.channel, open?.group)
                    ShortMenuEntry.SEARCH -> isSearching = true
                    ShortMenuEntry.PROFILES -> profiles = OpenProfiles.CARDS
                }
            },
            onClose = onQuit,
        )
    } else if (open != null) OverList(lists.sourceId) { key(ranking) {
        val close = { at: ChannelListState<Channel> ->
            when {
                playing != null -> fullScreen(null)
                isMenuShort -> {
                    list = at.copy(focus = ChannelListFocus.CHANNELS)
                    menu = ShortMenuEntry.WATCH
                }
                else -> onQuit()
            }
        }
        ChannelListScreen(
            lists, open, remember(graph, short, reminders) { listSource(graph, short, reminders) },
            onPlay = { channel, group -> playHere(openLive(channel, group)) },
            onAt = { cursors.list.value = it },
            onClose = close,
            modifier = under,
            skipped = watching.skipped,
            onReplay = { channel, group, programme -> playHere(openReplay(channel, programme.replay(), group)) },
            inset = LIST_INSET,
            onGuide = { at ->
                list = at
                guide = playing?.value?.let { GuidePlace(it.channel, it.group) } ?: GuidePlace(at.channel, at.group)
            },
            onSearch = { at ->
                list = at
                isSearching = true
            },
            onProfiles = { profiles = OpenProfiles.CARDS },
            onTop = { at ->
                if (isMenuShort) {
                    close(at)
                } else {
                    list = at
                    isRailOpen = true
                }
            },
            hasRemote = hasRemote,
            shown = shown,
            onFullScreen = fullScreen,
            isWindowEmpty = playing == null,
            lastPlaylist = columnPlaylist,
        )
    } }
    if (areSettingsOpen && sources != null) {
        // Nothing of the screen under them is to be touched.
        Spacer(Modifier.fillMaxSize().touched {})
        SourcesScreen(
            graph.sourceManager, graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onForm = { onForm(it, sources?.pass, watchPlace()) },
            onClose = { sources = null; isBackFromSources = true },
            pass = sources?.pass,
            inset = GUIDE_INSET.takeIf { playing != null },
            startsOnAdd = isBackFromForm,
            more = graph.twins,
            startsOnMore = sources?.areTwinsOpen == true,
            onStop = { stopped ->
                if (playing != null && playing.value.channel.sourceId in stopped) {
                    // Its player goes with the window, at the next frame only: set aside and free again before that, it would ask for the channel once more.
                    playing.update { it.copy(paused = true) }
                    live = null
                    onPlaying(false)
                }
            },
        )
    } else if (areSettingsOpen) OverList(lists.sourceId) {
        SettingsScreen(
            remember(graph, reminders) { settingsSource(graph, profile.id, reminders) },
            profile = profileDisplayName(profile.name),
            onProfiles = { profiles = OpenProfiles.MANAGED },
            isChild = profile.isChild,
            onSources = {
                sources = OpenSources(it)
                isBackFromForm = false
            },
            isBackFromSources = isBackFromSources,
            lists = lists,
            ranking = ranking,
            onRankingShared = { shared ->
                rankedAgain(shared)
                onRankingShared(shared)
            },
            onRanking = { chosen ->
                rankedAgain(chosen)
                onRanking(chosen)
            },
            level = graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onTop = closeSettings,
            inset = GUIDE_INSET.takeIf { playing != null },
            place = settingsPlace,
        )
    }
    if (isRailOpen) {
        MainRail(
            screen, profileDisplayName(profile.name), graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onOpen = openFromRail, onScreen = { isRailOpen = false }, onQuit,
            entries = railEntries,
            isInBand = screen != RailEntry.PROFILE,
            // Under the summary of the guide, where its help is, not over its last line. The cards of the profiles say theirs at the same place.
            showsHelp = !(screen == RailEntry.TV && openGuide != null) && profiles != OpenProfiles.CARDS,
        )
    }
    profiles?.let { opened ->
        val source = remember(graph, profile.id) {
            ProfilesSource(
                graph.profiles(), graph::createProfile, graph::renameProfile, graph::deleteProfile, graph::pin, createPin = { pin, passes -> graph.createPin(profile.id, pin, passes) },
                graph::setPin, graph::clearPin, graph::capRating,
            )
        }
        val use = { id: String, pass: PinPass? -> onProfile(ProfileSwitch(Res.string.profiles_not_changed) { graph.useProfile(id, pass) }) }
        when (opened) {
            OpenProfiles.CARDS -> ProfileChooser(profile, source, use, onManage = { profiles = OpenProfiles.MANAGED }, onClose = { profiles = null })
            OpenProfiles.MANAGED -> ProfilesDialog(
                profile, source,
                showsAdults = graph.adults.collectAsState().value != null,
                onAdults = { pass -> if (pass != null) graph.showAdults(pass) else graph.hideAdults() },
                onUse = use,
                onDelete = { passes -> onProfile(ProfileSwitch(Res.string.profiles_not_deleted) { graph.deleteProfile(profile.id, passes) }) },
                onClose = { profiles = null },
            )
        }
    }
}

/** What of the profiles is over the screens: the cards that change of one, or all that is done with them. */
private enum class OpenProfiles { CARDS, MANAGED }

/** What a long Back does as long as these screens are there: [onLongBack], told whether it closed a dialog, returns false where the app is to ask whether to leave it. */
@Composable
private fun ToLive(onLongBack: (fromDialog: Boolean) -> Boolean) {
    val longBack = LocalLongBack.current ?: return
    val current by rememberUpdatedState(onLongBack)
    DisposableEffect(longBack) {
        val toLive = { fromDialog: Boolean -> current(fromDialog) }
        longBack.toLive = toLive
        onDispose { if (longBack.toLive === toLive) longBack.toLive = null }
    }
}

/**
 * Where the screens were left for the form of a source: the [list], what was [playing] under it, the [pass] of a child's profile that opened the sources, and what is
 * [waiting] for the viewer to go back to the TV. Over the list, the [guide], the [movies] or the series, or the [search], when the settings were opened from there.
 */
internal class WatchPlace(
    val list: ChannelListState<Channel>?,
    val playing: LiveState<Channel>?,
    val pass: PinPass?,
    val waiting: LiveState<Channel>?,
    val guide: GuidePlace? = null,
    val movies: KeptMovies? = null,
    val search: SearchPlace? = null,
)

/** The movies or the series are open, as [titles] tells, or, without them, a movie the search found played, or a series it found was opened; [before] is what played under them, to play again when they are left. */
private class MoviesOpened(val before: LiveState<Channel>?, val titles: OpenTitles?)

/** The movies, or the series, as [entry] tells, open at their [place]. */
private class OpenTitles(val entry: RailEntry, val place: MoviesPlace)

/** The sources are open, with the [pass] of a child's profile. */
private class OpenSources(val pass: PinPass?, val areTwinsOpen: Boolean = false)

/** Where the viewer is, null where nothing says it. Nothing of it but the keys of the channels, never a title nor an address. */
private fun placeOf(profile: String, list: ChannelListState<Channel>?, guide: GuidePlace?, playing: LiveState<Channel>?): ResumePlace? {
    val on = playing?.let { ResumeLine(it.channel.sourceId, it.channel.key, it.group) }
    val replay = playing?.replay?.let { ResumeReplay(it.slot.start.toEpochMilliseconds(), it.slot.end.toEpochMilliseconds()) }
    return when {
        guide?.channel != null -> ResumePlace(profile, ResumeScreen.GUIDE, ResumeLine(guide.channel.sourceId, guide.channel.key, guide.group), on, replay)
        list?.channel != null -> ResumePlace(profile, ResumeScreen.LIST, ResumeLine(list.channel.sourceId, list.channel.key, list.group), on, replay)
        list == null && guide == null && on != null -> ResumePlace(profile, ResumeScreen.PICTURE, null, on, replay)
        else -> null
    }
}

/** The state the live screen opens on for what played where the viewer was. */
private fun ResumedPlaying.opened(title: String?): LiveState<Channel> {
    val live = openLive(channel, group)
    return replay?.let { slot -> live.copy(replay = LiveReplay(slot, title, position)) } ?: live
}

/** Where the cursor is on the list and on the guide, when they are open. */
private class Cursors {
    val list = MutableStateFlow<ChannelListState<Channel>?>(null)
    val guide = MutableStateFlow<Pair<Channel?, String?>?>(null)
}

/** How long the cursor stays on a line for it to be kept. */
private val CURSOR_STAYS = 500.milliseconds

/** A channel, and the key of the group it was chosen in. */
/** Where the guide opens: on [channel] of [group], on the sheet of its programme when [opensSheet]. */
internal class GuidePlace(val channel: Channel?, val group: String?, val opensSheet: Boolean = false)

private fun ListedProgramme.replay() = LiveReplay(ReplaySlot(start, stop), title)

private fun guideSource(graph: AppGraph, reminders: ReminderSource) =
    GuideSource(graph::guideWindows, graph::programme, graph::logoUrl, graph::logos, graph.clock, graph.renderLevelInUse, reminders, graph.organizer)

private fun searchSource(graph: AppGraph, profileId: String, reminders: ReminderSource, movies: MovieSearch, series: MovieSearch) =
    SearchSource(graph::foundProgrammes, graph::programme, graph::logoUrl, graph::logos, graph.clock, graph.renderLevelInUse, graph.organizer, reminders = reminders, movies = movies, series = series, history = graph.searchHistory(profileId))

private fun settingsSource(graph: AppGraph, profileId: String, reminders: ReminderSource) = SettingsSource(
    graph.organizer, graph.versionShown(), graph.updates?.let { it::search }, graph::takesTestVersions, graph::takeTestVersions, graph::damagedCopy, graph::deleteDamagedCopy, graph.pin(profileId), graph.renderSetting, graph::chooseRendering,
    graph.language.tag, graph::chooseLanguage, graph.colors, graph::chooseColors, graph.screenMargin, graph::chooseScreenMargin,
    graph.profile, graph::chooseAudio, graph::chooseSubtitles,
    graph.remote, graph::changeRemote, graph.testTools,
    reminders, graph.guideGaps(), graph::guideOffers, graph.groups, graph.renames(),
    groupsVariants = graph::groupsVariants, groupVariants = graph::groupVariants,
    simplifiesNames = graph::simplifiesNames, simplifyNames = graph::simplifyNames,
    showsNumbers = graph::showsNumbers, showNumbers = graph::showNumbers,
    clearRecent = { graph.clearWatched(profileId) },
    idleStop = graph.idleStop, chooseIdleStop = graph::chooseIdleStop,
    startScreen = graph.startScreen, chooseStartScreen = graph::chooseStartScreen,
    ownSettings = graph.ownSettings(), setOwn = graph::setOwn, changes = graph.settingsChanged(), ranking = graph::rankingKept,
    vault = graph.householdVault, opensVault = { graph.isVaultOpenTo(null) },
    asksWho = graph.asksWhoWatches.combine(graph.profiles()) { asks, all -> asks.takeIf { all.size >= WhoWatchesStore.PROFILES } }, askWho = graph::askWhoWatches,
    interfaces = graph.interfaces, chooseInterface = graph::chooseInterface,
)

private fun listSource(graph: AppGraph, short: ShortGuides, reminders: ReminderSource) = ChannelListSource(
    onAir = { channel, language -> graph.onAir(short, channel, language) },
    programmes = { channel, language -> graph.programmes(short, channel, language) },
    graph::logoUrl, graph::logos, graph.clock, graph.renderLevelInUse, graph.organizer, reminders, graph::guideWindows, graph.sourceNames,
)

internal fun liveSource(
    graph: AppGraph,
    watching: SourceState.Watching,
    short: ShortGuides,
    profile: ViewerProfile,
    reminded: RemindedScreens? = null,
    positions: PositionSink? = null,
    mayAsk: (sourceId: String) -> Boolean = { true },
) = LiveSource(
    itemOf = { channel ->
        graph.onceAllowed({ mayAsk(channel.sourceId) }) { watching.playbacks.channel(channel).item() }
    },
    onAir = { channel, language -> graph.onAir(short, channel, language) },
    clock = graph.clock,
    renderLevel = graph.renderLevelInUse,
    engine = { context -> graph.engineIn?.invoke(context) ?: graph.liveEngine(context) },
    watched = WatchedChannels(graph.latestWatched(profile.id), begin = { graph.watchedAgain(profile.id, it) }) { channel, time -> graph.watched(profile.id, channel, time) },
    replayOf = { channel, slot, seen ->
        graph.onceAllowed({ mayAsk(channel.sourceId) }) { watching.playbacks.replay(channel, slot, seen)?.let { ReplayItem(it.channel.item(isRecording = true), it.from, it.starts) } }
    },
    trackLanguages = graph.trackLanguagesInUse,
    cap = profile.ratingCap?.let { age -> RatingCap(profile.id, age, { channel, replay -> graph.rated(channel, replay?.slot?.start) }, graph.pin(profile.id)) },
    idle = IdleSource(graph.idleStop, graph.touches, isHeld = { reminded?.isTelling == true }),
    logoUrl = graph::logoUrl,
    logos = graph::logos,
    engines = LiveEngines(graph.enginesToPlay, graph::isEngineFromElsewhere) { line -> graph.useLibVlc(line) },
    positions = positions,
    whileFree = { channel, stop, play -> graph.aside.whileFree(channel.sourceId, stop, play) },
    opening = graph.priority::opening,
    isGuideAwaited = graph.isGuideAwaited,
    variants = graph.variants(),
    sourceNames = graph.sourceNames,
    serverOf = { channel -> graph.streamServer(watching.playbacks, channel) },
    tried = graph.triedChannels,
)

/** The [address] of a stream, once [isAllowed] and nothing holds the stream back. What it waits for takes time: no longer allowed by then, it waits again. */
private suspend fun <T> AppGraph.onceAllowed(isAllowed: () -> Boolean, address: suspend () -> T): T {
    while (true) {
        snapshotFlow { isAllowed() }.first { it }
        clearPosters()
        // Before the address: a portal opens a session for it.
        beforePlaying()
        try {
            val given = logged { askedOnlyIf(isAllowed, address) }
            if (isAllowed()) return given
        } catch (_: NetException.Withheld) {
            // Nothing was asked.
        }
    }
}

/** The address of a stream, its failure logged by its class and status alone: the address carries the credentials. */
internal suspend fun <T> logged(address: suspend () -> T): T = try {
    address()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    if (e !is NetException.Withheld) Log.w(PLAYER_LOG_TAG, "no address: ${e.logged()}")
    throw e
}

private const val PLAYER_LOG_TAG = "QorvelPlayer"

private fun PlayableChannel.item(isRecording: Boolean = false) = PlaybackItem(streamUrl, playbackHeaders(attributes), isRecording)

/** No list yet: it is being made, or the database is busy with an import. */
@Composable
private fun Preparing(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Box(Modifier.fillMaxSize().focusRequester(focus).focusable(), Alignment.Center) {
        Text(
            stringResource(Res.string.list_preparing),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = CadranColors.TextSecondary,
            style = cadranText(18.sp),
        )
    }
}
