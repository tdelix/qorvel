package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.update.Abi
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The version installed and the search for an update, in the settings of the whole app. */
@OptIn(ExperimentalTestApi::class)
class UpdateSearchTest : ProfilesAppTest() {

    private val asked = AtomicInteger()

    /** As the graph reads them: name, then code. */
    @Suppress("DEPRECATION")
    private val installed = SecondGraphContext().let { it.packageManager.getPackageInfo(it.packageName, 0) }.let { it.versionName to it.versionCode }

    /** The releases are read from the local server, which answers [latest] to each check of the stable channel. */
    private fun serveReleases(latest: () -> MockResponse) {
        app.updateApiUrl = app.address("").removeSuffix("/")
        app.answer(LATEST) { asked.incrementAndGet(); latest() }
    }

    private fun release() = MockResponse(
        body = """{"tag_name":"v9","prerelease":false,"draft":false,"assets":[
            {"name":"qorvel-update.json","browser_download_url":"${app.address("/manifest")}","size":1},
            {"name":"qorvel.apk","browser_download_url":"${app.address("/apk")}","size":41500000}]}""",
    )

    /** The next version for the ABI the installed versionCode names. */
    private fun manifest(): String {
        val code = installed.second
        val next = (code / 10 + 1) * 10 + code % 10
        val abi = checkNotNull(Abi.ofVersionCode(code)).id
        return """{"format":1,"apks":[{"abi":"$abi","versionCode":$next,"versionName":"9.0.0",
            "file":"qorvel.apk","size":41500000,"sha256":"${"a".repeat(64)}"}]}"""
    }

    private fun start() {
        graph = app.start()
        showPortal()
    }

    /** On the search, from the list. */
    private fun toTheSearch() {
        openSettings("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
        press(Remote.DOWN)
        awaitFocus(SEARCH)
    }

    private fun awaitSaid(text: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(SEARCH) and hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theApplicationStartsWithTheVersionThenTheSearch() {
        serveReleases { MockResponse(code = 404) }
        start()
        openSettings("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
        compose.onNode(isFocused() and hasText("${installed.first} (${installed.second})")).assertExists()
        press(Remote.OK)
        compose.waitForIdle()
        awaitFocus("Version")
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
        press(Remote.DOWN)
        awaitFocus(SEARCH)
        press(Remote.DOWN)
        awaitFocus("Recevoir les versions de test")
    }

    /** Its answer: no stable version is published yet, GitHub has no latest release. */
    @Test
    fun aSearchDuringTheOpeningCheckWaitsForItsAnswer() {
        val held = CountDownLatch(1)
        serveReleases {
            held.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(code = 404)
        }
        start()
        toTheSearch()
        press(Remote.OK)
        awaitSaid("Recherche…")
        press(Remote.OK)
        held.countDown()
        awaitSaid("QorveL est à jour")
        assertEquals("one request in flight at most", 1, asked.get())
    }

    /** That of the opening, less than a minute old: given again, without asking the server twice. */
    @Test
    fun aRefusalIsSaidWithoutItsAddressNorItsBodyAndGivenAgain() {
        serveReleases { MockResponse(code = 500, body = "secret detail") }
        start()
        toTheSearch()
        press(Remote.OK)
        awaitSaid("La recherche n’a pas abouti. Réessayez plus tard.")
        press(Remote.OK)
        compose.waitForIdle()
        assertEquals(1, asked.get())
        compose.onNode(hasText("secret detail", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("127.0.0.1", substring = true)).assertDoesNotExist()
    }

    @Test
    fun noServerAnswering() {
        start()
        toTheSearch()
        press(Remote.OK)
        awaitSaid("Aucune réponse du serveur de mise à jour.")
    }

    @Test
    fun anOfferPutOffComesBackWhenTheUserSearches() {
        serveReleases { release() }
        app.answer("/manifest", manifest())
        start()
        compose.waitUntilExactlyOneExists(hasText(OFFER), TIMEOUT_MS)
        compose.onNodeWithText("Plus tard").performSemanticsAction(SemanticsActions.OnClick)
        awaitNoDialog()
        awaitCursor("Delta")
        toTheSearch()
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasText(OFFER), TIMEOUT_MS)
        assertEquals(1, asked.get())
    }

    /** As the offer, which shows to a child too; the channel of the device keeps its PIN. */
    @Test
    fun aChildSearchesWithoutItsPin() {
        start()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        toTheSearch()
        press(Remote.OK)
        awaitSaid("Aucune réponse du serveur de mise à jour.")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        press(Remote.DOWN, Remote.OK)
        awaitPin()
    }

    private companion object {
        const val SEARCH = "Rechercher une mise à jour"
        const val LATEST = "/repos/zimbrel/qorvel/releases/latest"
        const val OFFER = "QorveL 9.0.0 peut être installée (42 Mo)."
    }
}
