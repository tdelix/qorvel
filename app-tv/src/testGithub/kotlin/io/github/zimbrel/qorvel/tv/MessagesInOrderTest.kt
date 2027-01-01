package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.update.Abi
import io.github.zimbrel.qorvel.tv.entry.KeepInterfaceQuestionTest
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the app may ask or say as it opens on the TV: whether to keep the interface, then who watches, then the update, each one alone. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-w960dp-h540dp-land", application = MessagesInOrderTest.TryingWithReleases::class)
class MessagesInOrderTest {
    class TryingWithReleases : KeepInterfaceQuestionTest.Trying(AppInterface.TOUCH, AppInterface.TV) {
        public override var updateApiUrl: String? = null
    }

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: TryingWithReleases = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.target) {
                "/repos/zimbrel/qorvel/releases/latest" -> MockResponse(
                    body = """{"tag_name":"v9","prerelease":false,"draft":false,"assets":[
                        {"name":"qorvel-update.json","browser_download_url":"${server.url("/manifest")}","size":1},
                        {"name":"qorvel.apk","browser_download_url":"${server.url("/apk")}","size":41500000}]}""",
                )
                "/manifest" -> manifest()
                else -> MockResponse(code = 404)
            }
        }
        server.start()
        app.updateApiUrl = server.url("").toString().removeSuffix("/")
    }

    @After
    fun tearDown() = server.close()

    /** The next version for the ABI the installed versionCode names. */
    private fun manifest(): MockResponse {
        @Suppress("DEPRECATION")
        val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
        val next = (installed / 10 + 1) * 10 + installed % 10
        return MockResponse(
            body = """{"format":1,"apks":[{"abi":"${checkNotNull(Abi.ofVersionCode(installed)).id}","versionCode":$next,"versionName":"9.0.0",
                "file":"qorvel.apk","size":41500000,"sha256":"${"a".repeat(64)}"}]}""",
        )
    }

    private fun assertAlone(message: String) {
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(listOf(message), listOf(KEEP, WHO, OFFER).filter { compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() })
        assertFalse("something plays under it", app.graph.priority.isPlaying)
    }

    private fun press(text: String) = compose.onNode(hasText(text) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun theQuestionsAndTheUpdateComeOneAfterTheOther() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntilExactlyOneExists(hasText(KEEP), HANG_GUARD_MS)
            runBlocking {
                assertTrue(app.graph.createProfile("Léa").await().isMade)
                app.graph.askWhoWatches(isOn = true).await()
            }
            assertAlone(KEEP)

            press("Garder")
            compose.waitUntilExactlyOneExists(hasText(WHO), HANG_GUARD_MS)
            assertAlone(WHO)
            assertEquals("no version is looked for yet", 0, server.requestCount)

            press("Profil principal")
            compose.waitUntilExactlyOneExists(hasText(OFFER), HANG_GUARD_MS)
            assertAlone(OFFER)
        }
    }

    private companion object {
        const val KEEP = "Garder cette interface ?"
        const val WHO = "Qui regarde ?"
        const val OFFER = "Mise à jour disponible"
    }
}
