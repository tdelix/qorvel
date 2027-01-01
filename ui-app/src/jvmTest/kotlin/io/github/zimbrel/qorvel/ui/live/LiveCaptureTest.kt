package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.Definition
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.capture
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The frame and the live screen at the widths of a phone, a tablet and a desktop window, over a simulated engine. */
class LiveCaptureTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val names = listOf("Un", "Deux", "Trois", "Quatre", "Cinq", "Six")
    private val session = LiveSession(scope, engine, MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/live") }

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
    }

    private fun shown(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, entry: MainEntry = MainEntry.TV) {
        session.start()
        runBlocking { delay(300) }
        capture(name, width, height, fontScale, direction) {
            MainFrame(entry, {}, reduced = { ReducedBar("Deux", {}) }, isFullscreen = session.touch.value.fullscreen) {
                if (entry == MainEntry.TV) {
                    LiveScreen(session, names, { it }, { m -> Box(m.background(Color(0xFF1B2F4B))) })
                } else LaterScreen(entry)
            }
        }
    }

    @Test fun playing360() = shown("live-playing-360", 360)

    @Test fun playing600() = shown("live-playing-600", 600)

    @Test fun playing840() = shown("live-playing-840", 840, 520)

    /** All that is known of what plays, and all the ways to another channel. */
    private fun told(name: String, width: Int, height: Int = 740, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, about: LiveAbout = ABOUT) {
        session.start()
        runBlocking { delay(300) }
        capture(name, width, height, fontScale, direction) {
            MainFrame(MainEntry.TV, {}, isFullscreen = session.touch.value.fullscreen) {
                LiveScreen(session, names, { it }, { m -> Box(m.background(Color(0xFF1B2F4B))) }, about = about.copy(number = 2), onZap = {})
            }
        }
    }

    @Test fun banner360() = told("live-banner-360", 360)

    @Test fun bannerInLargeTexts360() = told("live-banner-360-text130", 360, fontScale = 1.3f)

    @Test fun bannerInTheLargestTexts360() = told("live-banner-360-text200", 360, fontScale = 2f)

    @Test fun bannerRightToLeft360() = told("live-banner-360-rtl", 360, direction = LayoutDirection.Rtl)

    @Test fun banner840() = told("live-banner-840", 840, 520)

    private val withStream = ABOUT.copy(stream = StreamFacts(Definition.UHD, isHdr = true, audioChannels = 6, hasReplay = true, replayDays = 7))

    @Test fun bannerWithTheStream360() = told("live-banner-stream-360", 360, about = withStream)

    @Test fun bannerWithTheStreamInTheLargestTexts360() = told("live-banner-stream-360-text200", 360, fontScale = 2f, about = withStream)

    @Test fun bannerWithTheStream840() = told("live-banner-stream-840", 840, 520, about = withStream)

    @Test fun bannerFullscreen840() { fullscreen(); told("live-banner-fullscreen-840", 840, 520) }

    @Test fun bannerFullscreenInTheLargestTexts840() { fullscreen(); told("live-banner-fullscreen-840-text200", 840, 520, 2f) }

    @Test fun bannerFullscreenOfATablet() { fullscreen(); told("live-banner-fullscreen-1280", 1280, 800) }

    @Test fun fullscreenWithItsControls360() { fullscreen(); shown("live-fullscreen-360", 360) }

    @Test fun fullscreenWithItsControls840() { fullscreen(); shown("live-fullscreen-840", 840, 520) }

    private fun fullscreen() {
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.TAP)
    }

    private val tracks = listOf(
        PlaybackTrack("audio:1", TrackKind.AUDIO, "fr", null, TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS)),
        PlaybackTrack("audio:2", TrackKind.AUDIO, "fr", "Audiodescription", TrackSound(2, SoundFormat.DOLBY_DIGITAL_PLUS)), PlaybackTrack("audio:3", TrackKind.AUDIO, null, null),
        PlaybackTrack("subtitle:4", TrackKind.SUBTITLE, "nl", null),
    )

    private fun withTracks(name: String, width: Int, height: Int = 640, fontScale: Float = 1f) {
        session.start()
        runBlocking { delay(300) }
        engine.offerTracks(tracks)
        shown(name, width, height, fontScale)
    }

    @Test fun tracksToChoose360() = withTracks("live-tracks-360", 360)

    @Test fun tracksToChoose840() = withTracks("live-tracks-840", 840, 520)

    @Test fun tracksPanel360() = capture("live-tracks-panel-360", 360, 480) { TracksPanel(OfferedTracks(tracks), mapOf(TrackKind.AUDIO to tracks[1])) { _, _ -> } }

    /** Two that say the same have their number. */
    @Test fun tracksThatSayTheSame360() = capture("live-tracks-same-360", 360, 360) {
        val same = listOf("audio:1", "audio:2").map { PlaybackTrack(it, TrackKind.AUDIO, "fr", null, TrackSound(2, SoundFormat.MP2)) }
        TracksPanel(OfferedTracks(same + tracks[1]), mapOf(TrackKind.AUDIO to same[1])) { _, _ -> }
    }

    @Test fun tracksPanelInLargeTexts() = capture("live-tracks-panel-360-text200", 360, 740, 2f) { TracksPanel(OfferedTracks(tracks), mapOf(TrackKind.AUDIO to tracks[0], TrackKind.SUBTITLE to tracks[3])) { _, _ -> } }

    @Test fun loading360() { engine.loading = true; shown("live-loading-360", 360) }

    @Test fun failure360() { engine.refusal = PlaybackError.FORMAT; shown("live-failure-360", 360) }

    @Test fun limit360() { engine.refusal = PlaybackError.LIMIT_REACHED; shown("live-limit-360", 360) }

    /** Above the cap of the profile: the PIN is asked for by a touch. */
    private fun blocked(name: String, width: Int, height: Int, fontScale: Float = 1f) = capture(name, width, height, fontScale) {
        Notice(LivePlayback.Blocked(16), session, offersChoices = true, PinSource({ null }, { Duration.ZERO }))
    }

    @Test fun blocked360() = blocked("live-blocked-360", 360, 203)

    @Test fun blocked360AtLargeText() = blocked("live-blocked-360-text200", 360, 203, 2f)

    /** Media3 cannot read it: libVLC is proposed first. */
    private fun unread(name: String, fontScale: Float) = capture(name, 360, 203, fontScale) {
        Notice(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.FORMAT), retrying = false, offersLibVlc = true), session, offersChoices = true, onChannels = {})
    }

    @Test fun unread360() = unread("live-libvlc-360", 1f)

    @Test fun unread360AtLargeText() = unread("live-libvlc-360-text200", 2f)

    /** What the provider answered is said; its address never. */
    private fun refused(name: String, fontScale: Float) = capture(name, 360, 203, fontScale) {
        Notice(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.NETWORK, httpStatus = 403), retrying = false), session, offersChoices = true)
    }

    @Test fun refused360() = refused("live-refused-360", 1f)

    @Test fun refused360AtLargeText() = refused("live-refused-360-text200", 2f)

    @Test fun reducedUnderAnotherScreen360() = shown("live-reduced-360", 360, entry = MainEntry.SETTINGS)

    @Test fun largeText360() = shown("live-playing-360-text130", 360, fontScale = 1.3f)

    @Test fun rightToLeft360() = shown("live-playing-360-rtl", 360, direction = LayoutDirection.Rtl)
}
