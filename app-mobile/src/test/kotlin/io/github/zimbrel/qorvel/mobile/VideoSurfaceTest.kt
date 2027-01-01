package io.github.zimbrel.qorvel.mobile

import android.app.Application
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.media3.common.text.Cue
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.SUBTITLES_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.SurfaceRenewal
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.media3.Media3Subtitles
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSurfaceView

/** The picture of the live screen over a simulated engine: its proportions, on the one surface. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VideoSurfaceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val scope = MainScope()
    private val engine = FakePlaybackEngine<Surface>()
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val live = LiveHolder<Surface>(scope, { engine }, { PlaybackItem("http://stream.invalid/${it.key}") }, { awaitCancellation() })
    private val session = live.open(one, listOf(one, two))

    @After
    fun stop() = scope.cancel()

    @Test
    fun thePictureKeepsItsProportionsAndTakesThoseOfTheNextChannelOnTheSameSurface() {
        val view = shown()
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
        assertProportions(4f / 3, view)

        session.zap(forward = true)
        compose.waitForIdle()
        assertEquals("http://stream.invalid/2", engine.item?.url)
        assertProportions(4f / 3, view)

        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        assertProportions(16f / 9, view)
        assertSame(view, activity.surfaceView())
        assertTrue(view.width > 0)
    }

    /** The picture of the last channel stays until the next one has its own; what was said over it does not. */
    @Test
    fun theSubtitlesOfAChannelGoBeforeTheAddressOfTheNextOneIsKnown() {
        val address = CompletableDeferred<Unit>()
        val held = LiveHolder<Surface>(scope, { engine }, { if (it == two) address.await(); PlaybackItem("http://stream.invalid/${it.key}") }, { awaitCancellation() })
        val zapped = held.open(one, listOf(one, two))
        shown(held)
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
        compose.onNodeWithTag(SUBTITLES_TAG).assertDoesNotExist()
        say()
        val layer = compose.onNodeWithTag(SUBTITLES_TAG).getUnclippedBoundsInRoot()
        assertEquals("in the frame of the picture", 4f / 3, (layer.right - layer.left) / (layer.bottom - layer.top), 0.02f)

        val before = engine.preparations
        zapped.zap(forward = true)
        compose.waitForIdle()
        assertEquals("still that of the first", before, engine.preparations)
        compose.onNodeWithTag(SUBTITLES_TAG).assertDoesNotExist()
        address.complete(Unit)
        compose.waitForIdle()
        assertEquals(before + 1, engine.preparations)
        say()
        compose.onNodeWithTag(SUBTITLES_TAG).assertExists()
    }

    private fun say() {
        engine.subtitle(Media3Subtitles(listOf(Cue.Builder().setText("Good evening").build())))
        compose.waitForIdle()
    }

    @Test
    fun theSurfaceOfTheScreenLeftDoesNotTakeThatOfTheNextOneAway() {
        val guide = Surface(SurfaceTexture(0))
        val tv = Surface(SurfaceTexture(0))
        live.bind("guide", guide)
        assertSame(guide, engine.surface)
        // The view of the next screen may give its own before the one of the last is told that it goes.
        live.bind("tv", tv)
        live.unbind("guide")
        assertSame("the picture is drawn", tv, engine.surface)
        live.unbind("tv")
        assertNull("nothing is drawn on a surface that is gone", engine.surface)
    }

    @Test
    fun theScreenStaysOnWhileTheChannelPlaysAndNotOncePaused() {
        val view = shown()
        assertTrue("it plays", view.keepScreenOn)
        session.togglePause()
        compose.waitForIdle()
        assertFalse("paused", view.keepScreenOn)
        session.togglePause()
        compose.waitForIdle()
        assertTrue("resumed", view.keepScreenOn)
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertFalse("the channel cannot be read", view.keepScreenOn)
    }

    /** A channel that is dead must not hold the phone lit all night: the first tries do, the failure once said does not, its next tries going on. */
    @Test
    fun theScreenMaySleepOnceAChannelIsSaidNotToAnswer() {
        val view = shown()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        compose.waitForIdle()
        assertTrue("reconnecting", view.keepScreenOn)
        repeat(5) {
            ShadowLooper.idleMainLooper(70, TimeUnit.SECONDS)
            compose.waitForIdle()
            assertFalse("not answering", view.keepScreenOn)
        }
        assertTrue("tried again meanwhile", engine.preparations > 4)
    }

    /** libVLC, once stuck, may keep the surface it had: the next engine would draw nothing on it. */
    @Test
    fun aStuckEngineLeavesItsSurfaceAndTheNextOneHasANewOne() {
        val renewals = MutableStateFlow(0)
        val stuckable = object : PlaybackEngine<Surface> by FakePlaybackEngine<Surface>(), SurfaceRenewal {
            override val surfaceRenewals = renewals
        }
        val held = LiveHolder<Surface>(scope, { stuckable }, { PlaybackItem("http://stream.invalid/${it.key}") }, { awaitCancellation() })
        held.open(one, listOf(one))
        val view = shown(held)
        assertEquals(1, view.surfaceCallbacks().size)

        renewals.value++
        compose.waitForIdle()
        val next = activity.surfaceView()
        assertNotSame("the view, and its surface with it, is made anew", view, next)
        assertEquals("the new surface goes to the engine", 1, next.surfaceCallbacks().size)
        assertTrue("the former one no more", view.surfaceCallbacks().isEmpty())
    }

    private fun SurfaceView.surfaceCallbacks() = (holder as ShadowSurfaceView.FakeSurfaceHolder).callbacks

    private lateinit var activity: ComponentActivity

    private fun shown(live: LiveHolder<Surface> = this.live): SurfaceView {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().apply { setContent { VideoSurface(live, Modifier.fillMaxSize()) } }
        compose.waitForIdle()
        return activity.surfaceView()
    }

    private fun assertProportions(expected: Float, view: SurfaceView) =
        assertEquals("picture of ${view.width}x${view.height}", expected, view.width.toFloat() / view.height, 0.02f)

    private fun ComponentActivity.surfaceView(): SurfaceView {
        fun leaves(view: View): List<View> = if (view is ViewGroup) (0 until view.childCount).flatMap { leaves(view.getChildAt(it)) } else listOf(view)
        return leaves(findViewById(android.R.id.content)).filterIsInstance<SurfaceView>().single()
    }
}
