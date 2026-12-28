package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the screen says of a programme of the past, over a fake engine. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveReplayScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()
    private val samples = listOf(ListedSample(11, "Hexa", "FR", null, replayDays = 7), ListedSample(12, "Stade", "FR", null))
    private val hexa = samples.first().channel
    private var archived = true
    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>

    private fun show(title: String? = "Cuisine", language: String = "fr") {
        // 19:11 to 19:56 in Paris.
        wanted = MutableStateFlow(openReplay(hexa, LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), title)))
        val source = LiveSource(
            itemOf = { PlaybackItem("http://stream.invalid/live") },
            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { engine },
            watched = NOTHING_WATCHED,
            replayOf = { _, _, seen -> if (archived) ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen) else null },
        )
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage(language) { QorvelTheme { LiveScreen(listsOf(samples), ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
        .fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    /** Neither the programme on air nor what follows it: they are not what plays. */
    @Test
    fun theBannerSaysWhatIsSeenAgainAndWhenItAired() {
        show()
        assertEquals("http://stream.invalid/replay", engine.item?.url)
        // The name beside the dial, Replay heading when it aired, the signs of the stream where they are over the live.
        assertEquals(listOf("11", "HEXA", "Cuisine", "Replay", "Diffusé 19:11 – 19:56 · depuis le début · 45 min · France", "Replay 7 j", "20:41"), texts())
    }

    @Test
    fun withoutATitleTheChannelTakesItsPlace() {
        show(title = null)
        assertEquals(listOf("11", "Hexa", "Replay", "Diffusé 19:11 – 19:56 · depuis le début · 45 min · France", "Replay 7 j", "20:41"), texts())
    }

    @Test
    fun itsEndShowsWhatIsOnAir() {
        show()
        compose.mainClock.advanceTimeBy(44 * 60_000L)
        engine.end()
        compose.waitForIdle()
        assertEquals("http://stream.invalid/live", engine.item?.url)
        assertTrue("${texts()}", "Le Quiz du soir" in texts())
        assertTrue("${texts()}", "Replay" !in texts())
    }

    @Test
    fun aReplayThatCannotBeHadIsSaidSo() {
        archived = false
        show()
        compose.onNode(hasText(NOT_THERE)).assertIsDisplayed()
        archived = true
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.MediaPlayPause) }
        compose.waitForIdle()
        compose.onNode(hasText(NOT_THERE)).assertDoesNotExist()
        assertTrue(engine.playsWhenReady)

        // An address too old is refused as any other that leads nowhere.
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        // Said once the third try failed, the second one past a wait.
        compose.mainClock.advanceTimeBy(LivePlayer.RETRY_DELAYS[1].inWholeMilliseconds + 100)
        compose.waitForIdle()
        compose.onNode(hasText(NOT_THERE)).assertIsDisplayed()
    }

    private companion object {
        const val NOT_THERE = "Ce replay n’est pas disponible : le fournisseur ne répond pas ou ne l’a plus."
    }
}
