package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.live.Definition
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.ChannelLogos
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalChannelLogos
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import io.github.zimbrel.qorvel.ui.playingLogo
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The live screen of a phone held sideways, in French, over a simulated engine: fictive values only. */
class LiveSidewaysCaptureTest {
    private val language = Locale.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val channels = listOf("Hexa", "Info 24", "Stade+", "Ciné Rive", "Azur Première Grand Littoral", "Doc Atlas").mapIndexed { at, name -> LiveChannel(Channel("s", "$at"), name, at) }
    private val groups = listOf(LiveGroup(Country("FR").encode(), null, channels), LiveGroup(Country("BE").encode(), null, channels.take(1)))
    private val all = channels.map { it.channel }
    private var gate: RatingGate<Channel>? = null
    private val session by lazy { LiveSession(scope, engine, MutableStateFlow(all), all[2], replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, ReplayStarts.ANYWHERE) }, gate = gate) { PlaybackItem("http://stream.invalid/live") } }
    private val source = ChannelListSource(groups = { flowOf(groups) }, now = { flowOf("Rugby : le Tournoi") }, programmes = { flowOf(emptyList()) })
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) }, pin = PinSource({ null }, { Duration.ZERO }))

    /** Of some channels only; the one that plays has its own where it [hasLogo]. */
    private var hasLogo = false
    private var isTouched = true
    private val logos = ChannelLogos({ channel -> "http://logos.invalid/${channel.key}".takeIf { channel.key in setOf("0", "1", "4") || (hasLogo && channel.key == "2") } }, {
        object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = null

            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap =
                ImageBitmap(px, px * 2 / 3).also { Canvas(it).drawRect(Rect(0f, 0f, px.toFloat(), px * 2 / 3f), Paint().apply { color = Color(0xFF0B5FFF) }) }
        }
    })
    private val menu = LiveMenu(WITHOUT_TITLES) {}

    @BeforeTest
    fun inFrance() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun stop() {
        Locale.setDefault(language)
        session.close()
        scope.cancel()
    }

    private var about = ABOUT
    private var qualities = emptyList<LiveQuality<Channel>>()

    private fun shown(name: String, width: Int = 740, height: Int = 360, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, touch: Touch? = null, paused: Boolean = false) {
        session.start()
        runBlocking { delay(300) }
        if (paused) session.togglePause()
        touch?.let(session::touched)
        capture(name, width, height, fontScale, direction) {
            CompositionLocalProvider(LocalChannelLogos provides logos, LocalDeviceClock provides object : Clock { override fun now() = SEEN_AGAIN.end }) { MainFrame(MainEntry.TV, {}, isFullscreen = true) {
                val name = { channel: Channel -> channels.first { it.channel == channel }.name }
                LiveScreen(
                    session, all, name,
                    // Hidden while the programme is locked, as the surface of the app is.
                    { m -> if (session.playback.collectAsState().value !is LivePlayback.Blocked) Box(m, Alignment.Center) { Box(Modifier.aspectRatio(16f / 9f).background(Brush.linearGradient(listOf(Color(0xFF3C7A2E), Color(0xFFCBD8A0))))) } },
                    logo = { playingLogo(it, name(it)) }, pin = editing.pin,
                    qualities = qualities, about = if (gate == null) about else about.copy(onDetails = null), menu = menu, onZap = {}, isTouched = isTouched,
                    list = { m -> ChannelListScreen(source, all[2], {}, { _, _ -> }, editing, m, HeldChannelList(ChannelListState(open = groups[0].key))) },
                )
            } }
        }
    }

    @Test fun thePictureAlone() = shown("sideways-picture-740x360", touch = Touch.CONTROLS_TIMEOUT)

    /** Paused, the controls do not go away by themselves. */
    @Test fun theControls() = shown("sideways-controls-740x360", paused = true)

    @Test
    fun theControlsWithWhatTheStreamCarries() {
        about = ABOUT.copy(stream = StreamFacts(Definition.FHD, audioChannels = 2, hasReplay = true, replayDays = 7))
        shown("sideways-stream-740x360", paused = true)
    }

    /** A programme seen again, forty minutes on. */
    private fun replayed(name: String, width: Int = 740, height: Int = 360, fontScale: Float = 1f, paused: Boolean = true) {
        about = LiveAbout("Les grandes traversées", "Diffusé 20:45 – 21:50 · 65 min")
        session.tuneReplay(all[2], LiveReplay(SEEN_AGAIN, "Les grandes traversées", startAt = 40.minutes))
        shown(name, width, height, fontScale, paused = paused)
    }

    @Test fun theControlsOfAReplay() = replayed("sideways-replay-740x360")

    @Test fun theControlsOfAReplayInTheLargestTexts() = replayed("sideways-replay-740x360-text200", fontScale = 2f)

    @Test fun theControlsOfAReplayInHalfAWindow() = replayed("sideways-replay-360x380-text130", 360, 380, 1.3f)

    /** The provider says no: the same place again, or another one along the line. */
    private fun refused(name: String, width: Int = 740, height: Int = 360, fontScale: Float = 1f) {
        engine.refusal = PlaybackError.NETWORK
        engine.refusalStatus = 403
        replayed(name, width, height, fontScale, paused = false)
    }

    @Test fun aReplayThatIsRefused() = refused("sideways-replay-failure-740x360")

    @Test fun aReplayThatIsRefusedInLargeTexts() = refused("sideways-replay-failure-740x360-text130", fontScale = 1.3f)

    /** No room for its line: the button comes first. */
    @Test fun aReplayThatIsRefusedInTheLargestTexts() = refused("sideways-replay-failure-740x360-text200", fontScale = 2f)

    @Test fun aReplayThatIsRefusedInHalfAWindow() = refused("sideways-replay-failure-360x380-text130", 360, 380, 1.3f)

    private fun withTracks(name: String, fontScale: Float = 1f) {
        session.start()
        runBlocking { delay(300) }
        engine.offerTracks(listOf("fr", "en").map { PlaybackTrack("audio:$it", TrackKind.AUDIO, it, null) })
        shown(name, fontScale = fontScale, paused = true)
    }

    private fun withQualities(name: String, fontScale: Float) {
        qualities = listOf(LiveQuality(all[2], "Standard"), LiveQuality(Channel("s", "HD"), "HD"))
        withTracks(name, fontScale)
    }

    @Test fun theControlsWithQualitiesAndTracksToChoose() = withQualities("sideways-qualities-740x360", 1f)

    @Test fun theControlsWithQualitiesAndTracksToChooseInTheLargestTexts() = withQualities("sideways-qualities-740x360-text200", 2f)

    /** Put apart since, it is told by its own name, not by that of another one. */
    @Test
    fun aQualityThatLeftItsLineIsNotToldAsAnotherOne() {
        qualities = listOf("HD", "SD").map { LiveQuality(Channel("s", it), it) }
        withTracks("sideways-quality-apart-740x360")
    }

    @Test fun theControlsWithTracksToChoose() = withTracks("sideways-tracks-740x360")

    @Test fun theControlsWithTracksToChooseInTheLargestTexts() = withTracks("sideways-tracks-740x360-text200", 2f)

    @Test fun theDrawer() = shown("sideways-drawer-740x360", touch = Touch.OPEN_LIST)

    @Test fun theDrawerOfALongPhone() = shown("sideways-drawer-905x412", 905, 412, touch = Touch.OPEN_LIST)

    @Test fun theControlsInLargeTexts() = shown("sideways-controls-740x360-text130", fontScale = 1.3f, paused = true)

    @Test fun theControlsInTheLargestTexts() = shown("sideways-controls-740x360-text200", fontScale = 2f, paused = true)

    @Test fun theDrawerInLargeTexts() = shown("sideways-drawer-740x360-text130", fontScale = 1.3f, touch = Touch.OPEN_LIST)

    @Test fun theDrawerInTheLargestTexts() = shown("sideways-drawer-740x360-text200", fontScale = 2f, touch = Touch.OPEN_LIST)

    @Test fun theDrawerRightToLeft() = shown("sideways-drawer-740x360-rtl", direction = LayoutDirection.Rtl, touch = Touch.OPEN_LIST)

    /** The half of an upright phone, beside another app. */
    @Test fun theControlsInHalfAWindow() = shown("sideways-controls-360x380-text130", 360, 380, 1.3f, paused = true)

    @Test fun theDrawerInHalfAWindow() = shown("sideways-drawer-360x380-text130", 360, 380, 1.3f, touch = Touch.OPEN_LIST)

    @Test fun aFailureLeadsToTheChannels() { engine.refusal = PlaybackError.FORMAT; shown("sideways-failure-740x360-text130", fontScale = 1.3f) }

    /** The middle is that of the controls. */
    @Test fun aChannelThatLoadsUnderItsControls() { engine.loading = true; shown("sideways-loading-740x360") }

    @Test fun aChannelThatLoadsUnderItsControlsInTheLargestTexts() { engine.loading = true; shown("sideways-loading-740x360-text200", fontScale = 2f) }

    @Test fun theControlsOfAComputer() { isTouched = false; shown("sideways-computer-740x360", paused = true) }

    @Test fun theControlsWithALogo() { hasLogo = true; shown("sideways-controls-740x360-logo", paused = true) }

    /** Above the cap of the profile: nothing of the picture, and the way to the PIN. */
    private fun blocked(name: String, fontScale: Float = 1f, touch: Touch? = null) {
        gate = RatingGate("p", cap = 12) { _, _ -> flowOf(RatedProgramme(null, 16, isOnAdultChannel = false)) }
        shown(name, fontScale = fontScale, touch = touch)
    }

    @Test fun blocked() = blocked("sideways-blocked-740x360")

    @Test fun blockedInTheLargestTexts() = blocked("sideways-blocked-740x360-text200", fontScale = 2f)

    @Test fun blockedBesideTheDrawer() = blocked("sideways-blocked-drawer-740x360", touch = Touch.OPEN_LIST)

    @Test fun theControlsOfALongPhone() = shown("sideways-controls-915x411", 915, 411, paused = true)

    @Test fun noChannel() = capture("sideways-no-channel-740x360", 740, 360) {
        NoChannelSideways(menu) { m -> ChannelListScreen(source, null, {}, { _, _ -> }, null, m) }
    }
}

/** When a programme that is seen again was on. */
internal val SEEN_AGAIN = ReplaySlot(Instant.fromEpochSeconds(1_796_068_800), Instant.fromEpochSeconds(1_796_072_700))

/** All that the banner has to say. */
internal val ABOUT = LiveAbout(
    title = "Rugby : le Tournoi des provinces, demi-finale", line = "20:45 – 22:40 · encore 58 min · Sport · France", summary = "Les deux premiers de la poule se retrouvent pour une place en finale.",
    next = listOf(NextUp("22:40", "Le journal du sport"), NextUp("23:15", "Les grands tours")), progress = 0.48f, onDetails = {},
)
