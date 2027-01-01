package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.MissingPlayer
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.live.AppStart
import io.github.zimbrel.qorvel.ui.live.AsideForRefresh
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import io.github.zimbrel.qorvel.ui.live.LiveStandIns
import io.github.zimbrel.qorvel.ui.live.OpeningTurn
import io.github.zimbrel.qorvel.ui.live.Touch
import io.github.zimbrel.qorvel.ui.live.ZapRing
import io.github.zimbrel.qorvel.ui.live.isAbove
import io.github.zimbrel.qorvel.ui.live.isAdult
import io.github.zimbrel.qorvel.ui.live.onScreen
import io.github.zimbrel.qorvel.ui.live.ratingGate
import io.github.zimbrel.qorvel.ui.live.rememberWatched
import io.github.zimbrel.qorvel.ui.live.want
import io.github.zimbrel.qorvel.ui.movies.MovieHolder
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What plays in the window of the PC, as `MobileGraph` has it on the phone: one engine and one stream while the window shows, neither once
 * it is minimised or closed. A window only covered by another one plays on. On the thread of the windows, that of [scope].
 *
 * @param data what the channels are read from; made after this, which its refreshes wait for.
 * @param elapsed the time that goes by while the window is minimised.
 * @param engineIn makes the engine of a session; a [NoEngine] where this PC has none: nothing is then asked of a provider for a channel.
 */
class DesktopPlaying(
    private val scope: CoroutineScope,
    data: () -> AppData,
    private val engineIn: (AppData) -> PlaybackEngine<PictureOutput>,
    elapsed: () -> Duration = ::sinceStart,
) {
    private val data by lazy(data)

    /** At each opening, what is late is refreshed before the first channel, for a short time. */
    private val opening = OpeningTurn(scope, { this.data.openingRefreshes.begin() }, { this.data.openingRefreshes.settled(it) }, { this.data.openingRefreshes.giveBack(it) })

    /** What plays leaves its connection to a refresh of its source the viewer asks for. */
    private val aside: AsideForRefresh = AsideForRefresh(scope, { live.session }, { this.data.lastStream }, { this.data.closedUpTo(it) }, { movie.session })

    /** Whether the lists and the guides may be refreshed. */
    val mayUpdate: StateFlow<Boolean> = opening.mayUpdate

    /** The keys and the mouse: whether somebody is still there. */
    val touches = RemoteTouches { System.nanoTime().nanoseconds }

    /** The group the next and the previous channels are found in, on every screen. */
    val zaps = ZapRing()

    private val muted = MutableStateFlow(false)

    /** Whether the viewer cut the sound: that of all that plays until the app is closed, and of nothing at the next launch. */
    val isMuted: StateFlow<Boolean> = muted

    private val left = MutableStateFlow(0)

    /** How many times the window was minimised, or left by a viewer who is gone. */
    val departures: StateFlow<Int> = left

    private fun engine(): PlaybackEngine<PictureOutput> = engineIn(this.data).also { it.want(this.data.trackLanguages()); if (muted.value) it.setMuted(true) }

    /** The engine and the session of the live screen. */
    val live: LiveHolder<PictureOutput> = LiveHolder(
        scope,
        engineFactory = { movie.close(); engine() },
        itemOf = { channel ->
            if (hasNone) return@LiveHolder NOTHING
            opening.before(channel)
            alone(channel)
            this.data.playbackItem(channel)
        },
        // Without an engine nothing plays that the refreshes would give way to.
        whilePlaying = { if (hasNone) awaitCancellation(); this.data.whileChannelPlays(opening::over) },
        replayOf = { channel, slot, seen ->
            if (hasNone) return@LiveHolder null
            opening.skip()
            alone(channel)
            this.data.replayItem(channel, slot, seen)
        },
        gateOf = { this.data.ratingGate() },
        // Nor is another channel looked for, that would not play either.
        standIns = LiveStandIns({ if (hasNone) emptyList() else this.data.standInsOf(it) }, { it.sourceId }, { this.data.streamServer(it, aside::isRefreshing) }, { if (hasNone) emptyFlow() else this.data.qualitiesOf(it) }, { if (hasNone) emptyFlow() else this.data.followStandInsOf(it) }),
    )

    /** The movie that plays, in the place of the channel: neither is open beside the other. */
    val movie: MovieHolder<PictureOutput> = MovieHolder(
        scope,
        engineFactory = ::engine,
        playerOf = ::player,
        whilePlaying = { if (movieHasNone) awaitCancellation(); this.data.whilePlaying() },
        beforeOpening = { playsNow(); live.release() },
    )

    private fun player(title: MovieTitle): MoviePlayerSource? = data.viewers.current.value?.let { data.playerOf(it, title) }?.let { player ->
        player.playing { entry, startMs ->
            if (movieHasNone) return@playing NOTHING
            aside.before(Channel(title.sourceId, entry.key))
            player.itemOf(entry, startMs)
        }
    }

    /** Why nothing can play, null where there is an engine. As of the session open. */
    val missingPlayer: MissingPlayer? get() = (live.engine as? NoEngine ?: movie.engine as? NoEngine)?.why

    private val movieHasNone: Boolean get() = movie.engine is NoEngine

    /** Whether the session open has no engine. */
    private val hasNone: Boolean get() = live.engine is NoEngine

    /** Before the address of [channel] is asked for, live or seen again: nothing of its provider is open beside it. */
    private suspend fun alone(channel: Channel) {
        aside.before(channel)
        // Said before the address is asked for: no refresh starts any more.
        data.priority.plays.first { it }
        // Before the address: a portal opens a session for it.
        data.beforePlaying()
    }

    /** Runs a [download] the viewer asked for, of these [sources]: what plays of them is stopped first, and plays again after. */
    suspend fun refreshing(sources: Set<String>, download: suspend () -> Unit) = aside.during(sources, download)

    /** The source [sourceId] is gone for good. From any thread. */
    fun forget(sourceId: String) {
        scope.launch { live.forget(sourceId); movie.forget(sourceId) }
    }

    /** The source [sourceId] is about to be merged with another one. From any thread. */
    fun leave(sourceId: String) {
        scope.launch { live.leave(sourceId); movie.forget(sourceId) }
    }

    /** What the app opens on, and comes back to after a while. */
    val opensOn = AppStart(scope, data, { live }, elapsed)

    /** What plays, once it is known that the PIN opened neither its channel nor its programme. */
    private var ordinary: Channel? = null

    /** Follows who watches, from the moment the data are there. */
    fun start() {
        opensOn.follow(ordinaryChannel())
        scope.launch { ordinaryChannel().collect { ordinary = it } }
        scope.launch { stopForAnotherViewer() }
        scope.launch { data.rememberWatched(live.opened, ordinaryChannel()) }
        scope.launch { data.yieldToOpenings(live, movie) }
        // What plays goes on in another language: its stream has them all.
        scope.launch { data.followTrackLanguages().collect { tracks -> live.engine?.want(tracks); movie.engine?.want(tracks) } }
        // Over, a movie gives its place back to its sheet.
        scope.launch {
            movie.opened.collectLatest { session ->
                session?.state?.first { it == MovieScreenState.ENDED } ?: return@collectLatest
                movie.end()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun ordinaryChannel(): Flow<Channel?> = combine(
        live.opened.onScreen(),
        data.viewers.current.map { (it?.adults != null) to it?.profile?.ratingCap }.distinctUntilChanged(), ::Pair,
    ).flatMapLatest { (played, viewer) ->
        val (showsAdults, cap) = viewer
        if (played == null) return@flatMapLatest flowOf(null)
        combine(
            if (showsAdults) data.isAdult(played) else flowOf(false),
            if (cap != null) data.isAbove(played, cap) else flowOf(false),
        ) { isAdult, isAboveCap -> played.channel.takeIf { !isAdult && !isAboveCap } }.onStart { emit(null) }
    }.distinctUntilChanged()

    /** What plays stops when another profile watches, or when what it may see changes. */
    private suspend fun stopForAnotherViewer() {
        var before: Viewer? = null
        data.viewers.current.collect { viewer ->
            val former = before
            before = viewer
            when {
                former == null -> Unit
                viewer == null || former.profile.id != viewer.profile.id -> {
                    live.forgetAll()
                    zaps.forget()
                    movie.close()
                }
                former.adults != null && viewer.adults == null -> {
                    live.lock()
                    movie.close()
                }
                former.adults != viewer.adults || former.profile.ratingCap != viewer.profile.ratingCap -> {
                    live.release()
                    movie.close()
                }
            }
            // Made a child's elsewhere, it is shown no movie any more. An ordinary channel plays on.
            if (former?.profile?.isChild == false && viewer?.profile?.isChild == true) movie.close()
        }
    }

    /** The window shows, or is minimised: what plays then stops at once, and the refreshes with it. What the PIN opened is locked. */
    fun inFront(isFront: Boolean) {
        if (data.viewers.current.value?.adults != null) {
            live.lock(ordinary)
            movie.close()
        }
        data.viewers.hideAdults()
        if (isFront) return opening.opened()
        left.update { it + 1 }
        opening.left()
        release()
    }

    /** The window goes away while it is asked who watches: nothing plays, but whoever comes back may not be the one who was there. */
    fun departs() = left.update { it + 1 }

    /** Closes the stream there is, that of a channel or of a movie. */
    fun release() {
        live.release()
        movie.release()
    }

    /** The viewer is gone, the window still there: the stream is closed, and the channel waits, paused, for somebody to ask for it. A movie waits on its sheet. */
    fun leave() {
        left.update { it + 1 }
        data.leftOnTheScreen()
        val isChannel = live.session != null
        movie.close()
        // What it is found again as; locked, it opens paused where the PIN had opened it.
        live.session?.takeIf { !it.state.value.paused }?.togglePause()
        live.lock(ordinary, staysPaused = isChannel)
        data.viewers.hideAdults()
    }

    /** The system took the picture out of the whole screen. */
    fun leaveFullscreen() {
        live.session?.touched(Touch.LEAVE_FULLSCREEN)
        movie.session?.let { if (it.fullscreen.value) it.showWhole(false) }
    }

    /** Cuts the sound of what plays, or gives it back. Where nothing does, nothing would say it. */
    fun toggleSound() {
        val engines = listOfNotNull(live.engine, movie.engine).filter { it !is NoEngine }
        if (engines.isEmpty()) return
        muted.value = !muted.value
        engines.forEach { it.setMuted(muted.value) }
    }

    /** The viewer asks for a channel, be it the one that is about to play: it goes at once. */
    fun playsNow() {
        opensOn.skip()
        opening.skip()
    }

    /** The viewer asks for [channel] from another screen than its own: on the session that plays, if any, among the channels of [group]. */
    fun watch(channel: Channel, group: List<Channel>) {
        playsNow()
        live.open(channel, group).tune(channel)
    }

    /** The same for one [quality] of its line, null for the best one. */
    fun watch(channel: Channel, quality: Channel?, group: List<Channel>) {
        playsNow()
        live.open(channel, group).tune(channel, quality)
    }

    /** The same for a programme to see again. */
    fun watch(channel: Channel, replay: LiveReplay, group: List<Channel>) {
        playsNow()
        live.open(channel, group).tuneReplay(channel, replay)
    }

    private companion object {
        /** What [NoEngine] is given: it reads nothing of it. */
        val NOTHING = PlaybackItem("")
    }
}
