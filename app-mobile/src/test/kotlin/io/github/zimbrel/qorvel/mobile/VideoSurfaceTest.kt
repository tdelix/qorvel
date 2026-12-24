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
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val live = MobileLive(scope, { engine }, { PlaybackItem("http://stream.invalid/${it.key}") }, { awaitCancellation() })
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

    private lateinit var activity: ComponentActivity

    private fun shown(): SurfaceView {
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
