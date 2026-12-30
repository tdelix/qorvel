package io.github.zimbrel.qorvel.tv.entry

import android.content.pm.PackageManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.tv.ADDRESS_FIELD_TAG
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity

/** A device that nothing tells a TV from a tablet: its user is asked, before anything of the app is opened. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-w960dp-h540dp-land", application = PlainQorvelApplication::class)
class FirstInterfaceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()
    private val kept get() = InterfacePrefs(app).load()

    private fun open() = Robolectric.buildActivity(MainActivity::class.java).setup()

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun assertNothingIsOpened() {
        assertNull(app.tvGraph)
        assertNull(app.mobileGraph)
        assertFalse("it would tell of an app already there", app.getDatabasePath(DriverFactory.DATABASE_NAME).exists())
        assertEquals("nothing is kept", InterfaceState(), kept)
    }

    @Test
    fun theUserIsAskedBeforeAnythingIsOpenedAndForAsLongAsNeeded() {
        open()
        button("TV").assertIsFocused()
        button("Téléphone et tablette").assertExists()
        ShadowLooper.idleMainLooper(1, TimeUnit.HOURS)
        button("TV").assertIsFocused()
        assertNothingIsOpened()
    }

    /** The remote is on the TV as the question comes: OK alone answers. */
    @Test
    fun theTvIsOpenedInTheSameProcessAndNothingIsAskedAgain() {
        val screen = open()
        compose.onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(InterfaceState(detected = AppInterface.TV), kept)
        compose.waitUntilExactlyOneExists(hasTestTag(ADDRESS_FIELD_TAG), HANG_GUARD_MS)
        assertTrue("it is in front", app.graph.inFront.value)
        assertNull("the same screen goes on", shadowOf(app).nextStartedActivity)
        compose.runOnIdle { screen.pause().stop() }
        assertFalse(app.graph.inFront.value)
        assertEquals("the next start", AppInterface.TV, InterfacePrefs(app).startRecognised { error("asked again") }.opened)
    }

    @Test
    fun aFingerOpensTheOtherOne() {
        val screen = open()
        button("Téléphone et tablette").performClick()
        assertEquals(InterfaceState(detected = AppInterface.TOUCH), kept)
        assertEquals(TouchActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
        assertTrue(screen.get().isFinishing)
        assertNotNull(app.mobileGraph)
        assertNull("one graph alone", app.tvGraph)
    }

    @Test
    fun leftWithoutAnAnswerItIsAskedAgain() {
        val screen = open()
        compose.runOnIdle { screen.get().onBackPressedDispatcher.onBackPressed() }
        assertTrue(screen.get().isFinishing)
        screen.pause().stop().destroy()
        assertNothingIsOpened()
        open()
        button("TV").assertIsFocused()
        assertNothingIsOpened()
    }

    /** The app of a TV that was already there, on a box without the mark of one. */
    @Test
    @Config(application = AlreadyThere::class)
    fun theAppAlreadyThereIsNeverAsked() {
        assertNotNull(app.tvGraph)
        open()
        button("Téléphone et tablette").assertDoesNotExist()
        assertEquals(InterfaceState(detected = AppInterface.TV), kept)
    }

    class AlreadyThere : PlainQorvelApplication() {
        override fun onCreate() {
            getDatabasePath(DriverFactory.DATABASE_NAME).apply { checkNotNull(parentFile).mkdirs() }.writeText("")
            super.onCreate()
        }
    }

    /** What is recognised is not asked. */
    @Test
    @Config(application = APhone::class)
    fun aPhoneIsNotAsked() {
        assertEquals(AppInterface.TOUCH, app.opened)
        open()
        assertEquals(TouchActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
    }

    class APhone : PlainQorvelApplication() {
        override fun onCreate() {
            listOf(PackageManager.FEATURE_TELEPHONY, PackageManager.FEATURE_TOUCHSCREEN).forEach { shadowOf(packageManager).setSystemFeature(it, true) }
            super.onCreate()
        }
    }
}
