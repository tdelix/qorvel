package io.github.zimbrel.qorvel.tv.live

import android.content.Context
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import io.github.zimbrel.qorvel.tv.currentQuitSignal
import io.github.zimbrel.qorvel.tv.playsInFront
import io.github.zimbrel.qorvel.tv.channels.shownTitle
import io.github.zimbrel.qorvel.core.db.StandIns
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.LocalScreenMargin
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.Told
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.ComparableTimeMark
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.ofLine
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.NumberEntry
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.actionOn
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.SubtitleLayer
import io.github.zimbrel.qorvel.tv.VideoPlayer
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.libvlc.isBehindProxy
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.BAR_MARGIN
import io.github.zimbrel.qorvel.tv.movies.MovieTracks
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.toTheEdges
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The channels the profile watched. */
class WatchedChannels(
    /** The last one first, that of the screen among them. Some may be gone from the list. */
    val latest: Flow<List<Channel>>,
    /** One of them starts to count as watched: however long it plays, once. */
    val begin: (channel: Channel) -> Unit = {},
    /** Adds the time one of them just played. */
    val add: (channel: Channel, time: Duration) -> Unit,
)

/** What reads the channels, where there is a choice. */
class LiveEngines(
    /** What was chosen for them, now and each time it changes. Behind a proxy, Media3 reads them all and libVLC is not proposed. */
    val chosen: Flow<Map<Channel, EngineChoice>>,
    /** Whether what was chosen for a line, given with its qualities, is to leave what plays as it is, and to hold from its next opening. */
    val waits: (line: List<Channel>) -> Boolean = { false },
    /** Has libVLC read a line, given with its qualities, from now on: what plays then changes with [chosen]. */
    val useLibVlc: (line: List<Channel>) -> Unit,
)

/** What the live screen takes from the app. */
class LiveSource(
    /** The address of a channel and its headers, composed at each call. */
    val itemOf: suspend (channel: Channel) -> PlaybackItem,
    /** What a channel shows, in a language (BCP 47). */
    val onAir: (channel: Channel, language: String) -> Flow<OnAir>,
    val clock: Clock,
    val renderLevel: Flow<RenderLevel>,
    /** Builds the one engine of the screen. */
    val engine: (Context) -> PlaybackEngine<Surface>,
    val watched: WatchedChannels,
    /** The same for what a channel showed then, past what was seen of it; null when its provider does not have it. */
    val replayOf: suspend (channel: Channel, slot: ReplaySlot, seen: Duration) -> ReplayItem? = { _, _, _ -> null },
    /** The languages of the tracks to play, now and each time they change. */
    val trackLanguages: Flow<TrackLanguages> = emptyFlow(),
    /** Null for a profile that watches everything. */
    val cap: RatingCap? = null,
    /** Null where playback never stops by itself. */
    val idle: IdleSource? = null,
    /** The address of the logo of a channel, which may hold credentials; null without one. */
    val logoUrl: suspend (channel: Channel) -> String? = { null },
    /** What loads the logos, for the render level in use; null where none are shown. */
    val logos: (suspend () -> LogoLoader)? = null,
    /** Null where one engine reads everything. */
    val engines: LiveEngines? = null,
    /** Where the position of a replay is kept, null where it is not. */
    val positions: PositionSink? = null,
    /** Runs what plays a channel whenever its source is not being refreshed, what stops it being called first. */
    val whileFree: suspend (channel: Channel, stop: () -> Unit, play: suspend () -> Unit) -> Unit = { _, _, play -> play() },
    /** Runs while a channel opens and its first picture is awaited, cancelled as soon as it is there or the channel cannot play. */
    val opening: suspend () -> Unit = {},
    /** Whether the channel that loads waits for a guide to be downloaded, before anything is asked for it. */
    val isGuideAwaited: Flow<Boolean> = flowOf(false),
    /** The channels of several sources someone said are one, now and each time they change. */
    val variants: Flow<List<ChannelVariant>> = flowOf(emptyList()),
    /** The names of the sources, by their identifiers. */
    val sourceNames: Flow<Map<String, String>> = flowOf(emptyMap()),
    /** The server a channel is asked of, known without asking; null for a channel that is gone. */
    val serverOf: suspend (channel: Channel) -> StreamServer? = { StreamServer(host = null) },
    /** When each channel was last tried in place of another one, for all the live screens. */
    val tried: MutableMap<Channel, ComparableTimeMark> = HashMap(),
)

/**
 * Live TV on the whole screen: the picture, the banner over it and what [LiveNotice] has to say. [wanted] is the channel that
 * plays and how, for the caller to change it too; the zap goes round its group in [lists], in [ranking]. The remote goes through [stepLive];
 * its digits type a channel number ([NumberEntry]). A replay has the keys and the bar of a movie instead ([ReplayKeys], [ReplayBar]).
 *
 * One engine and one surface for all channels: a zap composes neither again.
 *
 * @param inset where it plays on while another screen is over it and has the keys; null when it has the whole screen.
 * @param mapping what the keys do.
 * @param onList opens the list over the channel, as [onGuide] does the guide, [onSearch] the search and [onProfiles] the profiles; [onLeave] stops it and leaves for the list.
 * @param onBack Back opens a screen over the channel: by default the list.
 */
@Composable
fun LiveScreen(
    lists: ChannelLists,
    ranking: ChannelRanking,
    wanted: MutableStateFlow<LiveState<Channel>>,
    source: LiveSource,
    onList: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    inset: LiveInset? = null,
    mapping: RemoteMapping = LocalRemoteControls.current.mapping,
    onGuide: () -> Unit = {},
    onProgramme: () -> Unit = {},
    isReminded: Boolean = false,
    onSearch: () -> Unit = {},
    onProfiles: () -> Unit = {},
    onBack: () -> Unit = onList,
) {
    val context = LocalContext.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val state by wanted.collectAsState()
    val engine = remember { source.engine(context) }
    val gate = remember { source.cap?.let { RatingGate(it.profileId, it.age, it.rated) } }
    // What plays may be of another source than the list: the numbers alone are of that one.
    val lines by rememberUpdatedState(lists.everywhere)
    val currentLists by rememberUpdatedState(lists)
    fun qualitiesOf(line: Channel) = (listOf(line) + lines[line]?.variants.orEmpty().map { it.channel }).distinct()
    // Null until they are read, which a list of none would hide.
    val variants = remember { MutableStateFlow<List<ChannelVariant>?>(null) }
    LaunchedEffect(source.variants) { source.variants.collect { variants.value = it } }
    val kept = remember { KeptStandIns() }
    // In doubt, none: the line itself plays. One whose list is still to come is waited for too.
    suspend fun standInsOf(line: Channel): List<Channel> {
        withTimeoutOrNull(VARIANTS_AWAITED_FOR) {
            val said = variants.filterNotNull().first()
            if (said.isNotEmpty()) snapshotFlow { currentLists }.first { now -> said.none { one -> one.channels.any(now::awaits) && one.channels.any(qualitiesOf(line)::contains) } }
        }
        return kept.of(variants.value.orEmpty(), lines).of(line)
    }
    // The line [channel] is of, itself or as one of the qualities of the line asked for or of [others], those that may play in its place.
    fun lineAmong(others: List<Channel>, channel: Channel) = if (channel in lines) channel else (listOf(wanted.value.channel) + others).firstOrNull { channel in qualitiesOf(it) }
    suspend fun lineOf(channel: Channel) = lineAmong(emptyList(), channel) ?: lineAmong(standInsOf(wanted.value.channel), channel) ?: channel
    val player = remember {
        LivePlayer(
            engine, wanted,
            blockedBy = gate?.let { { channel, replay -> if (channel in lines) it.of(listOf(channel), replay) else flow { emitAll(it.of(listOf(channel, lineOf(channel)).distinct(), replay)) } } },
            replayOf = source.replayOf,
            qualitiesOf = { line -> lines[line]?.variants.orEmpty().map { it.channel } },
            standInsOf = { line -> standInsOf(line).flatMap(::qualitiesOf) },
            sourceOf = { it.sourceId },
            serverOf = source.serverOf,
            tried = source.tried,
            marks = TracedZap,
            engineOf = source.engines?.let { engines -> { channel ->
                flow {
                    val line = lineOf(channel)
                    emitAll(engines.chosen.map { if (isBehindProxy()) EngineChoice.MEDIA3 else it.ofLine(qualitiesOf(line)) })
                }
            } },
            clock = source.clock,
            waits = { channel -> source.engines?.waits?.invoke(qualitiesOf(lineOf(channel))) == true },
            whileFree = source.whileFree,
            itemOf = source.itemOf,
        )
    }
    val playback by player.playback.collectAsState()
    DisposableEffect(engine) { onDispose { engine.release() } }
    LaunchedEffect(engine) { source.trackLanguages.collect { engine.setPreferredLanguages(it.audio, it.subtitles) } }
    val banner = remember { BannerTimeout(wanted, player.playback) }
    val opened = remember { OpenedBannerTimeout(wanted) }
    val recorder = remember { WatchRecorder(wanted, player.playback, begin = source.watched.begin, add = source.watched.add) }
    val idle = remember { source.idle?.let { IdleStop(it, wanted, player.playback) } }
    val currentOnLeave by rememberUpdatedState(onLeave)
    Plays(player, wanted, source.opening, banner, opened, recorder, engine, idle, onIdle = { currentOnLeave() })
    source.positions?.let { ReplayPositions(wanted, player.played, it) }
    idle?.left?.let { IdleWarning(it, onKey = idle::touch) }

    val ranked by rememberUpdatedState(lists.of(ranking))
    val groups by rememberUpdatedState(remember(lists, ranking) { lists.zapped(ranking) })
    val shown by rememberUpdatedState(lists.channels)
    val playlists by rememberUpdatedState(lists.playlists)
    val latest by source.watched.latest.collectAsState(emptyList())
    val whereabouts = remember { Whereabouts() }
    // Before a list without it: the zap goes on from where the channel was.
    LaunchedEffect(groups, state.channel, state.group) { whereabouts.see(state, groups) }
    val currentOnList by rememberUpdatedState(onList)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnGuide by rememberUpdatedState(onGuide)
    val currentOnProgramme by rememberUpdatedState(onProgramme)
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentOnProfiles by rememberUpdatedState(onProfiles)
    // Back waits for a second press, and the banner it was pressed on may go by itself meanwhile: it was to hide that one.
    var bannerAtPress by remember { mutableStateOf(false) }
    // How high the banner opened in full was measured, null until it was.
    var openHeight by remember { mutableStateOf<Dp?>(null) }
    // What the PIN is asked for.
    var opening by remember { mutableStateOf<LivePlayback.Blocked?>(null) }
    // Whoever comes back to the app may be the child.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { opening = null }
    // What there is to choose of the line, listed on the whole screen only, while it plays.
    var listed by remember { mutableStateOf<LivePanel<Channel>?>(null) }
    val currentInset by rememberUpdatedState(inset)
    // A quality that broke off may leave it on the one before.
    LaunchedEffect(inset == null, state.channel, state.replay, state.variant) { listed = null }
    // The window has no room for the banner opened in full.
    // A reminder over the banner opened in full would hide it, and the banner its buttons: the banner folds.
    LaunchedEffect(isReminded) { if (isReminded) wanted.update { it.copy(bannerOpen = false) } }
    LaunchedEffect(inset == null) { if (inset != null) wanted.update { it.copy(bannerOpen = false) } }
    // The quality a switch went on with, said for a while.
    val switched by player.switched.collectAsState()
    var saysSwitch by remember { mutableStateOf<QualitySwitch<Channel>?>(null) }
    LaunchedEffect(switched) {
        saysSwitch = switched
        delay(SWITCH_SAID_FOR)
        saysSwitch = null
    }
    val said by variants.collectAsState()
    val sources by source.sourceNames.collectAsState(emptyMap())
    // Those of the list before until they are made: what is no longer shown is not offered.
    val standIns by produceState<StandIns?>(null, said, lists.everywhere) { value = said?.let { kept.of(it, lists.everywhere) } }
    // What can play for a line, those of other sources included.
    fun offered(line: Channel) = offeredFor(line, standIns?.of(line).orEmpty(), lines, sources)
    val switchedTo = saysSwitch?.takeIf { it.line == state.channel && it.to == state.variant && state.replay == null }
        ?.let { switch ->
            val quality = lists.everywhere[switch.line]?.variants?.firstOrNull { it.channel == switch.to }
            if (quality == null) sources[switch.to.sourceId] else quality.quality ?: quality.name
        }
    val tracks by engine.tracks.collectAsState()
    val playing by engine.playing.collectAsState()
    // Those listed are no longer those of the stream: the one under the remote may be another one.
    LaunchedEffect(tracks) { if (listed?.of != BannerItem.QUALITIES) listed = listed?.among(tracks) }
    val panel = listed.over(state, isInset = inset != null, tracks)
    // In the list of the moment: it may have been refreshed while the number was typed.
    fun find(number: Int): NumberedChannel? =
        wanted.value.let { ChannelNumbers.find(number, ranked.effective, shown, it.channel, it.group, playlists) }
    val typing = rememberNumberTyping { number ->
        val found = find(number)
        found?.let { wanted.value = wanted.value.tuneTo(it.channel, it.group, it.variant) } != null
    }
    // What the remote is on in the banner opened in full, which starts on the first of what acts there.
    var chosenItem by remember { mutableStateOf<BannerItem?>(null) }
    LaunchedEffect(state.bannerOpen) { if (!state.bannerOpen) chosenItem = null }
    // Whether the summary of the programme is longer than the banner opened in full has room for: only then does it offer the sheet. A replay shows none.
    var isSummaryCut by remember { mutableStateOf(false) }
    // What there is to choose of an item of the banner, for the line playing; null where there is nothing.
    fun panelOf(item: BannerItem): LivePanel<Channel>? {
        val line = wanted.value
        if (currentInset != null) return null
        fun tracks(kind: TrackKind) = openTracks(line, item, engine.tracks.value.filter { it.kind == kind }, engine.playing.value[kind])
        return when (item) {
            BannerItem.QUALITIES -> openQualities(line, offered(line.channel).qualities.map { it.channel })
            BannerItem.SOUND -> tracks(TrackKind.AUDIO)
            BannerItem.SUBTITLES -> tracks(TrackKind.SUBTITLE)
            BannerItem.DETAILS -> null
        }
    }
    // Lists it over the closed banner, the one opened in full being folded.
    fun act(on: BannerItem) {
        if (on == BannerItem.DETAILS) {
            wanted.update { it.copy(bannerOpen = false) }
            currentOnProgramme()
            return
        }
        listed = panelOf(on) ?: return
        wanted.update { it.copy(bannerOpen = false) }
    }
    fun bannerRow(): BannerRow<BannerItem> = BannerRow(BannerItem.entries.filter { if (it == BannerItem.DETAILS) isSummaryCut && wanted.value.replay == null else panelOf(it) != null }, chosenItem)
    // True when the key was for the banner opened in full: OK acts on the item under the remote, the arrows go from one to
    // another as they are drawn, or nowhere, and stay in the banner.
    fun acting(action: RemoteAction, keyCode: Int): Boolean {
        if (!wanted.value.bannerOpen) return false
        val row = bannerRow()
        if (action == RemoteAction.INFO_BANNER) {
            act(row.focused ?: return false)
            return true
        }
        // Gone from the list, the channel plays on without a banner.
        if (keyCode !in RemoteKeys.ARROWS || wanted.value.channel !in lines) return false
        // Held, it does what it was set to.
        if (action != mapping.actionOn(RemoteContext.LIVE_OVERLAY, keyCode, Gesture.SHORT)) return false
        chosenItem = when (keyCode) {
            RemoteKeys.DPAD_UP -> row.climb(up = true)
            RemoteKeys.DPAD_DOWN -> row.climb(up = false)
            else -> row.step(forward = (keyCode == RemoteKeys.DPAD_LEFT) == isRtl)
        }.focused
        return true
    }
    // True when the key was for the panel.
    fun choosing(action: RemoteAction, keyCode: Int): Boolean {
        val line = wanted.value
        val open = listed.over(line, isInset = currentInset != null, engine.tracks.value) ?: return false
        val variants = offered(line.channel).qualities
        val step = open.step(if (open.of == BannerItem.QUALITIES) variants.size else open.trackLines, action, keyCode)
        listed = step.panel
        val chosen = step.chosen ?: return true
        when (open.of) {
            // The stream playing is closed before the address of the one chosen is asked, as at a zap.
            BannerItem.QUALITIES -> variants.getOrNull(chosen)?.let { quality -> wanted.value = line.withQuality(quality.channel.takeIf { it != line.channel }) }
            BannerItem.SOUND -> open.trackAt(chosen)?.let(player.tracks::choose)
            BannerItem.SUBTITLES -> open.trackAt(chosen)?.let(player.tracks::choose) ?: player.tracks.turnSubtitlesOff()
            BannerItem.DETAILS -> Unit
        }
        return true
    }
    // What the detector leaves to the panel, as to any list: Up and Down as they go down, OK as it comes up, a long OK being its own.
    fun panelKey(event: KeyEvent): Boolean {
        if (listed.over(wanted.value, isInset = currentInset != null, engine.tracks.value) == null) return false
        val keyCode = when (event.key) {
            Key.DirectionUp -> RemoteKeys.DPAD_UP.takeIf { event.type == KeyEventType.KeyDown }
            Key.DirectionDown -> RemoteKeys.DPAD_DOWN.takeIf { event.type == KeyEventType.KeyDown }
            in OK_KEYS -> RemoteKeys.DPAD_CENTER.takeIf { event.type == KeyEventType.KeyUp }
            Key.DirectionLeft, Key.DirectionRight -> null
            else -> return false
        }
        keyCode?.let { choosing(RemoteAction.NAVIGATE, it) }
        return true
    }
    val panelKeys = rememberLineKeys(
        onOk = { choosing(RemoteAction.NAVIGATE, RemoteKeys.DPAD_CENTER) },
        onStep = { by -> repeat(abs(by)) { choosing(RemoteAction.NAVIGATE, if (by < 0) RemoteKeys.DPAD_UP else RemoteKeys.DPAD_DOWN) } },
    )
    // Has libVLC read what plays from now on, in the place of what failed to.
    fun useLibVlc() {
        val played = wanted.value.let { it.variant.takeIf { _ -> it.replay == null } ?: it.channel }
        source.engines?.useLibVlc?.invoke(qualitiesOf(lineAmong(standIns?.of(wanted.value.channel).orEmpty(), played) ?: played))
    }
    val replayKeys = remember { ReplayKeys(player.moves) { MovieTracks(engine.tracks.value, engine.playing.value) } }
    fun isReplaying() = wanted.value.replay != null && currentInset == null
    // Play and pause over a replay, or what leads to its picture where there is none; the key that only plays and the one that only pauses do that alone.
    fun playOrPause(keyCode: Int) {
        val now = player.playback.value
        val pausesOnly = keyCode == RemoteKeys.MEDIA_PAUSE
        when {
            now is LivePlayback.Blocked -> if (!pausesOnly) opening = now
            now is LivePlayback.Failed -> if (!pausesOnly) { if (now.offersLibVlc && keyCode == RemoteKeys.DPAD_CENTER) useLibVlc() else player.retry() }
            else -> wanted.update {
                when {
                    it.paused -> if (pausesOnly) it else it.copy(paused = false)
                    keyCode == RemoteKeys.MEDIA_PLAY -> it
                    else -> it.pause()
                }
            }
        }
    }
    // Zaps, or opens another screen; [hides] the banner that showed as Back went down.
    fun asTheLive(action: RemoteAction, hides: Boolean = false) {
        // A quality alone, or a replay, has none to list: the banner opens in full instead, for a long OK to show something.
        val does = if (action == RemoteAction.QUALITIES) RemoteAction.MENU else action
        // What the list does not show, hidden or gone, is not gone back to.
        val last = latest.firstOrNull { it != wanted.value.channel && it in lines }
        val step = stepLive(
            groups, wanted.value.let { if (hides) it.copy(bannerVisible = true) else it }, does, last, last?.let(whereabouts::groupOf), whereabouts.rowOf(wanted.value),
        )
        wanted.value = step.state
        when {
            action == RemoteAction.EXIT -> currentOnLeave()
            action == RemoteAction.SWITCH_PROFILE -> currentOnProfiles()
            step.opensList -> if (action == RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST) currentOnBack() else currentOnList()
            step.opensGuide -> currentOnGuide()
            step.opensSearch -> currentOnSearch()
        }
    }
    val replayActs = ReplayActs(
        play = ::playOrPause,
        list = { item -> panelOf(item)?.let { listed = it } },
        hide = { wanted.update { it.copy(bannerVisible = false) } },
        toLive = { wanted.update { openLive(it.channel, it.group) } },
        asOverTheLive = { asTheLive(it) },
    )
    fun callsTheBar(event: KeyEvent) {
        if (!isReplaying() || !replayKeys.calls(event, wanted.value.bannerVisible)) return
        wanted.update { it.copy(bannerVisible = true) }
        banner.touch()
    }
    // Play and pause first, each time the bar shows again and once nothing plays: OK then tries again.
    LaunchedEffect(state.replay, state.bannerVisible) { if (!state.bannerVisible || state.replay == null) replayKeys.rest(evenOnLine = true) }
    LaunchedEffect(playback is LivePlayback.Failed) { if (playback is LivePlayback.Failed) replayKeys.rest(evenOnLine = false) }
    fun isPanelOpen() = listed.over(wanted.value, isInset = currentInset != null, engine.tracks.value) != null
    val detector = rememberGestureDetector(
        mapping,
        onPress = { bannerAtPress = wanted.value.bannerVisible; typing.onPress() },
        onHeld = { action, keyCode -> if (isReplaying() && !isPanelOpen()) replayKeys.held(action, keyCode) },
        asShort = { keyCode, action -> if (isReplaying() && !isPanelOpen()) replayKeys.asShort(keyCode, action) else action },
        givesLiveBack = ::isReplaying,
    ) { action, keyCode ->
        if (isReplaying()) {
            if (!choosing(action, keyCode)) replayKeys.does(action, keyCode, isBarClosed = bannerAtPress, replayActs)
            return@rememberGestureDetector
        }
        // Any key the banner opened in full takes gives it its time again; a number typed closes it, for the banner of what it types.
        if (wanted.value.bannerOpen) {
            opened.touch()
            if (action == RemoteAction.NUMBER_ENTRY) wanted.update { it.copy(bannerOpen = false) }
        }
        if (typing.take(action, keyCode, heldOk = RemoteAction.QUALITIES)) return@rememberGestureDetector
        if (choosing(action, keyCode) || acting(action, keyCode)) return@rememberGestureDetector
        val now = player.playback.value
        val item = LISTED_BY[action]
        if ((action == RemoteAction.MENU || item != null) && (now is LivePlayback.Blocked || currentInset != null)) {
            // What is blocked says no more of itself, and the window has no room.
        } else if (now is LivePlayback.Blocked && (action == RemoteAction.INFO_BANNER || action == RemoteAction.PAUSE_LIVE)) {
            opening = now
        } else if (now is LivePlayback.Failed && now.offersLibVlc && action == RemoteAction.INFO_BANNER) {
            useLibVlc()
        } else if (now is LivePlayback.Failed && (action == RemoteAction.PAUSE_LIVE || (action == RemoteAction.INFO_BANNER && now.retrying))) {
            player.retry()
        } else if (item != null && panelOf(item) != null) {
            act(item)
        } else {
            asTheLive(action, hides = action == RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST && bannerAtPress)
        }
    }
    // Over the panel, the keys move in it as in any list, whatever they were given to do over the live.
    val remoteContext = when {
        panel != null -> RemoteContext.BROWSE
        state.replay != null -> RemoteContext.LIVE_TIMESHIFT
        state.bannerVisible -> RemoteContext.LIVE_OVERLAY
        else -> RemoteContext.LIVE
    }
    if (inset == null) RemoteBack(remoteContext, detector)
    // How high the bar of a replay was measured.
    var replayBarHeight by remember { mutableStateOf(0.dp) }
    val focus = remember { FocusRequester() }
    val level by source.renderLevel.collectAsState(RenderLevel.STANDARD)
    val isGuideAwaited by source.isGuideAwaited.collectAsState(false)
    LaunchedEffect(focus, inset == null) { if (inset == null) focus.requestFocus() }

    // In it, the number to type for a channel is the one it has there, if any, never that of the list.
    val playlist = remember(lists, state.group) { lists.playlists.firstOrNull { it.key == state.group } }

    Box(
        modifier
            .toTheEdges()
            .fillMaxSize()
            .background(if (inset == null) Color.Black else MaterialTheme.colorScheme.background)
            .testTag(PLAYER_TAG)
            .onPreviewKeyEvent { callsTheBar(it); false }
            .remoteKeys(remoteContext, detector)
            .onKeyEvent(::panelKey)
            .focusRequester(focus)
            .focusable(enabled = inset == null),
    ) {
        // Over a pause, a wait for the sound or a message that stays, the device may sleep.
        // A channel that does not answer is tried again from time to time only: the device may go to sleep, which stops the tries.
        val blocked = playback is LivePlayback.Blocked
        val still = isStill(state, playback)
        // Between two channels, the last picture stays, not what was said over it.
        val former = remember(state.channel, state.replay, state.variant) { engine.subtitles.value }
        // The same surface in another place: nothing is asked of the provider again.
        val place = if (inset == null) Modifier.fillMaxSize() else Modifier.align(Alignment.TopEnd).inScreenMargin().padding(top = inset.top, end = inset.end).size(inset.width, inset.height)
        // The picture has the whole screen, what is said over it keeps off the edges.
        // Opened in full, the banner is as high as its texts: what is said over the picture keeps above it.
        val closedHeight = bannerHeight()
        val shownHeight = openHeight?.takeIf { state.bannerOpen } ?: closedHeight
        val raisedBy = when {
            inset != null || !state.bannerVisible -> 0.dp
            state.replay != null -> replayBarHeight + BANNER_MARGIN + BAR_MARGIN
            state.channel in lists.everywhere -> shownHeight + BANNER_MARGIN
            else -> 0.dp
        }
        val over = if (inset == null) Modifier.fillMaxSize().inScreenMargin() else place
        Box(place.background(Color.Black)) {
            // What is blocked lets go of the surface, and of what the programme may have drawn on it before it was known to be.
            VideoPlayer(engine, keepScreenOn = !still, Modifier.fillMaxSize(), hidden = blocked) { picture ->
                // A corner has no room to read them.
                if (inset == null) {
                    SubtitleLayer(engine, raisedBy = raisedBy, picture.inScreenMargin(), except = former)
                }
            }
            // The same state as the panel of what is blocked: both come in the same frame.
            Cover(playback, engine, player)
        }
        (playback as? LivePlayback.Blocked)?.let {
            BlockedProgramme(it, isInset = inset != null, raisedBy = raisedBy, over)
        }
        // Gone from the list, as by a refresh, it plays on without a banner.
        lists.everywhere[state.channel]?.let { details ->
            val number = if (playlist == null) details.number else playlist.numberOf(state.channel)
            About(
                state, if (number == null) details else details.copy(number = number), lists.showsNumbers && number != null, player, engine, source, level, isInset = inset != null, if (inset == null) Modifier.align(Alignment.BottomCenter).inScreenMargin() else place,
                offered = offered(state.channel), isLocked = playback is LivePlayback.Blocked, lookedAt = gate?.lookedAt, row = bannerRow(), onItem = ::act, onSummaryCut = { isSummaryCut = it }, onOpenHeight = { height -> openHeight = height },
            )
        }
        state.replay?.takeIf { inset == null }?.let { replay ->
            ReplayBar(
                replay, lists.everywhere[state.channel]?.name, player.moves, replayKeys, remember(tracks, playing) { MovieTracks(tracks, playing) },
                isShown = state.bannerVisible,
                isPaused = state.paused || playback is LivePlayback.Failed || playback is LivePlayback.Blocked,
                panel = panel, panelKeys = panelKeys, stepsWithArrows = mapping.stepsInTheReplay(), level = level,
                onButton = {
                    replayKeys.to(it)
                    banner.touch()
                    replayKeys.press(it, replayActs)
                },
                onHeld = { banner.isHeld.value = it },
                onHeight = { replayBarHeight = it },
                modifier = over,
            )
        }
        if (inset != null) InsetFrame(level, place)
        Box(over) {
            val margin = if (inset == null) PaddingValues(start = 35.dp, top = 22.dp, end = 35.dp) else PaddingValues(8.dp)
            LiveNotice(if (isGuideAwaited && playback == LivePlayback.Loading) LivePlayback.Refreshing else playback, state.paused, Modifier.padding(margin), isReplay = state.replay != null, answersKeys = inset == null, switchedTo = switchedTo)
            if (inset == null) {
                val corner = Modifier.align(Alignment.TopEnd).padding(margin)
                typing.Shown({ typed -> find(typed.value)?.let { lists.channels.nameOf(it) } }, corner)
                // That of a replay is above its button.
                panel?.takeIf { state.replay == null }?.let { open ->
                    // The number of a playlist is that of the line, and leads to the quality it plays first.
                    fun numberOf(quality: Variant) = if (playlist == null) quality.number else playlist.numberOf(quality.channel)
                    CompositionLocalProvider(LocalLineKeys provides panelKeys) {
                        if (open.of == BannerItem.QUALITIES) {
                            if (open.line in lists.everywhere) QualitiesPanelView(open, offered(open.line), state.variant ?: state.channel, level, { quality -> numberOf(quality).takeIf { lists.showsNumbers } }, corner)
                        } else TracksPanelView(open, playing[open.tracks.first().kind], level, corner)
                    }
                }
            }
        }
    }
    // Another programme may have started since, which it is not for.
    opening?.takeIf { it === playback }?.let { blocked ->
        source.cap?.let { cap -> PinDialog(cap.pin, onRight = { if (opening === blocked) gate?.open(blocked, it); opening = null }, onCancel = { opening = null }) }
    }
}

/** The panel, while it is for the line of [state] playing on the whole screen, its qualities live only, the others with [tracks]; null once it is not. */
private fun LivePanel<Channel>?.over(state: LiveState<Channel>, isInset: Boolean, tracks: List<PlaybackTrack>) =
    this?.takeIf { !isInset && it.line == state.channel && (it.of != BannerItem.QUALITIES || state.replay == null) }?.among(tracks)

/** Where the channels of the screen were seen last, for as long as it shows: a list refreshed or changed meanwhile may lose them. */
private class Whereabouts {
    private var seen: Triple<Channel, String, Int>? = null
    private val playedIn = HashMap<Channel, String>()

    fun see(state: LiveState<Channel>, groups: List<ChannelGroup<Channel>>) {
        val group = state.group ?: return
        playedIn[state.channel] = group
        val row = groups.firstOrNull { it.key == group }?.channels?.indexOf(state.channel)?.takeIf { it >= 0 } ?: return
        seen = Triple(state.channel, group, row)
    }

    /** The row of the channel of [state] in its group, as last seen there. */
    fun rowOf(state: LiveState<Channel>): Int? = seen?.takeIf { it.first == state.channel && it.second == state.group }?.third

    /** The group [channel] last played in. */
    fun groupOf(channel: Channel): String? = playedIn[channel]
}

/**
 * Plays while the activity is in front. Behind, the engine stops, which frees the decoder and the connections; back in
 * front, the channel starts again from the live edge, the old position having left the live window meanwhile. The banner's
 * time passes in front only, as what is watched and the time nobody touched the remote: [onIdle] once [idle] is out.
 */
@Composable
private fun Plays(
    player: LivePlayer<*>,
    wanted: StateFlow<LiveState<Channel>>,
    opening: suspend () -> Unit,
    banner: BannerTimeout<*>,
    opened: OpenedBannerTimeout<*>,
    recorder: WatchRecorder<*>,
    engine: PlaybackEngine<Surface>,
    idle: IdleStop?,
    onIdle: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val quit = currentQuitSignal()
    LaunchedEffect(player, banner, opened, recorder, idle, lifecycle, quit) {
        playsInFront(lifecycle.inFront(), quit, whenBehind = { engine.stop() }) {
            launch { holdFor(combine(player.playback, wanted, engine.hasStarted(), ::openingChannel), opening) }
            launch { player.run() }
            launch { banner.run() }
            launch { opened.run() }
            launch { recorder.run() }
            idle?.let { launch { it.run(onIdle) } }
        }
    }
}

/** The channel that opens; null when its first picture is there, when it is paused and when it does not play. */
private fun openingChannel(playback: LivePlayback, wanted: LiveState<Channel>, hasStarted: Boolean): Channel? = when (playback) {
    LivePlayback.Loading, LivePlayback.Reconnecting -> wanted.channel
    LivePlayback.Playing -> wanted.channel.takeIf { !hasStarted && !wanted.paused }
    LivePlayback.Held, LivePlayback.Refreshing, is LivePlayback.Failed, is LivePlayback.Blocked -> null
}

/**
 * Hides the surface where nothing replaces its last picture: under a failure, under what is blocked and for a channel without one, such as a
 * radio; until the next picture. [playback] is what the screen says at once, in the frame that says it; what is remembered until the next
 * picture comes after.
 */
@Composable
private fun Cover(playback: LivePlayback, engine: PlaybackEngine<Surface>, player: LivePlayer<*>) {
    val untilPicture by remember(engine, player) {
        combine(player.playback, engine.streamInfo, engine.videoSize, ::Triple).runningFold(false) { was, (playback, stream, picture) ->
            when {
                playback is LivePlayback.Failed || playback is LivePlayback.Blocked || stream?.hasPicture == false -> true
                picture != null -> false
                else -> was
            }
        }
    }.collectAsState(initial = false)
    val covered = playback is LivePlayback.Failed || playback is LivePlayback.Blocked || untilPicture
    if (covered) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(COVER_TAG))
}

/**
 * [LiveBanner], or [InsetLabel], for the channel of [state], completed as its guide, its stream and its logo come, hidden or not.
 * [row] is what acts in the banner opened in full and [onItem] what it does; it says its height to [onOpenHeight]. Over a replay, whose bar
 * is another one, it only has it read aloud.
 */
@Composable
private fun About(
    state: LiveState<Channel>,
    details: EffectiveChannel,
    showsNumbers: Boolean,
    player: LivePlayer<*>,
    engine: PlaybackEngine<Surface>,
    source: LiveSource,
    level: RenderLevel,
    isInset: Boolean,
    modifier: Modifier,
    offered: OfferedQualities,
    isLocked: Boolean,
    lookedAt: StateFlow<Map<Channel, Instant?>>?,
    row: BannerRow<BannerItem>,
    onItem: (BannerItem) -> Unit,
    onSummaryCut: (Boolean) -> Unit,
    onOpenHeight: (Dp?) -> Unit,
) {
    val channel = state.channel
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    // A new channel starts without the guide of the last one.
    val onAir = key(channel) { produceState<OnAir?>(null, language) { source.onAir(channel, language).collect { value = it } } }.value
    if (!isInset) key(channel, state.replay?.slot) {
        val replay = state.replay
        val title = if (replay == null) onAir?.current?.title else replay.title
        // Opened in full, the banner is read itself, with both.
        val text = if (state.bannerOpen) "" else listOfNotNull(details.shownTitle(showsNumbers, " "), title).joinToString(", ")
        Told(settled(text, isWhole = onAir != null || replay != null))
    }
    if (!isInset && (!state.bannerVisible || state.replay != null)) return
    val now = rememberNow(source.clock)
    val played = player.played.collectAsState()
    if (isInset) {
        InsetLabel(LiveBannerContent(details, showsNumbers, onAir), state.replay, now, level, modifier, played = { played.value })
        return
    }
    // What is locked, or not known not to be, says no more of itself than its title.
    val saysAll = !isLocked && lookedAt?.collectAsState()?.value?.lets(channel, onAir) != false
    val told = if (saysAll) onAir else onAir?.run { copy(current = current?.copy(summary = null)) }
    val stream by engine.streamInfo.collectAsState()
    val picture by engine.videoSize.collectAsState()
    val tracks by engine.tracks.collectAsState()
    val playing by engine.playing.collectAsState()
    val logo = rememberBannerLogo(channel, source, level)
    val density = LocalDensity.current
    val open = state.bannerOpen
    LaunchedEffect(open) { if (!open) onOpenHeight(null) }
    LiveBanner(
        LiveBannerContent(details, showsNumbers, told, stream, picture, state.variant, tracks, playing, offered),
        now,
        level,
        modifier.padding(BANNER_MARGIN).then(if (open) Modifier.onSizeChanged { onOpenHeight(with(density) { it.height.toDp() }) } else Modifier),
        logo = logo,
        open = open,
        row = row,
        onItem = onItem,
        onSummaryCut = onSummaryCut,
    )
}

/**
 * [text], what plays, to be read aloud once: the focus is on the whole screen, which says nothing. Empty until the channel stays on, not to speak at
 * each press of a key held down, and until it [isWhole], or the guide was awaited long enough. What the guide says later is not read by itself.
 */
@Composable
private fun settled(text: String, isWhole: Boolean): String {
    val latest by rememberUpdatedState(text)
    val hasAll by rememberUpdatedState(isWhole)
    return produceState("") {
        delay(TOLD_AFTER)
        withTimeoutOrNull(GUIDE_AWAITED_FOR) { snapshotFlow { hasAll }.first { it } }
        value = latest
    }.value
}

private val TOLD_AFTER = 700.milliseconds
private val GUIDE_AWAITED_FOR = 800.milliseconds

/** The logo of [channel] for its banner, through the loader of [source]: from its caches at once, else asked for once its channel stays on. */
@Composable
private fun rememberBannerLogo(channel: Channel, source: LiveSource, level: RenderLevel): BannerLogo {
    val logos by rememberUpdatedState(source.logos ?: return BannerLogo.None)
    val loader by produceState<LogoLoader?>(null, level) { value = logos() }
    // In the size it has without a margin, as every logo of the app: one in the cache serves here too.
    val px = (with(LocalDensity.current) { BANNER_LOGO_SIZE.toPx() } / LocalScreenMargin.current.scale).roundToInt()
    return key(channel) {
        val address by produceState<String?>(null) { value = source.logoUrl(channel) ?: NO_ADDRESS }
        produceState<BannerLogo>(BannerLogo.Pending, address, loader, px) {
            val known = address ?: return@produceState
            val logo = Logo.of(known.takeUnless { it == NO_ADDRESS }) ?: run { value = BannerLogo.None; return@produceState }
            val by = loader ?: return@produceState
            value = (by.cached(logo, px) ?: by.load(logo, px) { delay(BANNER_LOGO_WAIT) })?.let { BannerLogo.Shown(it) } ?: BannerLogo.None
        }.value
    }
}

/** What stands for a channel known to have no logo, which an address never is. */
private const val NO_ADDRESS = ""

/** Longer than a channel stays on when the viewer zaps through. */
private val BANNER_LOGO_WAIT = 400.milliseconds

internal const val COVER_TAG = "cover"

internal val BANNER_MARGIN = 28.dp

/** As the banner draws it. */
private val BANNER_LOGO_SIZE = 44.dp

/** What each of these actions lists, from the banner or not. */
private val LISTED_BY = mapOf(
    RemoteAction.QUALITIES to BannerItem.QUALITIES, RemoteAction.AUDIO_TRACK to BannerItem.SOUND, RemoteAction.SUBTITLES to BannerItem.SUBTITLES,
)

/** How long what the user said to be the same channel is waited for, before a channel of another source is played or left. */
private val VARIANTS_AWAITED_FOR = 2.seconds

/** How long the quality a line went on with by itself is said. */
private val SWITCH_SAID_FOR = 5.seconds

/** The [StandIns] of the moment, made once for the player and the screen, away from the thread of the screens. */
private class KeptStandIns {
    private var kept: StandIns? = null

    suspend fun of(variants: List<ChannelVariant>, shown: Map<Channel, EffectiveChannel>): StandIns {
        kept?.takeIf { it.areOf(variants, shown) }?.let { return it }
        return (if (variants.isEmpty()) StandIns(variants, shown) else withContext(Dispatchers.Default) { StandIns(variants, shown) }).also { kept = it }
    }
}
