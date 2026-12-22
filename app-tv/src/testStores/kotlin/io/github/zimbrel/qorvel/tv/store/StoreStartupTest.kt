package io.github.zimbrel.qorvel.tv.store

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.tv.ProfilesAppTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A build its store updates starts without asking anything of an update server, and its settings offer no update. */
@OptIn(ExperimentalTestApi::class)
class StoreStartupTest : ProfilesAppTest() {

    /** Where the GitHub build would ask for its releases: the local server, whose requests are kept. */
    private fun serveReleases() {
        app.updateApiUrl = app.address("").removeSuffix("/")
    }

    private fun updateRequests() = app.routes().filter { it.startsWith("/repos/") }

    @Test
    fun theAppStartsWithoutAskingForAnUpdate() {
        serveReleases()
        graph = app.start()
        showPortal()
        awaitCursor("Delta")
        compose.waitForIdle()

        assertNull(graph.updates)
        assertEquals("requests to the update API", emptyList<String>(), updateRequests())
    }

    /** Between the version and the last setting of the section, where Down stays: nothing of an update. */
    @Test
    fun theApplicationSectionOffersNoUpdate() {
        serveReleases()
        graph = app.start()
        showPortal()
        openSettings("Application")
        press(Remote.RIGHT)
        awaitFocus("Version")
        repeat(2) {
            press(Remote.DOWN)
            awaitFocus(START_SCREEN)
        }
        compose.onNode(hasText(SEARCH)).assertDoesNotExist()
        compose.onNode(hasText(TEST_VERSIONS)).assertDoesNotExist()
        assertEquals("requests to the update API", emptyList<String>(), updateRequests())
    }

    private companion object {
        const val START_SCREEN = "Écran au démarrage"
        const val SEARCH = "Rechercher une mise à jour"
        const val TEST_VERSIONS = "Recevoir les versions de test"
    }
}
