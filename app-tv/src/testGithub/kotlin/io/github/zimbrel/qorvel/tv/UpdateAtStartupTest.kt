package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentDialog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.update.Abi
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.update.UpdateState
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The app looks for a newer release by itself when it starts, through its real graph. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr")
class UpdateAtStartupTest {

    // The v2 rule: the v1 one may recompose on the I/O thread that emits a state, where no Dialog can be built.
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: TestQorvelApplication = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()

    /** Let go by the streams held, as the test ends. */
    private val closing = CountDownLatch(1)

    @Before
    fun setUp() {
        server.start()
        app.updateApiUrl = server.url("").toString().removeSuffix("/")
    }

    @After
    fun tearDown() {
        closing.countDown()
        server.close()
    }

    private fun release() = MockResponse(
        body = """{"tag_name":"v9","prerelease":false,"draft":false,"assets":[
            {"name":"qorvel-update.json","browser_download_url":"${server.url("/manifest")}","size":1},
            {"name":"qorvel.apk","browser_download_url":"${server.url("/apk")}","size":41500000}]}""",
    )

    /** The next version for the ABI the installed versionCode names. */
    private fun manifest(): MockResponse {
        @Suppress("DEPRECATION")
        val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
        val next = (installed / 10 + 1) * 10 + installed % 10
        val abi = checkNotNull(Abi.ofVersionCode(installed)).id
        return MockResponse(
            body = """{"format":1,"apks":[{"abi":"$abi","versionCode":$next,"versionName":"9.0.0",
                "file":"qorvel.apk","size":41500000,"sha256":"${"a".repeat(64)}"}]}""",
        )
    }

    @Test
    fun aNewerReleaseIsOfferedAtStartup() {
        server.enqueue(release())
        server.enqueue(manifest())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntilExactlyOneExists(hasText(OFFER), HANG_GUARD_MS)
        }
        assertEquals("/repos/zimbrel/qorvel/releases/latest", server.takeRequest().target)
        assertEquals("the APK waits for the user", 2, server.requestCount)
    }

    /** Never over the whole screen; over the list or the guide, the window playing or not. */
    @Test
    fun anOfferFoundDuringAPlaybackOnTheWholeScreenWaitsForTheListWhereTheWindowPlays() {
        val playing = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target == "/list.m3u" -> MockResponse(body = "#EXTM3U\n#EXTINF:-1,Alpha\n${server.url("/1.ts")}\n")
                // Loading until the end: a failure would bring the banner back between the two presses of leaveLive, when the player's threads say so.
                request.target == "/1.ts" -> heldStream(closing)
                request.target == "/manifest" -> manifest()
                request.target.startsWith("/repos/") -> {
                    playing.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
                    release()
                }
                else -> MockResponse(code = 404)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput(server.url("/list.m3u").toString())
            compose.onNodeWithText("Charger").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntilExactlyOneExists(channelRow("Alpha"), HANG_GUARD_MS)
            // In the window, then on the whole screen.
            watchFullScreen {
                compose.onNode(channelRow("Alpha")).performSemanticsAction(SemanticsActions.OnClick)
                compose.waitForIdle()
            }
            compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), HANG_GUARD_MS)
            compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertDoesNotExist()

            playing.countDown()
            compose.waitUntil(HANG_GUARD_MS) { checkNotNull(app.graph.updates).state.value is UpdateState.Offered }
            compose.waitForIdle()
            compose.onNode(hasText(OFFER)).assertDoesNotExist()

            val back = { scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; Unit }
            // The channel plays on in the window above the list: the offer comes over it.
            leaveLive(compose, back)
            compose.waitUntilExactlyOneExists(hasText(OFFER), HANG_GUARD_MS)
            compose.onNode(hasTestTag(INSET_TAG)).assertExists()
            assertTrue(app.graph.priority.isPlaying)
        }
    }

    /** One window at a time: an offer found while the app asks whether to leave waits for the answer. */
    @Test
    fun anOfferFoundWhileTheAppAsksToLeaveWaitsForTheAnswer() {
        val asked = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target == "/list.m3u" -> MockResponse(body = "#EXTM3U\n#EXTINF:-1,Alpha\n${server.url("/1.ts")}\n")
                request.target == "/manifest" -> manifest()
                request.target.startsWith("/repos/") -> {
                    asked.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
                    release()
                }
                else -> MockResponse(code = 404)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).performTextInput(server.url("/list.m3u").toString())
            compose.onNodeWithText("Charger").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntilExactlyOneExists(channelRow("Alpha"), HANG_GUARD_MS)
            leaveTheList(compose) { scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } }
            compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), HANG_GUARD_MS)

            asked.countDown()
            compose.waitUntil(HANG_GUARD_MS) { checkNotNull(app.graph.updates).state.value is UpdateState.Offered }
            compose.waitForIdle()
            compose.onNode(hasText(OFFER)).assertDoesNotExist()

            compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
            compose.waitUntilExactlyOneExists(hasText(OFFER), HANG_GUARD_MS)
            compose.onNode(hasTestTag(QUIT_DIALOG_TAG)).assertDoesNotExist()
        }
    }

    @Test
    fun withoutAStableReleaseNothingIsShown() {
        // GitHub answers 404 to /releases/latest while there are only pre-releases.
        server.enqueue(MockResponse(code = 404))
        ActivityScenario.launch(MainActivity::class.java).use {
            // The screens come once it is known whether to ask who watches: the main thread is not to be held before.
            compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
            assertNotNull("no check", server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS))
            compose.waitForIdle()
            compose.onNode(hasText("Mise à jour", substring = true)).assertDoesNotExist()
            compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
            compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertIsDisplayed()
        }
    }

    private companion object {
        const val OFFER = "QorveL 9.0.0 peut être installée (42 Mo)."
    }
}
