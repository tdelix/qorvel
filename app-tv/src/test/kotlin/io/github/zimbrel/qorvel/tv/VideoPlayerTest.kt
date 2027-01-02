package io.github.zimbrel.qorvel.tv

import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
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

/** The picture of the engine: its last one outlives the zap, in its proportions, and no control comes with it. */
@RunWith(RobolectricTestRunner::class)
class VideoPlayerTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()

    @Test
    fun theLastPictureKeepsItsProportionsUntilTheFirstPictureOfTheNextChannel() {
        val activity = host { VideoPlayer(engine, keepScreenOn = true) }
        engine.prepare(PlaybackItem("http://127.0.0.1/1.ts"))
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
        val view = activity.surfaceView()
        assertProportions(4f / 3, view)

        engine.prepare(PlaybackItem("http://127.0.0.1/2.ts"))
        compose.waitForIdle()
        assertNull("the next channel already has a picture", engine.videoSize.value)
        assertSame("the screen changed its surface view", view, activity.surfaceView())
        assertProportions(4f / 3, view)

        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        assertProportions(16f / 9, view)
    }

    /** A stream may announce pixels so narrow that its width rounds to nothing. */
    @Test
    fun aPictureWithoutWidthDoesNotTakeTheAppDown() {
        val activity = host { VideoPlayer(engine, keepScreenOn = true) }
        engine.offerVideoSize(VideoSize(1920, 1080))
        engine.offerVideoSize(VideoSize(0, 576))
        compose.waitForIdle()
        assertTrue(activity.surfaceView().width > 0)
    }

    @Test
    fun theDeviceMaySleepWhenTheScreenSaysSoOnTheSameSurface() {
        var keepScreenOn by mutableStateOf(true)
        val activity = host { VideoPlayer(engine, keepScreenOn) }
        val view = activity.surfaceView()
        assertTrue(view.keepScreenOn)

        keepScreenOn = false
        compose.waitForIdle()
        assertFalse(view.keepScreenOn)
        assertSame(view, activity.surfaceView())
    }

    @Test
    fun thePictureIsAllThereIsAndTakesNoKey() {
        val activity = host { VideoPlayer(engine, keepScreenOn = true) }
        // Compose's own views and its bare View placeholder aside.
        val views = activity.leafViews().filterNot { it.javaClass == View::class.java || it.javaClass.name.startsWith("androidx.compose.") }
        assertEquals("views on the screen", listOf<View>(activity.surfaceView()), views)
        assertFalse(activity.surfaceView().isFocusable)
    }

    private fun assertProportions(expected: Float, view: SurfaceView) {
        assertEquals("picture of ${view.width}x${view.height}", expected, view.width.toFloat() / view.height, 0.02f)
    }

    private fun host(content: @Composable () -> Unit): ComponentActivity =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().apply { setContent { content() } }.also { compose.waitForIdle() }
}

internal fun ComponentActivity.surfaceView(): SurfaceView = leafViews().filterIsInstance<SurfaceView>().single()

internal fun ComponentActivity.leafViews(): List<View> {
    fun leaves(view: View): List<View> =
        if (view is ViewGroup) (0 until view.childCount).flatMap { leaves(view.getChildAt(it)) } else listOf(view)
    return leaves(findViewById(android.R.id.content))
}
