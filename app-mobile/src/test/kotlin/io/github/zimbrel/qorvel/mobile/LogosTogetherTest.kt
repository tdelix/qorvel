package io.github.zimbrel.qorvel.mobile

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** The logos of the channels through the screens of the app, served under the account as a panel does. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class LogosTogetherTest : OpenedAppTest() {
    private val asked = CopyOnWriteArrayList<String>()

    /** The first channel has a logo, the server has not that of the second, the third has none. */
    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path.endsWith(".m3u")) return MockResponse.Builder().body(list()).build()
                asked += path.substringAfterLast('/')
                // As a real server, it takes a moment.
                return if (path.endsWith("/1.png")) MockResponse.Builder().setHeader("Content-Type", "image/png").body(Buffer().write(png())).headersDelay(300, TimeUnit.MILLISECONDS).build() else MockResponse(code = 404)
            }
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    private fun list() = (1..3).joinToString("\n", "#EXTM3U\n") {
        val logo = if (it == 3) "" else " tvg-logo=\"${server.url("/$USER/$PASSWORD/$it.png")}\""
        "#EXTINF:-1$logo group-title=\"News\",Channel $it\nhttp://stream.invalid/$it"
    }

    private fun png() = ByteArrayOutputStream().also { Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** The picture has the [name] alone; the button of its line says more. */
    private fun plays(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()

    private fun hasLogoOf(name: String) = compose.onAllNodes(hasContentDescription(name, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun eachLogoIsAskedForOnceWhateverTheScreensAndItsAddressIsToldNowhere() {
        watch()
        // A logo still on its way as the screen goes is given up, and asked for again: here they are there.
        waitFor("the logo stands for the name of what plays") { passes(); plays("Channel 1") }
        waitFor("both were asked for") { passes(); asked.size >= 2 }
        moment()
        assertTrue("the list has its names: ${words()}", words().containsAll(listOf("Channel 1", "Channel 2")))

        openGuide()
        waitFor("the logo in the guide") { passes(); hasLogoOf("Channel 1") }
        // The narrow column has the logo alone: what is touched is still read aloud by its name, with what a touch does.
        val cell = compose.onNode(hasContentDescription("Channel 1", substring = true) and hasClickAction()).fetchSemanticsNode().config
        assertEquals("Watch", cell[SemanticsActions.OnClick].label)
        assertTrue("without a logo, the name: ${words()}", words().any { "Channel 2" in it })
        goTo("Search")
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Channel")
        waitFor("what is found") { passes(); words().any { "Channel 3" in it } }
        moment()
        goTo("TV")
        waitFor("the list again") { passes(); plays("Channel 1") }
        moment()

        assertEquals("once each, the one that is not there too", listOf("1.png", "2.png"), asked.sorted())
        val said = words() + ShadowLog.getLogs().map { "${it.msg} ${it.throwable?.stackTraceToString()}" } + application.cacheDir.walk().map { it.name }
        said.forEach { text -> listOf(USER, PASSWORD).forEach { assertFalse("the address is in: ${text.take(40)}", it in text) } }
    }

    private companion object {
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-password"
    }
}
