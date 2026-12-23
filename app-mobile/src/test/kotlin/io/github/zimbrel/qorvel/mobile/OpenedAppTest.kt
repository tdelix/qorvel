package io.github.zimbrel.qorvel.mobile

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowLooper

/** The app opened over simulated engines and a local list, as the system and a finger drive it. Fictive values only. */
abstract class OpenedAppTest {
    /** The app over simulated engines, without the TLS provider, whose native library the JVM does not have. */
    class LocalApplication : MobileApplication() {
        val engines = mutableListOf<FakePlaybackEngine<Surface>>()

        /** How far the clock of the app is ahead: a programme starts without waiting for it. */
        @Volatile
        var ahead = Duration.ZERO
        private val clock = object : Clock { override fun now() = Clock.System.now() + ahead }
        private val key = object : DeviceKey {
            private var stored: VaultCipher? = null
            override fun existing(): VaultCipher? = stored
            override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
        }

        override val graph: MobileGraph by lazy {
            MobileGraph(this, clock, deviceKey = key, engineIn = { _, _, _ -> FakePlaybackEngine<Surface>().also { engines += it } })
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

    protected val application = ApplicationProvider.getApplicationContext<LocalApplication>()
    protected val graph = application.graph
    protected val server = MockWebServer()
    protected lateinit var controller: ActivityController<MainActivity>
    protected val activity get() = controller.get()
    protected val system get() = Shadow.extract<SystemOfTheActivity>(activity)
    protected val engine get() = application.engines.last()

    @Before
    fun start() {
        SystemOfTheActivity.refuses = false
        offers(true)
        // Declared by AndroidX for the receivers of the app alone, and granted to it by the system as it is installed.
        shadowOf(application).grantPermissions("${application.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        graph.inFront(true)
        runBlocking { graph.data.importer.await().import(graph.data.sources.await().addList()) }
    }

    /** Adds the source the app is opened with, and gives its identifier: a list of three channels. */
    protected open suspend fun SourceRegistry.addList(): String {
        server.enqueue(MockResponse.Builder().body((1..3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\nhttp://stream.invalid/$it" }).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    @After
    fun stop() {
        graph.inFront(false)
        compose.waitForIdle()
        graph.data.close()
        server.close()
    }

    /** The data answers from its own threads, and what waits on the main one goes by its clock: both are moved along. */
    protected fun waitFor(what: String, condition: () -> Boolean) {
        repeat(1_000) {
            compose.waitForIdle()
            if (condition()) return
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        throw AssertionError("never: $what; engines ${application.engines.map { it.state.value }}, screen ${graph.live.session?.playback?.value}")
    }

    protected fun offers(isOffered: Boolean) =
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, isOffered)

    /** The app is opened, and plays the first channel. */
    protected fun watch() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        waitFor("it plays") { application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
    }

    /** What the system does once the window opens: the activity is paused, never stopped, then told. */
    protected fun goSmall() {
        controller.userLeaving().pause()
        system.isSmall = true
        activity.onPictureInPictureModeChanged(true, Configuration(activity.resources.configuration))
        compose.waitForIdle()
    }

    protected fun comeBack() {
        system.isSmall = false
        activity.onPictureInPictureModeChanged(false, Configuration(activity.resources.configuration))
        controller.resume()
        compose.waitForIdle()
    }

    protected fun touch(name: String) {
        val said = checkNotNull(system.said) { "nothing was said to the system" }
        said.actions.first { it.title == name }.actionIntent.send()
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
    }

    protected val opensByItself get() = system.said?.isAutoEnterEnabled == true

    protected fun views(view: View = activity.findViewById(android.R.id.content)): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    protected fun surface(): SurfaceView = views().filterIsInstance<SurfaceView>().single()

    /** The words on the screen, those said of its signs included. The rule of the tests reads an activity in front only, not one in the small window. */
    protected fun words(): List<String> = views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).flatMap {
        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }
}
