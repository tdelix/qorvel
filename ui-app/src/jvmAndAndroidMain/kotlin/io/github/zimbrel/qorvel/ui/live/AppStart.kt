package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.device.Absence
import io.github.zimbrel.qorvel.core.device.ResumeLine
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeReplay
import io.github.zimbrel.qorvel.core.device.ResumeScreen
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartTarget
import io.github.zimbrel.qorvel.core.device.target
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.openReplay
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.lineOf
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the app opens on as it is launched, and as it comes back after [Absence.LONG]: what the viewer chose for this device. Until something
 * is chosen it does nothing but keep a channel hidden meanwhile from opening: the app opens on the last channel, and comes back as it was left. On the thread of the screens, that of [scope].
 *
 * @param elapsed the time since the device started, never its hour.
 * @param mayPlay whether a channel may open by itself: not under a message that was there first.
 */
class AppStart(private val scope: CoroutineScope, data: () -> AppData, live: () -> LiveHolder<*>, elapsed: () -> Duration, private val mayPlay: () -> Boolean = { true }) {
    private val data by lazy(data)
    private val live by lazy(live)
    private val absence = Absence(elapsed)

    private class Choice(val screen: StartScreen?)

    /** What was chosen, null until that is read. */
    private val choice = MutableStateFlow<Choice?>(null)
    private val due = MutableStateFlow(true)
    private val quiet = MutableStateFlow(false)

    /** The profile that is in use as nothing is to play: the next one finds its own last channel. */
    private var quietFor: String? = null
    private val entry = MutableStateFlow(MainEntry.TV)
    private val ordinary = MutableStateFlow<Channel?>(null)

    /** Whether nothing is to play until the viewer asks for it: the app opened on the list or on the guide. */
    val isQuiet: StateFlow<Boolean> = quiet.asStateFlow()

    /** Follows what is chosen, and where the viewer is, from the moment the data are there. [channel] is the one that plays once it is known that the PIN did not open it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun follow(channel: Flow<Channel?>) {
        scope.launch {
            data.startScreen().collect {
                // Back to nothing chosen: channels play by themselves again.
                if (it == null && choice.value?.screen != null) quiet.value = false
                choice.value = Choice(it)
                if (it != StartScreen.WHERE_I_WAS) data.forgetPlace()
            }
        }
        scope.launch { channel.collect { ordinary.value = it } }
        scope.launch { live.opened.collect { if (it != null) quiet.value = false } }
        scope.launch { data.viewers.current.collect { if (it?.profile?.id != quietFor) quiet.value = false } }
        scope.launch {
            val shown = live.opened.flatMapLatest { it?.let { session -> combine(session.state, session.touch, ::Pair) } ?: flowOf(null) }
            combine(combine(entry, due, quiet, ::Triple), choice, shown, ordinary) { _, _, now, _ -> placeOf(now?.first, now?.second?.fullscreen == true) }
                .distinctUntilChanged().collectLatest { if (it != null) data.keepPlace(it.of(data.profileId())) }
        }
    }

    /** The viewer goes to [to], or is taken there. */
    fun at(to: MainEntry) {
        entry.value = to
    }

    /** The viewer asks for something before the app opened on what was chosen: that is where it goes. */
    fun skip() {
        due.value = false
    }

    /** The app is opened anew, be it in a process that was kept: it does so on what was chosen. Not as its screens are only made again. */
    fun opened() {
        due.value = true
        quiet.value = false
    }

    /** The channel to come back to was hidden, or is gone: the list is there instead, and no provider is asked for it. */
    fun leavesHidden() {
        live.forgetLast()
        silence()
    }

    /** Nothing plays by itself, for the profile in use. */
    private fun silence() {
        quietFor = data.viewers.current.value?.profile?.id
        quiet.value = true
    }

    /** The channel that was stopped is asked for again. */
    fun goesOn() {
        quiet.value = false
    }

    /** The app is about to go behind another, or to close: before what plays is closed. */
    fun leaves() {
        absence.left()
        val session = live.session
        val place = placeOf(session?.left, session?.touch?.value?.fullscreen == true) ?: return
        // Whatever closes the app right after waits for what is begun.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { data.keepPlace(place.of(data.profileId())) } }
    }

    /** The app is back in front. A form of the settings is not taken away, and where the viewer was is still there. */
    fun comesBack() {
        if (!absence.isLongAtReturn() || entry.value == MainEntry.SETTINGS) return
        if (choice.value?.screen.let { it != null && it != StartScreen.WHERE_I_WAS }) due.value = true
    }

    /** Whether the screens wait for [open]. */
    @Composable
    fun isPending(): Boolean {
        val isDue = due.collectAsState().value
        val chosen = choice.collectAsState().value
        return isDue && (chosen == null || chosen.screen != null)
    }

    /** Once [front], has [onOpen] called with the entry to go to, if there is one, and [guide] on the line it opens on. */
    @Composable
    fun Open(front: Boolean, guide: HeldGuide, onOpen: (MainEntry) -> Unit) {
        val isDue = due.collectAsState().value
        val language = LocalViewerLocale.current.language
        LaunchedEffect(isDue, front) { if (isDue && front) open(guide, language)?.let(onOpen) }
    }

    private suspend fun open(guide: HeldGuide, language: String): MainEntry? {
        val opened = when (choice.filterNotNull().first().screen) {
            null -> null
            StartScreen.LIST -> ::openList
            StartScreen.GUIDE -> lastOnes().let { { openGuide(guide, it) } }
            StartScreen.LAST_CHANNEL -> ::openLastChannel
            StartScreen.WHERE_I_WAS -> whereItWas(guide, language)
        }
        // Whoever watches is known by then.
        data.viewers.current.filterNotNull().first()
        // Meanwhile the viewer went somewhere.
        if (!due.value) return null
        due.value = false
        return opened?.invoke()
    }

    /** Live, however it was left. */
    private fun openLastChannel(): MainEntry {
        live.comeBackLive()
        live.last?.let(data::opensWithItsSource)
        return openTv()
    }

    private fun openTv(): MainEntry {
        quiet.value = false
        return MainEntry.TV
    }

    private fun openList(): MainEntry {
        live.leaveWhole()
        silence()
        return MainEntry.TV
    }

    private fun openGuide(guide: HeldGuide, on: List<Channel>): MainEntry {
        live.leaveWhole()
        guide.openOn(on)
        silence()
        return MainEntry.GUIDE
    }

    private suspend fun lastOnes(): List<Channel> = listOfNotNull(live.last) + data.lastWatched()

    /** The last channel where no place is kept; the list where what was there is no longer shown. */
    private suspend fun whereItWas(guide: HeldGuide, language: String): () -> MainEntry {
        val place = data.resumePlace() ?: return ::openTv
        if (place.screen == ResumeScreen.GUIDE && place.line == null) return lastOnes().let { { openGuide(guide, it) } }
        // One about to be made again may show what was just hidden.
        val list = data.listOfAll(ListGrouping.COUNTRY).filterNotNull().first { it.isCurrent }
        val now = data.clock.now()
        val shown = setOfNotNull(place.line, place.playing).mapNotNullTo(HashSet()) { line -> line.channel.takeIf { list.lineOf(it) != null } }
        val isKept = { channel: Channel, slot: ReplaySlot ->
            list.channels[list.lineOf(channel)]?.let { canReplay(slot.start, slot.end, replayFrom(it.hasReplay, it.replayDays, now), now) } == true
        }
        val target = place.target(shown, isKept) as? StartTarget.Resume ?: return ::openList
        // The viewer went somewhere: this is not to open.
        if (!due.value) return ::openList
        // The list goes with it. Refused meanwhile, it does not open.
        if (target.line?.let { data.showSourceOf(it) } == SettingEnd.FAILED) return ::openList
        val played = target.playing ?: return if (target.screen == ResumeScreen.GUIDE) ({ openGuide(guide, listOfNotNull(target.line)) }) else ::openList
        // Its title is read in the guide: the place kept holds none.
        val state = played.replay?.let { openReplay(played.channel, LiveReplay(it, data.programme(played.channel, it.start, language)?.title, played.position)) } ?: openLive(played.channel)
        return {
            quiet.value = false
            live.comeBackTo(state, isWhole = target.screen == ResumeScreen.PICTURE)
            // No other screen than that of the TV opens a channel by itself.
            if (target.screen == ResumeScreen.GUIDE && mayPlay()) live.reopen()
            if (target.screen == ResumeScreen.GUIDE) MainEntry.GUIDE else MainEntry.TV
        }
    }

    /**
     * Where the viewer is, [playing] on the screen or not; null for nothing to keep: something else than that was chosen, or this is neither the TV
     * nor the guide, or the PIN may have opened what plays, or it is about to open.
     */
    private fun placeOf(playing: LiveState<Channel>?, isWhole: Boolean): Place? {
        if (choice.value?.screen != StartScreen.WHERE_I_WAS || due.value || !data.inFront.value) return null
        if (playing != null && playing.channel != ordinary.value) return null
        val screen = when (entry.value) {
            MainEntry.GUIDE -> ResumeScreen.GUIDE
            MainEntry.TV -> if (playing == null && !quiet.value) return null else if (isWhole) ResumeScreen.PICTURE else ResumeScreen.LIST
            else -> return null
        }
        return Place(screen, playing?.channel, playing?.replay?.let { ResumeReplay(it.slot.start.toEpochMilliseconds(), it.slot.end.toEpochMilliseconds(), it.startAt.inWholeMilliseconds) })
    }

    private data class Place(val screen: ResumeScreen, val channel: Channel?, val replay: ResumeReplay?) {
        fun of(profile: String): ResumePlace = channel?.let { ResumeLine(it.sourceId, it.key) }.let { ResumePlace(profile, screen, line = it, playing = it, replay) }
    }
}
