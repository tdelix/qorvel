package io.github.zimbrel.qorvel.tv.screenshot

import android.view.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.guideOf
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.LivePlayer
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** The list of the channels around the one that plays, whose picture Robolectric does not draw. */
@OptIn(ExperimentalTestApi::class)
class InsetScreenshotTest : ScreenshotTest() {

    private lateinit var engine: FakePlaybackEngine<Surface>
    private val clock = object : Clock { override fun now() = SAMPLE_TIME }

    private val samples = listOf(
        ListedSample(11, "Hexa", "FR", null, replayDays = 7), ListedSample(12, "Info 24", "FR", "news", replayDays = 7), ListedSample(13, "Stade+", "FR", "sport"),
        ListedSample(12_345, "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", "FR", "documentary", replayDays = 14),
        ListedSample(21, "Albion One", "GB", null),
    )

    private fun programme(from: Int, to: Int, title: String) = ListedProgramme(SAMPLE_TIME + from.minutes, SAMPLE_TIME + to.minutes, title)

    private val evening = listOf(
        programme(-176, -116, "Le Film du soir"), programme(-116, -71, "Talents"), programme(-71, -11, "Cuisine à quatre"), programme(-11, 19, "Le Quiz du soir"),
        programme(19, 49, "Les Voisins"), programme(49, 139, "Questions pour tous"), programme(139, 200, "Variétés du samedi"),
    )

    /** What the lines show; nothing for one of them. */
    private val guide = guideOf { channel ->
        when (channel.key) {
            "12" -> listOf(programme(-11, 19, "Le Journal"))
            "12345" -> listOf(programme(-11, 19, "La Grande Traversée des Alpes à pied, de Nice à Saint-Gingolph"))
            else -> emptyList()
        }
    }

    @Composable
    private fun Listed(number: Int = 11, level: RenderLevel = RenderLevel.STANDARD, language: String = "fr", replay: LiveReplay? = null, onAir: OnAir = SAMPLE_ON_AIR, margin: Int = 0, showsNumbers: Boolean = true) =
        InterfaceLanguage(language) {
            AppScreen(margin = margin) {
                Box {
                    val lists = remember { listsOf(samples, showsNumbers = showsNumbers) }
                    val channel = samples.single { it.number == number }.channel
                    LiveScreen(
                        lists, ChannelRanking.COUNTRY, remember { MutableStateFlow(openLive(channel).copy(replay = replay)) },
                        LiveSource(
                            itemOf = { PlaybackItem("http://stream.invalid/1") },
                            onAir = { _, _ -> flowOf(onAir) },
                            clock, renderLevel = flowOf(level),
                            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
                            watched = NOTHING_WATCHED,
                            replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen) },
                        ),
                        onList = {}, onLeave = {}, inset = LIST_INSET,
                    )
                    ChannelListScreen(
                        lists, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, channel),
                        remember {
                            ChannelListSource(
                                onAir = { _, _ -> flowOf(OnAir.NOTHING) }, programmes = { _, _ -> flowOf(evening) }, logoUrl = { null }, logos = { FakeLogoLoader() },
                                clock, renderLevel = flowOf(level), ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { CompletableDeferred<GestureEnd>(GestureEnd.Done) }, guide = guide,
                            )
                        },
                        onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET,
                    )
                }
            }
        }

    /** The list alone, nothing playing: the window shows the channel under the remote. */
    @Composable
    private fun Empty(number: Int = 11, level: RenderLevel = RenderLevel.STANDARD, language: String = "fr") = InterfaceLanguage(language) {
        AppScreen {
            ChannelListScreen(
                remember { listsOf(samples) }, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, samples.single { it.number == number }.channel),
                remember {
                    ChannelListSource(
                        onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) }, programmes = { _, _ -> flowOf(evening) }, logoUrl = { null }, logos = { FakeLogoLoader() },
                        clock, renderLevel = flowOf(level), ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { CompletableDeferred<GestureEnd>(GestureEnd.Done) }, guide = guide,
                    )
                },
                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET, isWindowEmpty = true,
            )
        }
    }

    /** The remote rests: what the window shows is read. */
    private fun rested() {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun anEmptyWindow() = screenshots("list-window-empty", ::rested) { level -> Empty(level = level) }

    @Test
    fun anEmptyWindowAndALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("inset-empty-$language", ::rested) { Empty(number = 12_345, language = language) }
    }

    private fun picture() {
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
    }

    @Test
    fun aChannelThatPlays() = screenshots("inset-live", ::picture) { level -> Listed(level = level) }

    @Test
    fun withoutTheNumbers() = screenshots("inset-live-no-numbers", ::picture) { level -> Listed(level = level, showsNumbers = false) }

    @Test
    fun withinTheWidestMargin() = screenshot("margin-list", ::picture) { Listed(margin = 5) }

    /** A third of it was seen. */
    @Test
    fun aReplay() = screenshot("inset-replay", then = { picture(); compose.mainClock.advanceTimeBy(15 * 60_000L) }) {
        Listed(replay = LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), "Cuisine à quatre"))
    }

    @Test
    fun withoutAGuide() = screenshot("inset-no-guide", ::picture) { Listed(onAir = OnAir.NOTHING) }

    @Test
    fun aFailureAndALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("inset-failed-$language", then = { engine.fail(PlaybackError.LIMIT_REACHED) }) { Listed(number = 12_345, language = language) }
    }

    /** The stream broke off: opened again over its last picture. */
    @Test
    fun aReconnection() = screenshot("inset-reconnecting", then = { picture(); breakOff(); compose.waitForIdle() }) { Listed() }

    /** The third try failed: it says so in the window, without the key of the screen behind. */
    @Test
    fun anUnansweredChannelAndALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("inset-unanswered-$language", then = { breakOff(); compose.mainClock.advanceTimeBy(LivePlayer.RETRY_DELAYS[1].inWholeMilliseconds + 100) }) {
            Listed(number = 12_345, language = language)
        }
    }

    /** Every try fails at once on the network. */
    private fun breakOff() {
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
    }

    @Test
    fun underTheMenuOfAChannel() = screenshot(
        "inset-menu",
        then = {
            picture()
            compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
            compose.waitForIdle()
        },
    ) { Listed() }

    /** The digits typed over the list, and the channel they lead to, over the corner of the picture. */
    private fun typeOverTheList() {
        picture()
        listOf(Key.One, Key.Two).forEach { key -> compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(key) } }
        compose.waitForIdle()
    }

    @Test
    fun aNumberTyped() = screenshots("list-number", ::typeOverTheList) { level -> Listed(level = level) }

    @Test
    fun aNumberTypedInLargerTexts() = screenshot("list-number-large", ::typeOverTheList) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed() }
    }
}
