package io.github.zimbrel.qorvel.mobile

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.live.Touch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowLooper

/** The app left and found again, its picture going on in the small window of the system, over a simulated engine and a local list. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = SmallWindowTest.LocalApplication::class, shadows = [SmallWindowTest.SystemOfTheActivity::class])
class SmallWindowTest {
    /** The app over simulated engines, without the TLS provider, whose native library the JVM does not have. */
    class LocalApplication : MobileApplication() {
        val engines = mutableListOf<FakePlaybackEngine<Surface>>()
        private val key = object : DeviceKey {
            private var stored: VaultCipher? = null
            override fun existing(): VaultCipher? = stored
            override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
        }

        override val graph: MobileGraph by lazy {
            MobileGraph(this, deviceKey = key, engineIn = { _, _, _ -> FakePlaybackEngine<Surface>().also { engines += it } })
        }

        override fun installTlsProvider() = Unit
    }

    /** What the system is told of the small window, and what it answers. */
    @Implements(Activity::class)
    class SystemOfTheActivity : ShadowActivity() {
        var said: PictureInPictureParams? = null
        var asked = 0
        var isSmall = false
        var wentBehind = false

        @Implementation(minSdk = 26)
        protected fun setPictureInPictureParams(params: PictureInPictureParams) {
            said = params
        }

        @Implementation(minSdk = 26)
        override fun enterPictureInPictureMode(params: PictureInPictureParams): Boolean {
            asked++
            check(!refuses) { "the device does not support it" }
            said = params
            return true
        }

        @Implementation(minSdk = 24)
        override fun isInPictureInPictureMode(): Boolean = isSmall

        @Implementation
        override fun moveTaskToBack(nonRoot: Boolean): Boolean {
            wentBehind = true
            return true
        }

        companion object {
            var refuses = false
            var room = 3

            @JvmStatic
            @Implementation(minSdk = 26)
            protected fun getMaxNumPictureInPictureActions(activity: Activity): Int = room
        }
    }

    @get:Rule
    val compose = createEmptyComposeRule()

    private val application = ApplicationProvider.getApplicationContext<LocalApplication>()
    private val graph = application.graph
    private val server = MockWebServer()
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()
    private val system get() = Shadow.extract<SystemOfTheActivity>(activity)
    private val engine get() = application.engines.last()

    @Before
    fun start() {
        SystemOfTheActivity.refuses = false
        offers(true)
        // Declared by AndroidX for the receivers of the app alone, and granted to it by the system as it is installed.
        shadowOf(application).grantPermissions("${application.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        server.enqueue(MockResponse.Builder().body((1..3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\nhttp://stream.invalid/$it" }).build())
        server.start()
        graph.inFront(true)
        runBlocking { graph.data.importer.await().import(graph.data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))) }
        server.close()
    }

    @After
    fun stop() {
        graph.inFront(false)
        compose.waitForIdle()
        graph.data.close()
    }

    /** The data answers from its own threads, and what waits on the main one goes by its clock: both are moved along. */
    private fun waitFor(what: String, condition: () -> Boolean) {
        repeat(1_000) {
            compose.waitForIdle()
            if (condition()) return
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        throw AssertionError("never: $what; engines ${application.engines.map { it.state.value }}, screen ${graph.live.session?.playback?.value}")
    }

    private fun offers(isOffered: Boolean) =
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, isOffered)

    /** The app is opened, and plays the first channel. */
    private fun watch() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        waitFor("it plays") { application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
    }

    /** What the system does once the window opens: the activity is paused, never stopped, then told. */
    private fun goSmall() {
        controller.userLeaving().pause()
        system.isSmall = true
        activity.onPictureInPictureModeChanged(true, Configuration(activity.resources.configuration))
        compose.waitForIdle()
    }

    private fun comeBack() {
        system.isSmall = false
        activity.onPictureInPictureModeChanged(false, Configuration(activity.resources.configuration))
        controller.resume()
        compose.waitForIdle()
    }

    private fun touch(name: String) {
        val said = checkNotNull(system.said) { "nothing was said to the system" }
        said.actions.first { it.title == name }.actionIntent.send()
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
    }

    private val opensByItself get() = system.said?.isAutoEnterEnabled == true

    private fun views(view: View = activity.findViewById(android.R.id.content)): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private fun surface(): SurfaceView = views().filterIsInstance<SurfaceView>().single()

    /** The words on the screen, those said of its signs included. The rule of the tests reads an activity in front only, not one in the small window. */
    private fun words(): List<String> = views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).flatMap {
        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    @Test
    fun theSystemOpensItWhileThePictureMovesOnItsScreenAndNotOtherwise() {
        watch()
        assertTrue("it plays", opensByItself)
        assertEquals("the proportions of the picture", Rational(4, 3), system.said?.aspectRatio)
        assertNotNull("where it grows from", system.said?.sourceRectHint)

        graph.live.session!!.togglePause()
        compose.waitForIdle()
        assertFalse("paused", opensByItself)
        graph.live.session!!.togglePause()
        waitFor("resumed") { opensByItself }

        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertFalse("another screen than the picture's", opensByItself)
        compose.onNodeWithText("TV").performClick()
        waitFor("back on it") { opensByItself }

        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertFalse("the channel cannot be read", opensByItself)
        controller.userLeaving()
        assertEquals("the system does it, not the app", 0, system.asked)
    }

    @Test
    fun theSameStreamGoesOnInItAloneThenInTheFullscreenItLeft() {
        watch()
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        graph.live.session!!.touched(Touch.TAP)
        compose.waitForIdle()
        assertTrue("the controls are over the picture: ${words()}", "Pause" in words())
        val view = surface()

        goSmall()
        assertEquals("the picture alone", emptyList<String>(), words())
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertTrue("the screen stays on", surface().keepScreenOn)
        assertFalse("nothing is refreshed", graph.mayUpdate.value)

        comeBack()
        assertTrue("the fullscreen is back", graph.live.session!!.touch.value.fullscreen)
        assertTrue(graph.mayUpdate.value)
        graph.live.session!!.touched(Touch.LEAVE_FULLSCREEN)
        compose.waitForIdle()
        val screen = words()
        assertTrue("the menu and the controls: $screen", screen.containsAll(listOf("Settings", "Pause")))

        goSmall()
        assertEquals("neither the menu nor the list", emptyList<String>(), words())
        comeBack()
        assertEquals("the screen of before", screen, words())

        assertSame("one surface", view, surface())
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("opened once", 1, engine.preparations)
    }

    @Test
    fun itsCommandsPauseAndChangeTheChannelOnTheOneEngine() {
        watch()
        goSmall()
        assertEquals(listOf("Previous channel", "Pause", "Next channel"), system.said?.actions?.map { it.title.toString() })

        touch("Next channel")
        waitFor("it plays") { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        assertEquals("http://stream.invalid/2", engine.item?.url)
        touch("Previous channel")
        waitFor("it plays") { engine.preparations == 3 && engine.state.value == PlaybackState.Playing }
        assertEquals("http://stream.invalid/1", engine.item?.url)

        touch("Pause")
        assertTrue(graph.live.session!!.state.value.paused)
        touch("Play")
        assertFalse(graph.live.session!!.state.value.paused)
        assertEquals(1, application.engines.size)
    }

    @Test
    fun aChannelThatFailsInItIsSaidWithoutAButtonNobodyCanTouch() {
        watch()
        goSmall()
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertEquals("why, and nothing else", 1, words().size)
        comeBack()
        assertTrue("${words()}", "Try again" in words())
    }

    /** The window closed, the screen off, the app stopped by the system: the activity is stopped, whatever stopped it. */
    @Test
    fun onceItIsClosedNothingPlaysNorListens() {
        watch()
        goSmall()
        val next = system.said!!.actions.last().actionIntent
        controller.stop()
        compose.waitForIdle()
        assertNull("no session", graph.live.session)
        assertTrue("the engine is released", runCatching { engine.stop() }.isFailure)
        assertFalse("it does not open again by itself", opensByItself)

        next.send()
        ShadowLooper.idleMainLooper(10, TimeUnit.MINUTES)
        assertNull(graph.live.session)
        assertEquals(1, application.engines.size)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun backLeavesTheAppWithoutIt() {
        watch()
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(system.wentBehind)
        assertFalse("refused before the app goes behind", opensByItself)
        controller.pause().stop()
        assertNull(graph.live.session)
        compose.waitForIdle()

        controller.start().resume()
        waitFor("it plays") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        waitFor("offered again once the app is back") { opensByItself }
    }

    @Test
    fun whatStopsAForgottenChannelClosesItToo() {
        watch()
        goSmall()
        graph.leave()
        assertNull("nothing plays from then on", graph.live.session)
        assertTrue("the window closes with the activity", activity.isFinishing)
    }

    @Test
    fun aDeviceWithoutItIsToldNothingAndTheChannelStops() {
        offers(false)
        watch()
        controller.userLeaving().pause().stop()
        assertNull(system.said)
        assertNull(graph.live.session)
    }

    @Test
    @Config(sdk = [26])
    fun beforeAndroid12TheAppAsksForItAsTheViewerLeaves() {
        watch()
        graph.live.session!!.togglePause()
        compose.waitForIdle()
        controller.userLeaving()
        assertEquals("paused", 0, system.asked)

        graph.live.session!!.togglePause()
        waitFor("it plays again") { engine.state.value == PlaybackState.Playing }
        compose.waitForIdle()
        controller.userLeaving()
        assertEquals("it plays", 1, system.asked)

        SystemOfTheActivity.refuses = true
        controller.userLeaving().pause().stop()
        assertEquals("asked, and refused", 2, system.asked)
        assertNull("the channel stops, the app does not crash", graph.live.session)
    }

    @Test
    @Config(sdk = [24])
    fun android7LeavesAsBefore() {
        watch()
        controller.userLeaving().pause().stop()
        assertNull(graph.live.session)
        assertTrue(runCatching { engine.stop() }.isFailure)
    }

    @Test
    fun aPictureTooWideOrTooHighTakesTheNearestProportionsTheSystemAllows() {
        assertEquals(Rational(16, 9), SmallWindow.proportionsOf(VideoSize(1920, 1080)))
        assertEquals(Rational(239, 100), SmallWindow.proportionsOf(VideoSize(3000, 1000)))
        assertEquals(Rational(100, 239), SmallWindow.proportionsOf(VideoSize(1000, 3000)))
    }
}
