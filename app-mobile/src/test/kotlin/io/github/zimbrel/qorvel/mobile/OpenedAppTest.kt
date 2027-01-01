package io.github.zimbrel.qorvel.mobile

import android.app.Activity
import android.app.Application
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
    /** The app over simulated engines. */
    class LocalApplication : Application(), MobileApp {
        private val buildTime: Instant = Instant.fromEpochSeconds(0)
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

        /** What was chosen of the interface, whose choice is written nowhere here: by a thread of the data, while the test looks at it. */
        val chosen: MutableList<AppInterface?> = CopyOnWriteArrayList()
        private val interfaces = object : InterfaceChoices {
            override val setting = MutableStateFlow(InterfaceSetting(chosen = null, automatic = AppInterface.TOUCH))
            override suspend fun choose(wanted: AppInterface?) = chosen.add(wanted)
        }

        /** What is asked of the interface as the app opens, set before it does; nothing by default. */
        override var interfaceQuestion: InterfaceQuestion? = null

        /** The in-app update, set before the process starts; none by default. */
        var updates: UpdateParts? = null

        /** Whether the vault of the household is offered, set before the process starts. */
        var offersVault = IS_VAULT_OFFERED

        /** Whether each source has a list of its own, set before the process starts. */
        var isListPerSource = IS_LIST_PER_SOURCE

        private var made: Pair<MobileGraph, CoroutineScope>? = null

        override val mobileGraph: MobileGraph get() = graph

        val graph: MobileGraph
            get() = made?.first ?: MainScope().let { scope ->
                MobileGraph(this, buildTime, clock, deviceKey = key, engineIn = { _, _, _ -> FakePlaybackEngine<Surface>().also { engines += it } }, scope = scope, interfaces = interfaces, updates = updates, offersVault = offersVault, isListPerSource = isListPerSource).also { made = it to scope }
            }

        /** The system killed the process, the app behind another: what is kept of it is on the disk alone. */
        fun kill() {
            made?.let { (graph, scope) -> scope.cancel(); graph.data.close() }
            made = null
        }

        /** How many times it was asked to be opened anew. */
        var restarts = 0
            private set

        override fun restart(from: ComponentActivity) {
            restarts++
        }

        override fun openEntry(from: Activity) = error("this app has these screens alone")
    }

    /** What the system is told of the small window, and what it answers. */
    @Implements(Activity::class)
    class SystemOfTheActivity : ShadowActivity() {
        var said: PictureInPictureParams? = null
        var asked = 0
        var isSmall = false
        var wentBehind = false
        var isPinned = false

        /** Whether the recent apps show a picture of the activity. */
        var isInRecents = true
            private set

        @Implementation(minSdk = 33)
        protected fun setRecentsScreenshotEnabled(enabled: Boolean) {
            isInRecents = enabled
        }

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
            // One that is pinned to the screen stays.
            wentBehind = !isPinned
            return wentBehind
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
    /** Made when it is first asked for: it opens the database. */
    protected val graph get() = application.graph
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
        beforeTheProcess()
        graph.inFront(true)
        prepare()
    }

    /** What is on the device before the process starts. */
    protected open fun beforeTheProcess() = Unit

    /** What the app keeps before it is opened. */
    protected open fun prepare() = runBlocking<Unit> { graph.data.importer.await().import(graph.data.sources.await().addList()) }

    /** The group of the provider the channels are in. Its country, if it says one, is theirs: some have a name that is known of a channel somewhere. */
    protected open val providerGroup = "News"

    /** Adds the source the app is opened with, and gives its identifier: a list of three channels. */
    protected open suspend fun SourceRegistry.addList(): String {
        server.enqueue(MockResponse.Builder().body((1..3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"$providerGroup\",Channel $it\nhttp://stream.invalid/$it" }).build())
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
        val comes = comesWithin(1_000, { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS); Thread.sleep(10) }) { compose.waitForIdle(); condition() }
        if (!comes) throw AssertionError("never: $what; engines ${application.engines.map { it.state.value }}, screen ${graph.live.session?.playback?.value}, ${words()}")
    }

    /**
     * Lets a moment pass, on the clock of the main thread and on the others: what must not happen has the time to. The screens are waited for
     * once: in the small window, each time takes two seconds.
     */
    protected fun moment() {
        repeat(20) {
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        compose.waitForIdle()
    }

    protected fun offers(isOffered: Boolean) =
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, isOffered)

    protected fun open() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    }

    /** The app is opened, and plays the first channel. */
    protected fun watch() {
        open()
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

    /** Nobody touches anything for long enough for a channel to be one the viewer watched. */
    protected fun watchesForAWhile() {
        ShadowLooper.idleMainLooper(6, TimeUnit.SECONDS)
        moment()
    }

    /**
     * [channel], an ordinary one that plays, is watched for long enough, and that is kept: its time counts only once it is known to be ordinary,
     * and is written behind what else waits for the storage.
     */
    protected fun keepsAsWatched(channel: Channel) {
        waitFor("it is known to be an ordinary one") { graph.mayStayOver.value == channel }
        watchesForAWhile()
        waitFor("it is kept") { runBlocking { graph.data.lastWatched() }.firstOrNull() == channel }
    }

    /** The app is left, its process killed, then it is opened again. */
    protected fun openOnceKilled() {
        killed()
        open()
    }

    protected fun killed() {
        controller.pause().stop().destroy()
        application.kill()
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

    protected fun goTo(entry: String) {
        compose.onNode(hasText(entry) and isSelectable()).performClick()
        compose.waitForIdle()
    }

    /**
     * Waits for [entry] in the menu, without which nothing can be gone to: as the app opens, no screen shows before the data told, from their own
     * threads, whether to ask who watches.
     */
    protected fun awaitInTheMenu(entry: String) =
        waitFor("$entry in the menu") { compose.onAllNodes(hasText(entry) and isSelectable()).fetchSemanticsNodes().isNotEmpty() }

    protected fun isInTheMenu(entry: String) = compose.onAllNodes(hasText(entry) and isSelectable()).fetchSemanticsNodes().isNotEmpty()

    /** As the merge of what another device says leaves the database: the profile in use is a child's from then on. */
    protected fun makeItAChildElsewhere() {
        val viewers = graph.data.viewers
        val profile = checkNotNull(viewers.current.value).profile
        val now = System.currentTimeMillis()
        runBlocking { graph.data.database.await() }.profileQueries.receive(profile.name, true, null, null, null, null, null, null, now, now, profile.id)
        waitFor("it is a child's") { viewers.current.value?.profile?.isChild == true }
    }

    protected fun openGuide(group: String = "Group, ") {
        goTo("Guide")
        waitFor("the grid") { words().any { it.startsWith(group) } }
    }

    /** Whether [text] is anywhere, a question over the window included. */
    protected fun isAsked(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    protected fun typePin(pin: String) {
        compose.onNode(hasSetTextAction()).performTextInput(pin)
        compose.onNode(hasText("OK") and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** Opens the menu of a channel, or of a group, by its button. */
    protected fun openMenuOf(name: String) {
        waitFor("the menu of $name") { words().any { it.startsWith("Actions for") && name in it } }
        compose.onNode(hasContentDescription("Actions for", substring = true) and hasContentDescription(name, substring = true)).performClick()
        compose.waitForIdle()
    }

    protected fun back() {
        activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
    }

    /** What the screens wait for goes by the clock of the test. */
    protected fun passes() = compose.mainClock.advanceTimeBy(100)

    protected val surfaces get() = views().filterIsInstance<SurfaceView>()

    /** Where the picture is in the window: its top, then its bottom. */
    protected fun pictureHeights(): Pair<Int, Int> = surface().let { val at = IntArray(2); it.getLocationInWindow(at); at[1] to at[1] + it.height }

    protected fun surface(): SurfaceView = views().filterIsInstance<SurfaceView>().single()

    /** The words on the screen, those said of its signs included. The rule of the tests reads an activity in front only, not one in the small window. */
    protected fun words(): List<String> = views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).flatMap {
        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }
}
