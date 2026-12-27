package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.device.Preparation.Step
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app as shipped, its first-launch bench on: the preparation screen, then the first screen. */
open class PreparedQorvelApplication : QorvelApplication() {
    override fun installTlsProvider() = Unit
    override val toldInterface: AppInterface = AppInterface.TV

    /** Never GitHub: nothing answers on this port. */
    override val updateApiUrl: String = "http://127.0.0.1:1"
}

/** The same with a folder in the place of its database. */
class UnopenedQorvelApplication : PreparedQorvelApplication() {
    override fun onCreate() {
        getDatabasePath(DriverFactory.DATABASE_NAME).mkdirs()
        super.onCreate()
    }
}

@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr", application = PreparedQorvelApplication::class)
@RunWith(RobolectricTestRunner::class)
class PreparationAtLaunchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun theFirstLaunchPreparesTheAppThenShowsItsFirstScreen() {
        val graph = ApplicationProvider.getApplicationContext<QorvelApplication>().graph
        // By hand: the rule would run the whole bench before the first look at the screen.
        compose.mainClock.autoAdvance = false
        Robolectric.buildActivity(MainActivity::class.java).setup()
        runBlocking { graph.renderLevels.await() }
        compose.waitUntil(HANG_GUARD_MS) {
            compose.mainClock.advanceTimeByFrame()
            graph.preparation.step.value != Step.CHECKING
        }
        compose.mainClock.advanceTimeBy(FRAMES_MS)
        compose.onNodeWithText("Préparation de QorveL").assertIsDisplayed()
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)

        assertEquals(Step.DONE, graph.preparation.step.value)
        compose.waitUntil(HANG_GUARD_MS) { runBlocking { !graph.benchDue() } }
    }

    /** The database does not open: no bench, and the failure is said rather than hidden behind the preparation. */
    @Test
    @Config(application = UnopenedQorvelApplication::class)
    fun aDatabaseThatDoesNotOpenLeavesThePreparationForTheFailure() {
        val graph = ApplicationProvider.getApplicationContext<QorvelApplication>().graph
        Robolectric.buildActivity(MainActivity::class.java).setup()

        compose.waitUntilExactlyOneExists(hasText("Réessayer"), HANG_GUARD_MS)

        assertEquals(Step.DONE, graph.preparation.step.value)
        compose.onNodeWithText("Préparation de QorveL").assertDoesNotExist()
    }

    private companion object {
        const val FRAMES_MS = 64L
    }
}
