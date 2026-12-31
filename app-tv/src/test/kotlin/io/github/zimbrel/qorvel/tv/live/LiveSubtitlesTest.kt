package io.github.zimbrel.qorvel.tv.live

import android.graphics.Color
import android.view.Surface
import android.view.View
import android.view.accessibility.CaptioningManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.get
import androidx.core.view.drawToBitmap
import androidx.media3.common.text.Cue
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.SUBTITLES_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.leafViews
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcSubtitleView
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcSubtitles
import io.github.zimbrel.qorvel.tv.player.media3.Media3SubtitleView
import io.github.zimbrel.qorvel.tv.player.media3.Media3Subtitles
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Subtitles over the picture of the live screen. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveSubtitlesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var engine: FakePlaybackEngine<Surface>
    private val samples = listOf(ListedSample(1, "Alpha", "FR", null), ListedSample(2, "Beta", "FR", null))
    private val lists = listsOf(samples)
    private val wanted = MutableStateFlow(openLive(samples[0].channel).copy(bannerVisible = false))
    private var inset by mutableStateOf<LiveInset?>(null)
    private var address: CompletableDeferred<Unit>? = null
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    private fun show() {
        val source = LiveSource(
            itemOf = { address?.await(); PlaybackItem("http://stream.invalid/${it.key}") },
            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(RenderLevel.LIGHT),
            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
            watched = NOTHING_WATCHED,
        )
        activity.setContent { QorvelTheme { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}, inset = inset) } }
        compose.waitForIdle()
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
    }

    private fun say(vararg cues: Cue) {
        engine.subtitle(Media3Subtitles(cues.toList()))
        compose.waitForIdle()
    }

    private val text = Cue.Builder().setText("Bonsoir à tous").build()
    private fun isThere() = activity.leafViews().any { view -> generateSequence<View>(view) { it.parent as? View }.any { it is Media3SubtitleView } }
    private fun layer() = compose.onNodeWithTag(SUBTITLES_TAG)
    private fun bounds() = layer().getUnclippedBoundsInRoot()

    @Test
    fun nothingIsMadeWithoutATrack() {
        show()
        assertFalse(isThere())
        layer().assertDoesNotExist()
        say()
        assertTrue(isThere())
    }

    /** libVLC lays its own out, as images: they have their own view, in the same place. */
    @Test
    fun thoseOfLibVlcHaveTheirOwnView() {
        show()
        say(text)
        val place = bounds()
        engine.subtitle(LibVlcSubtitles(null, null))
        compose.waitForIdle()
        assertFalse(isThere())
        assertTrue(activity.leafViews().any { it is LibVlcSubtitleView })
        assertEquals(place, bounds())
        say(text)
        assertTrue(isThere())
    }

    /** Where they were composed for: on the picture, its bands excluded. */
    @Test
    fun theyHaveThePlaceOfThePicture() {
        show()
        say(text)
        layer().assertIsDisplayed()
        assertEquals(720.dp, bounds().run { right - left })
        assertEquals(540.dp, bounds().run { bottom - top })
    }

    @Test
    fun theyMakeRoomForTheBannerAndComeBack() {
        show()
        say(text)
        val before = bounds().bottom
        wanted.value = wanted.value.copy(bannerVisible = true)
        compose.waitForIdle()
        assertEquals(before - 102.dp, bounds().bottom)
        wanted.value = wanted.value.copy(bannerVisible = false)
        compose.waitForIdle()
        assertEquals(before, bounds().bottom)
    }

    /** Opened in full, the banner is as high as its texts: they keep above what it measures. */
    @Test
    fun theyMakeRoomForTheBannerOpenedInFull() {
        show()
        say(text)
        val before = bounds().bottom
        wanted.value = wanted.value.copy(bannerVisible = true, bannerOpen = true)
        compose.waitForIdle()
        val open = compose.onNodeWithTag(OPEN_BANNER_TAG).getUnclippedBoundsInRoot().run { bottom - top }
        assertTrue("$open", open >= 74.dp)
        assertEquals((before - open - 28.dp).value, bounds().bottom.value, 0.5f)
        wanted.value = wanted.value.copy(bannerOpen = false)
        compose.waitForIdle()
        assertEquals(before - 102.dp, bounds().bottom)
    }

    /** One at the top of the picture would leave it. */
    @Test
    fun thoseAtTheTopStayOnThePicture() {
        show()
        say(Cue.Builder().setText("Plus tôt").setLine(0.05f, Cue.LINE_TYPE_FRACTION).build(), text)
        val before = bounds().top
        wanted.value = wanted.value.copy(bannerVisible = true)
        compose.waitForIdle()
        assertEquals(27f, (before - bounds().top).value, 1f)
    }

    /** The stream runs dry for a while: its last picture stays, with what is said over it. */
    @Test
    fun theyStayWhileTheSameChannelLoads() {
        show()
        say(text)
        engine.buffer()
        compose.waitForIdle()
        assertTrue(isThere())
    }

    @Test
    fun aReplayTakesAwayThoseOfTheLive() {
        show()
        say(text)
        address = CompletableDeferred()
        wanted.value = openReplay(samples[0].channel, LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), null))
        compose.waitForIdle()
        assertFalse(isThere())
    }

    @Test
    fun anotherChannelTakesThemAwayBeforeItsAddressIsKnown() {
        show()
        say(text)
        val address = CompletableDeferred<Unit>().also { address = it }
        wanted.value = openLive(samples[1].channel)
        compose.waitForIdle()
        assertFalse(isThere())

        address.complete(Unit)
        compose.waitForIdle()
        assertTrue(engine.playsWhenReady)
        assertFalse(isThere())
    }

    @Test
    fun theyStayUnderAPauseAndLeaveACorner() {
        show()
        say(text)
        wanted.value = wanted.value.copy(paused = true)
        compose.waitForIdle()
        assertTrue(isThere())
        inset = LIST_INSET
        compose.waitForIdle()
        assertFalse(isThere())
        inset = null
        compose.waitForIdle()
        assertTrue(isThere())
    }

    /** Off by default, then on and changed while the channel plays. */
    @Test
    fun theirLookIsThatOfTheSettingsOfTheDevice() {
        val captions = shadowOf(activity.getSystemService(CaptioningManager::class.java))
        show()
        say(text)
        val plain = coloursDrawn()
        assertTrue(Color.WHITE in plain && Color.BLACK in plain)

        captions.setEnabled(true)
        captions.setFontScale(2f)
        captions.setUserStyle(Color.YELLOW, Color.BLUE, CaptioningManager.CaptionStyle.EDGE_TYPE_NONE, Color.TRANSPARENT, Color.TRANSPARENT, "")
        compose.waitForIdle()
        val chosen = coloursDrawn()
        assertTrue(Color.YELLOW in chosen && Color.BLUE in chosen)
        assertTrue("larger", chosen.getValue(Color.BLUE) > 2 * plain.getValue(Color.BLACK))
    }

    private fun view() = activity.leafViews().firstNotNullOf { view -> generateSequence<View>(view) { it.parent as? View }.firstOrNull { it is Media3SubtitleView } }

    /** How many pixels of each colour. */
    private fun coloursDrawn(): Map<Int, Int> {
        val drawn = view().drawToBitmap()
        return buildMap {
            for (y in 0 until drawn.height) for (x in 0 until drawn.width) {
                val colour = drawn[x, y]
                if (colour != Color.TRANSPARENT) put(colour, (get(colour) ?: 0) + 1)
            }
        }
    }
}
