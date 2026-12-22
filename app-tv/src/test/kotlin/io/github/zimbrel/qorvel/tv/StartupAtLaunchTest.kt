package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.device.Preparation.Step
import io.github.zimbrel.qorvel.tv.startup.STARTUP_COVER_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.core.splashscreen.R as SplashR

/** What the app shows from its launch to its first screen: the system's starting window, then the dial over the waits. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr")
@RunWith(RobolectricTestRunner::class)
class StartupAtLaunchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theDialCoversTheOpeningUntilTheFirstScreen() {
        compose.mainClock.autoAdvance = false
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(STARTUP_COVER_TAG).assertIsDisplayed()

        compose.mainClock.autoAdvance = true
        // The first launch opens on the form of the sources.
        compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
        compose.waitUntil(HANG_GUARD_MS) { compose.onAllNodes(hasTestTag(STARTUP_COVER_TAG)).fetchSemanticsNodes().isEmpty() }
        // What the system times as the start, and the bench with it, ends with the first screen, not with the dial.
        assertTrue(activity.fullyDrawnReporter.isFullyDrawnReported)
    }

    @Test
    @Config(application = PreparedQorvelApplication::class)
    fun theBenchScreenOfTheFirstLaunchEndsIt() {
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
        compose.onNodeWithTag(STARTUP_COVER_TAG).assertDoesNotExist()
    }

    @Test
    @Config(application = UnopenedQorvelApplication::class)
    fun theScreenOfDataThatDoesNotOpenEndsIt() {
        Robolectric.buildActivity(MainActivity::class.java).setup()

        compose.waitUntilExactlyOneExists(hasText("Réessayer"), HANG_GUARD_MS)
        compose.waitUntil(HANG_GUARD_MS) { compose.onAllNodes(hasTestTag(STARTUP_COVER_TAG)).fetchSemanticsNodes().isEmpty() }
    }

    /** Before the process draws anything: the brand's night blue and the sign of the icon, then the app's own theme. */
    @Test
    fun theActivityStartsOnTheBrandWindow() {
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, MainActivity::class.java), PackageManager.GET_META_DATA,
        )
        assertEquals(R.style.Theme_Qorvel_Starting, info.theme)
        assertEquals(context.getColor(R.color.ic_launcher_background), startingTheme(SplashR.attr.windowSplashScreenBackground) { getColor(0, 0) })
        assertEquals(R.drawable.ic_launcher_foreground, startingTheme(SplashR.attr.windowSplashScreenAnimatedIcon) { getResourceId(0, 0) })
        assertEquals(android.R.style.Theme_Black_NoTitleBar_Fullscreen, startingTheme(SplashR.attr.postSplashScreenTheme) { getResourceId(0, 0) })
    }

    /** One attribute at a time: several must be asked for in the order of their ids. */
    private fun <T> startingTheme(attr: Int, read: android.content.res.TypedArray.() -> T): T {
        val attrs = context.obtainStyledAttributes(R.style.Theme_Qorvel_Starting, intArrayOf(attr))
        return try {
            attrs.read()
        } finally {
            attrs.recycle()
        }
    }

    private companion object {
        const val FRAMES_MS = 64L
    }
}
