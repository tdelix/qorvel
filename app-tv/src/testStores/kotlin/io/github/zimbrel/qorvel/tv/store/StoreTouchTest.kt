package io.github.zimbrel.qorvel.tv.store

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import io.github.zimbrel.qorvel.tv.entry.TouchReleasesApplication
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A build its store updates, on the interface of a finger: it asks nothing of an update server, and its settings offer no update. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-w360dp-h800dp", application = TouchReleasesApplication::class)
class StoreTouchTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun nothingIsAskedOfAnUpdateServerNorOffered() {
        val app: TouchReleasesApplication = ApplicationProvider.getApplicationContext()
        MockWebServer().use { server ->
            server.start()
            // Where the GitHub build would ask for its releases.
            app.updateApiUrl = server.url("").toString().removeSuffix("/")
            ActivityScenario.launch(TouchActivity::class.java).use {
                compose.waitUntilExactlyOneExists(hasText("Réglages") and isSelectable(), HANG_GUARD_MS)
                compose.onNode(hasText("Réglages") and isSelectable()).performClick()
                compose.waitUntilExactlyOneExists(hasText("Application") and hasClickAction(), HANG_GUARD_MS)
                compose.onNode(hasText("Application") and hasClickAction()).performClick()
                compose.waitUntilExactlyOneExists(hasText("Version"), HANG_GUARD_MS)
                listOf("Mise à jour", "Rechercher une mise à jour", "Versions de test").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
                assertNull(checkNotNull(app.mobileGraph).selfUpdate)
            }
            assertEquals(0, server.requestCount)
        }
    }
}
