package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.startup.LocalStartupCover
import io.github.zimbrel.qorvel.tv.startup.StartupCoverState
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The screens the app may open on, each of which ends the dial of the opening; the waits before them do not. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class StartupFirstScreensTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val cover = StartupCoverState()

    @Test
    fun theListOfChannelsEndsItOnceItShows() {
        val graph = app.start()
        app.servePortal()
        runBlocking {
            val resolved = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
            val id = graph.sources.await().add(resolved.addresses.single().host.substringBefore(':'), resolved.addresses.single(), resolved.secrets)
            graph.importer.await().import(id)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalStartupCover provides cover) { QorvelTheme { QorvelApp(graph, "") } }
        }
        compose.waitForIdle()
        assertTrue("the database and the lists are still being read", cover.isShown || isListShown())

        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Delta"), TIMEOUT_MS)
        compose.waitForIdle()
        assertFalse(cover.isShown)
    }

    private fun isListShown() = compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty()
}
