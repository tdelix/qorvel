package io.github.zimbrel.qorvel.tv.live

import android.graphics.Rect
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.said
import io.github.zimbrel.qorvel.tv.colorAt
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.surfaceView
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The live screen in a corner of another one: the same engine, the same surface, the same stream. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveInsetTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val engine get() = engines.single()
    private var requests = 0
    private val sample = ListedSample(11, "Hexa", "FR", null)
    private var lists by mutableStateOf(listsOf(listOf(sample)))
    private val wanted = MutableStateFlow(openLive(sample.channel))
    private var inset by mutableStateOf<LiveInset?>(null)
    private var level = RenderLevel.STANDARD
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    private var cap: RatingCap? = null

    private val source get() = LiveSource(
        itemOf = { requests++; PlaybackItem("http://stream.invalid/11") },
        onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
        clock = object : Clock { override fun now() = SAMPLE_TIME },
        renderLevel = flowOf(level),
        engine = { FakePlaybackEngine<Surface>().also { engines += it } },
        watched = NOTHING_WATCHED,
        cap = cap,
    )

    private fun show() {
        activity.setContent { InterfaceLanguage("fr") { QorvelTheme { key(level) { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}, inset = inset) } } } }
        compose.waitForIdle()
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
    }

    private fun inset(to: LiveInset?) {
        inset = to
        compose.waitForIdle()
    }

    private val corner = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)

    private fun picture() = Rect().also { activity.surfaceView().getGlobalVisibleRect(it) }

    @Test
    fun theSameSurfaceGoesToTheCornerAndBackWithoutAnotherStream() {
        for (each in RenderLevel.entries) {
            level = each
            engines.clear()
            requests = 0
            inset = null
            show()
            val surface = activity.surfaceView()
            assertEquals(Rect(0, 0, 960, 540), picture())

            inset(corner)
            // Half a pixel is rounded, up or down.
            val small = picture()
            assertTrue("$small", small.left in 580..581 && small.right in 939..940 && small.top in 18..19 && small.bottom in 220..221)
            compose.onNodeWithTag(INSET_TAG).assertIsDisplayed()
            assertEquals(DpRect(580.dp, 18.dp, 940.dp, 221.dp), compose.onNodeWithTag(INSET_TAG).getUnclippedBoundsInRoot())

            inset(null)
            assertEquals(Rect(0, 0, 960, 540), picture())
            compose.onNodeWithTag(INSET_TAG).assertDoesNotExist()
            assertSame(surface, activity.surfaceView())
            assertEquals("one engine, on one stream, at level $each", listOf(1, 1, 1), listOf(engines.size, engine.preparations, requests))
            assertTrue(engine.playsWhenReady)
        }
    }

    @Test
    fun itSaysWhatPlaysAndLeavesTheKeysToTheOtherScreen() {
        show()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        inset(corner)
        compose.onNode(hasText("11 · Hexa")).assertIsDisplayed()
        compose.onNode(hasText(SAMPLE_ON_AIR.current!!.title!!)).assertIsDisplayed()
        compose.onNodeWithTag(PLAYER_TAG).assert(isFocused().not())
        assertTrue("the banner stays what it was", wanted.value.bannerVisible)

        inset(null)
        compose.onNode(hasText("11 · Hexa")).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
    }

    /** A radio leaves nothing of the last picture; a channel gone from the list plays on, unnamed. */
    @Test
    fun withoutAPictureOrOutOfTheListItStaysInItsPlace() {
        show()
        inset(corner)
        engine.describe(StreamInfo(hasPicture = false, audioChannels = 2))
        compose.waitForIdle()
        assertEquals(360.dp, compose.onNodeWithTag(COVER_TAG).getUnclippedBoundsInRoot().run { right - left })
        compose.onNode(hasText("11 · Hexa")).assertIsDisplayed()

        lists = listsOf(listOf(ListedSample(12, "Info 24", "FR", "news")))
        compose.waitForIdle()
        compose.onNode(hasText("11 · Hexa")).assertDoesNotExist()
        compose.onNodeWithTag(INSET_TAG).assertIsDisplayed()
        assertEquals(1, engine.preparations)
    }

    /** What tries again is a key of the live screen. */
    @Test
    fun aPauseAndAFailureAreSaidInIt() {
        show()
        wanted.value = wanted.value.copy(paused = true)
        inset(corner)
        compose.onNode(hasText("En pause")).assertIsDisplayed()

        wanted.value = wanted.value.copy(paused = false)
        compose.waitForIdle()
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        compose.onNode(hasText("QorveL ne sait pas lire cette chaîne.")).assertIsDisplayed()
        compose.onNode(hasText("Lecture/Pause pour réessayer")).assertDoesNotExist()
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()
        assertEquals(360.dp, compose.onNodeWithTag(COVER_TAG).getUnclippedBoundsInRoot().run { right - left })

        inset(null)
        compose.onNode(hasText("Lecture/Pause pour réessayer")).assertIsDisplayed()
    }

    /** Nothing plays yet: the channel under the remote, and how to watch it there. Nothing is asked of the provider for it. */
    @Test
    fun emptyItShowsTheChannelUnderTheRemoteAndAsksForNothing() {
        for (each in RenderLevel.entries) {
            activity.setContent {
                InterfaceLanguage("fr") {
                    QorvelTheme { Box(Modifier.fillMaxSize()) { InsetPlaceholder(corner, lists.channels.getValue(sample.channel), SAMPLE_ON_AIR.current?.title, logo = null, loader = null, level = each, showsNumbers = true) } }
                }
            }
            compose.waitForIdle()
            compose.onNode(hasText("OK : regarder ici")).assertIsDisplayed()
            compose.onNode(hasText("11 · Hexa")).assertIsDisplayed()
            compose.onNode(hasText(SAMPLE_ON_AIR.current!!.title!!)).assertIsDisplayed()
            assertEquals("in the place of the picture, at $each", DpRect(580.dp, 18.dp, 940.dp, 221.dp), compose.onNodeWithTag(INSET_TAG).getUnclippedBoundsInRoot())
            compose.onNodeWithTag(INSET_PLACEHOLDER_TAG).assert(isFocused().not())
            assertEquals("no engine, no stream", listOf(0, 0), listOf(engines.size, requests))
        }
    }

    /** The colour of the remote is for where it is, never there. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun itsEdgeIsGrey() {
        activity.setContent {
            QorvelTheme { InsetPlaceholder(corner, details = null, title = null, logo = null, loader = null, level = RenderLevel.STANDARD, showsNumbers = true) }
        }
        compose.waitForIdle()
        val density = activity.resources.displayMetrics.density
        assertEquals(CadranColors.HairlineStrong, compose.colorAt(compose.onNodeWithTag(INSET_TAG).fetchSemanticsNode().boundsInRoot.centerLeft + Offset(density / 2, 0f)))
    }

    /** Neither over what plays, from the lists the screen follows, nor while nothing does. */
    @Test
    fun aProfileThatWantsNoNumberSeesNoneInIt() {
        inset = corner
        show()
        assertTrue(compose.said(11))
        lists = listsOf(listOf(sample), showsNumbers = false)
        compose.waitForIdle()
        compose.onNode(hasText("Hexa")).assertIsDisplayed()
        assertFalse(compose.said(11))
        assertEquals("the same stream", 1, engine.preparations)

        activity.setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { InsetPlaceholder(corner, lists.channels.getValue(sample.channel), title = null, logo = null, loader = null, level = level, showsNumbers = false) }
            }
        }
        compose.waitForIdle()
        compose.onNode(hasText("Hexa")).assertIsDisplayed()
        assertFalse(compose.said(11))
    }

    /** Above the cap of the profile: nothing plays in it, and no PIN is asked there; on the whole screen it is, as for any channel. */
    @Test
    fun aProgrammeAboveTheCapIsSaidLockedInItWithoutAStream() {
        cap = capOf(MutableStateFlow(RatedProgramme(SAMPLE_TIME, 16, isOnAdultChannel = false)))
        inset = corner
        show()
        compose.onNodeWithTag(BLOCKED_TAG).assertIsDisplayed()
        compose.onNode(hasText("Programme verrouillé")).assertIsDisplayed()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        assertEquals("no stream", listOf(0, 0), listOf(requests, engine.preparations))

        inset(null)
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
    }

    /** A stream that stalls in the window is opened again there, and what is said of it holds in it. */
    @Test
    fun aStreamThatStallsInItIsOpenedAgainThere() {
        inset = corner
        show()
        engine.flowing = false
        compose.mainClock.advanceTimeBy(LivePlayer.STALLED_AFTER.inWholeMilliseconds + 1_000)
        compose.waitForIdle()
        assertEquals("opened again at once", listOf(2, 2), listOf(requests, engine.preparations))

        // Each try stalls in turn: the second waits, the third failure is said.
        compose.mainClock.advanceTimeBy(LivePlayer.STALLED_AFTER.inWholeMilliseconds)
        compose.waitForIdle()
        compose.onNode(hasText("Reconnexion…")).assertIsDisplayed()
        compose.mainClock.advanceTimeBy((LivePlayer.STALLED_AFTER + LivePlayer.RETRY_DELAYS[1]).inWholeMilliseconds)
        compose.waitForIdle()
        val window = compose.onNodeWithTag(INSET_TAG).getUnclippedBoundsInRoot()
        val said = compose.onNode(hasText("La chaîne ne répond pas.")).getUnclippedBoundsInRoot()
        assertTrue("$said within $window", said.left >= window.left && said.right <= window.right && said.top >= window.top && said.bottom <= window.bottom)
        compose.onNode(hasText("OK : réessayer")).assertDoesNotExist()
        assertEquals(3, requests)
    }

    /** The provider refuses a second connection of the account: it is said in the window, and nothing is tried again by itself. */
    @Test
    fun theLimitOfTheProviderIsSaidInItAndNotTriedAgain() {
        inset = corner
        show()
        engine.fail(PlaybackError.LIMIT_REACHED)
        compose.waitForIdle()
        compose.onNode(hasText("Limite de connexions atteinte", substring = true)).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(30_000)
        compose.waitForIdle()
        assertEquals(listOf(1, 1), listOf(requests, engine.preparations))
    }
}
