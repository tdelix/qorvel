package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.live.Definition
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.ProfileBar
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The TV of a phone held upright, as high as its screen leaves it, in French: fictive values only. */
class ShortBannerCaptureTest {
    private val language = Locale.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val channels = listOf("Info 24", "Hexa", "Stade+", "Ciné Rive", "Azur Première Grand Littoral", "Doc Atlas", "Musique 9", "Télé Rivage").mapIndexed { at, name -> LiveChannel(Channel("s", "$at"), name, at + 1) }
    private val all = channels.map { it.channel }
    private val session = LiveSession(
        scope, FakePlaybackEngine<Any>(), MutableStateFlow(all), all[2], replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, ReplayStarts.ANYWHERE) },
    ) { PlaybackItem("http://stream.invalid/live") }
    private var groups = listOf(LiveGroup(Country("FR").encode(), null, channels), LiveGroup(Country("BE").encode(), null, channels.take(1)))
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })
    private var about = ABOUT.copy(number = 3, stream = StreamFacts(Definition.FHD, audioChannels = 6, hasReplay = true, replayDays = 7))

    @BeforeTest
    fun inFrance() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun stop() {
        Locale.setDefault(language)
        session.close()
        scope.cancel()
    }

    /** [head] and [foot] are what the system keeps of the screen; a computer has neither, nor the line of the profile here. */
    private fun shown(name: String, width: Int, height: Int, head: Int = 24, foot: Int = 24, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, isOpen: Boolean = false, ranking: ListGrouping = ListGrouping.COUNTRY) {
        session.start()
        runBlocking { delay(300) }
        val held = HeldChannelList(ChannelListState(open = groups.firstOrNull()?.key, ranking = ranking)).also { it.banner.isOpen = isOpen }
        val source = ChannelListSource({ flowOf(groups) }, { flowOf("Rugby : le Tournoi") }, { flowOf(emptyList()) })
        capture(name, width, height, fontScale, direction) {
            CompositionLocalProvider(LocalDeviceClock provides object : Clock { override fun now() = SEEN_AGAIN.end }) {
                Column(Modifier.fillMaxSize().padding(top = head.dp, bottom = foot.dp)) {
                    if (head > 0) ProfileBar("Léa") {}
                    MainFrame(MainEntry.TV, {}) {
                        LiveScreen(
                            session, all, { channel -> channels.first { it.channel == channel }.name }, { m -> Box(m.background(Color(0xFF1B2F4B))) }, about = about, onZap = {},
                            qualities = listOf(LiveQuality(all[2], "FHD"), LiveQuality(Channel("s", "SD"), "SD")), banner = held.banner,
                            list = { m -> ChannelListScreen(source, all[2], {}, { _, _ -> }, editing, m, held) },
                        )
                    }
                }
            }
        }
    }

    private fun low(name: String, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, isOpen: Boolean = false) =
        shown(name, 360, 640, foot = 48, fontScale = fontScale, direction = direction, isOpen = isOpen)

    @Test fun aLowPhone() = low("banner-short-360x640")

    @Test fun aLowPhoneInLargeTexts() = low("banner-short-360x640-text130", 1.3f)

    @Test fun aLowPhoneInTheLargestTexts() = low("banner-short-360x640-text200", 2f)

    @Test fun aLowPhoneRightToLeft() = low("banner-short-360x640-rtl", direction = LayoutDirection.Rtl)

    @Test fun aLowPhoneOpen() = low("banner-open-360x640", isOpen = true)

    @Test fun aLowPhoneOpenInLargeTexts() = low("banner-open-360x640-text130", 1.3f, isOpen = true)

    @Test fun aLowPhoneOpenInTheLargestTexts() = low("banner-open-360x640-text200", 2f, isOpen = true)

    @Test fun aLowPhoneWithoutAProgramme() { about = LiveAbout(number = 3); low("banner-short-360x640-bare") }

    @Test fun aLowPhoneWithNothingInItsList() { groups = emptyList(); low("banner-short-360x640-empty") }

    private fun replay(name: String, isOpen: Boolean) {
        about = LiveAbout("Les grandes traversées", "Diffusé 20:45 – 21:50 · 65 min", number = 3)
        session.start()
        session.tuneReplay(all[2], LiveReplay(SEEN_AGAIN, "Les grandes traversées", startAt = 40.minutes))
        // Paused, or it would be further with each second.
        runBlocking { delay(300) }
        session.togglePause()
        low(name, isOpen = isOpen)
    }

    @Test fun aReplayOnALowPhone() = replay("banner-short-360x640-replay", isOpen = false)

    @Test fun aReplayOnALowPhoneOpen() = replay("banner-open-360x640-replay", isOpen = true)

    @Test fun aNarrowPhone() = shown("banner-360x800", 360, 800)

    @Test fun aNarrowPhoneInLargeTexts() = shown("banner-360x800-text130", 360, 800, fontScale = 1.3f)

    @Test fun aNarrowPhoneInTheLargestTexts() = shown("banner-360x800-text200", 360, 800, fontScale = 2f)

    @Test fun aLargePhone() = shown("banner-411x891", 411, 891)

    @Test fun aLargePhoneInLargeTexts() = shown("banner-411x891-text130", 411, 891, fontScale = 1.3f)

    @Test fun aLargePhoneInTheLargestTexts() = shown("banner-411x891-text200", 411, 891, fontScale = 2f, ranking = ListGrouping.COUNTRY_THEME)

    @Test fun anUprightTablet() = shown("banner-800x1280", 800, 1280)

    @Test fun aNarrowWindowOfAComputer() = shown("banner-480x640", 480, 640, head = 0, foot = 0)

    @Test fun aWindowOfAComputer() = shown("banner-1280x800", 1280, 800, head = 0, foot = 0)
}
