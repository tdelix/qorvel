package io.github.zimbrel.qorvel.tv.device

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.HomeNetwork
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.live.LiveNotice
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerScreen
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.FakeSourceManager
import io.github.zimbrel.qorvel.tv.sources.KeptSource
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.sources.SourceFailure
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceForm
import io.github.zimbrel.qorvel.tv.sources.SourceScreen
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourcesScreen
import io.github.zimbrel.qorvel.tv.sources.sampleGuide
import io.github.zimbrel.qorvel.tv.sources.sampleSource
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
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
import java.net.InetAddress

/** When the user is asked to let the app reach the home network, and what is told once they refused. Fictive addresses only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class HomeNetworkAskTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private var isClosed = true
    private val network = HomeNetwork(Dispatchers.Unconfined, { host -> listOf(InetAddress.getByAddress(host, if (host == "home.example") HOME else FAR)) }) { isClosed }

    /** What the user answers, each time they are asked. */
    private var isAllowed = false
    private var questions = 0
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            assertEquals(Manifest.permission.ACCESS_LOCAL_NETWORK, input)
            questions++
            if (isAllowed) isClosed = false
            dispatchResult(requestCode, isAllowed)
        }
    }

    private fun show(content: @Composable () -> Unit) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalHomeNetwork provides network, LocalActivityResultRegistryOwner provides owner) { QorvelTheme(content = content) }
        }
        compose.waitForIdle()
    }

    private fun press(vararg keys: Key) = keys.forEach { key ->
        compose.onAllNodes(isFocused()).onFirst().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun source(id: String, failure: RefreshFailure? = null) = KeptSource(sampleSource(id, "Source", SourceType.XTREAM, failure = failure), 1, lacksSecrets = false)

    private fun showSources(source: KeptSource?, vararg guides: Guide) = FakeSourceManager(KeptSources(listOfNotNull(source), guides.toList(), emptyList(), memoryOnly = false)).also { manager ->
        show { SourcesScreen(manager, RenderLevel.STANDARD, onForm = {}, onClose = {}) }
    }

    @Test
    fun refreshingASourceOfTheHomeAsksFirstAndGoesOnWhateverTheAnswer() {
        val manager = showSources(source("home", RefreshFailure.UNREACHABLE))
        assertEquals("on its own", 0, questions)
        assertTrue(isShown(CLOSED))
        press(Key.DirectionRight, Key.DirectionCenter)
        assertEquals(1 to listOf("refresh home"), questions to manager.asked.toList())

        isAllowed = true
        press(Key.DirectionCenter)
        assertEquals(2 to listOf("refresh home", "refresh home"), questions to manager.asked.toList())
        press(Key.DirectionCenter)
        assertEquals("allowed already", 2, questions)
    }

    @Test
    fun aSourceOfTheInternetIsNeverAskedAbout() {
        val manager = showSources(source("far", RefreshFailure.UNREACHABLE))
        press(Key.DirectionRight, Key.DirectionCenter)
        assertEquals(0 to listOf("refresh far"), questions to manager.asked.toList())
        assertFalse(isShown(CLOSED))
        assertTrue(isShown("Le serveur n’a pas pu être joint."))
    }

    @Test
    fun aGuideOfTheHomeIsAskedAboutAsItIsAdded() {
        val manager = showSources(null, sampleGuide("home", failure = RefreshFailure.UNREACHABLE))
        assertTrue(isShown(CLOSED))
        press(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)
        compose.onNode(hasSetTextAction()).performTextInput("http://home.example/guide.xml")
        assertEquals("while it is typed", 0, questions)
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
        assertEquals(1 to listOf("add http://home.example/guide.xml"), questions to manager.asked.toList())
    }

    @Test
    fun aSourceThatFailedForItIsAskedAboutOnceAndToldOfOnceRefused() {
        val flow = SourceFlow(CoroutineScope(Job()), { DataFailure.OTHER }) { awaitCancellation() }
        show { SourceScreen(SourceState.Editing(SourceForm(), failure = SourceFailure.Failed(NetException.HomeNetworkClosed())), flow, onManage = {}, onBack = {}) }
        assertEquals(1, questions)
        assertTrue(isShown(CLOSED))
    }

    @Test
    fun aStreamKeptAwaySaysWhy() {
        show { LiveNotice(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.HOME_NETWORK), retrying = false), paused = false) }
        assertTrue(isShown(CLOSED))
        assertEquals("the screen asks, not its notice", 0, questions)
    }

    private fun showMovie(asked: MutableList<Boolean>) = show {
        val source = MoviePlayerSource(
            engine = { FakePlaybackEngine<Surface>() },
            itemOf = { _, _ ->
                asked += isClosed
                if (isClosed) throw NetException.HomeNetworkClosed()
                PlaybackItem("http://stream.invalid/2001")
            },
            keep = { _, _, _ -> }, resumeOf = { null }, trackLanguages = emptyFlow(), seen = {}, announcedOf = { null },
        )
        MoviePlayerScreen(source, MovieEntry("2001", "Fictive Film", "21", "mkv"), startMs = 0, RenderLevel.STANDARD) {}
    }

    @Test
    fun aMovieKeptAwaySaysWhyOnceRefusedAndIsNotAskedAboutAgain() {
        val asked = mutableListOf<Boolean>()
        showMovie(asked)
        assertEquals(1, questions)
        assertTrue(isShown(CLOSED))
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { asked.size == 2 }
        compose.waitForIdle()
        assertEquals(1, questions)
        assertTrue(isShown(CLOSED))
    }

    @Test
    fun aMovieKeptAwayOpensOnceAllowed() {
        isAllowed = true
        val asked = mutableListOf<Boolean>()
        showMovie(asked)
        compose.waitUntil(5_000) { asked.size == 2 }
        compose.waitForIdle()
        assertEquals(1 to listOf(true, false), questions to asked)
        assertFalse(isShown(CLOSED))
    }

    @Test
    @Config(sdk = [37])
    fun theNetworkIsClosedFromAndroid17OnUntilThePermissionIsGiven() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val declared = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(Manifest.permission.ACCESS_LOCAL_NETWORK in declared)
        val graph = app.start()
        assertTrue(graph.homeNetwork.isShut)
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        assertFalse(graph.homeNetwork.isShut)
    }

    @Test
    @Config(sdk = [36])
    fun theNetworkIsOpenBefore() = assertFalse(app.start().homeNetwork.isShut)

    private companion object {
        const val CLOSED = "Cet appareil empêche QorveL de joindre votre réseau local."
        val HOME = byteArrayOf(192.toByte(), 168.toByte(), 1, 20)
        val FAR = byteArrayOf(203.toByte(), 0, 113, 7)
    }
}
