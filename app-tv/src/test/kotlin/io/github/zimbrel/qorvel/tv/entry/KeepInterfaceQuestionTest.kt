package io.github.zimbrel.qorvel.tv.entry

import android.content.Intent
import android.os.Process
import androidx.activity.ComponentDialog
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.mobile.InterfaceScreen
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowProcess
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity

/** A trial is asked about as it opens, in the interface tried: kept, or the one before comes back, by itself after fifteen seconds. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-w960dp-h540dp-land", application = KeepInterfaceQuestionTest.TryingTheTv::class)
class KeepInterfaceQuestionTest {
    open class Trying(private val from: AppInterface, private val to: AppInterface) : PlainQorvelApplication() {
        var now = 0.seconds
        override val elapsed: () -> Duration = { now }

        override fun onCreate() {
            InterfacePrefs(this).save(InterfaceState(detected = from).choose(to))
            super.onCreate()
        }
    }

    class TryingTheTv : Trying(AppInterface.TOUCH, AppInterface.TV)
    class TryingTheTouch : Trying(AppInterface.TV, AppInterface.TOUCH)

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()
    private val kept get() = InterfacePrefs(app).load()
    private val touch = InterfaceState(detected = AppInterface.TOUCH)
    private fun asked(): Intent? = shadowOf(app).nextStartedActivity

    private fun openTv(): ActivityController<MainActivity> = Robolectric.buildActivity(MainActivity::class.java).setup().also { awaitQuestion() }

    /** The entry hands over to the screens of a finger. */
    private fun openTouch(): ActivityController<TouchActivity> {
        Robolectric.buildActivity(MainActivity::class.java).create().destroy()
        assertEquals(TouchActivity::class.java.name, asked()?.component?.className)
        return Robolectric.buildActivity(TouchActivity::class.java).setup().also { awaitQuestion() }
    }

    private fun awaitQuestion() = await("the question") { compose.onAllNodes(hasText("Garder") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }

    /** What is read, or written before the app ends, is so on other threads. */
    private fun await(what: String, condition: () -> Boolean) {
        repeat(1_000) {
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun touchButton(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()

    private fun press(key: Key) = compose.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(key) }

    private fun assertOpenedAnewOnTheFormerOne() {
        assertEquals("nothing is left of the trial", touch, kept)
        var entry: Intent? = null
        await("the app is opened anew") { entry = entry ?: asked(); entry != null }
        assertEquals(RestartActivity::class.java.name, entry?.component?.className)
        ShadowLooper.idleMainLooper(20, TimeUnit.SECONDS)
        assertNull("once", asked())
    }

    @Test
    fun onTheTvNothingRunsUntilTheAnswerAndTheRemoteIsOnKeep() {
        openTv()
        compose.onNode(hasText("Garder") and hasClickAction()).assertIsFocused()
        assertFalse("no provider is asked", app.graph.inFront.value)
        compose.onNode(hasText("Garder cette interface ?")).assertExists()

        press(Key.DirectionCenter)

        await("the app goes on") { app.graph.inFront.value }
        assertEquals(InterfaceState(detected = AppInterface.TOUCH, choice = AppInterface.TV), kept)
        compose.onNode(hasText("Garder")).assertDoesNotExist()
        assertNull("nothing is opened anew", asked())
    }

    @Test
    fun theRemoteGoesBackByTheOtherButton() {
        openTv()
        press(Key.DirectionRight)
        compose.onNode(isFocused() and hasText("Revenir à l’interface téléphone et tablette")).assertExists()
        press(Key.DirectionCenter)
        assertOpenedAnewOnTheFormerOne()
    }

    /** Tried on a phone, the TV has no remote. */
    @Test
    fun aFingerKeepsTheTv() {
        openTv()
        touchButton("Garder")
        assertEquals(AppInterface.TV, kept.choice)
        await("the app goes on") { app.graph.inFront.value }
    }

    @Test
    fun aFingerGoesBackFromTheTv() {
        openTv()
        touchButton("Revenir à l’interface téléphone et tablette")
        assertOpenedAnewOnTheFormerOne()
    }

    @Test
    fun backOnTheQuestionGoesBack() {
        openTv()
        (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        assertOpenedAnewOnTheFormerOne()
    }

    @Test
    fun withoutAnAnswerTheFormerInterfaceComesBack() {
        val screen = openTv()
        after(14.seconds)
        assertTrue(kept.isTried)
        assertNull(asked())
        // Turned, or made anew by a change of the language: the time does not start again.
        screen.recreate()
        awaitQuestion()
        after(15.seconds)
        assertOpenedAnewOnTheFormerOne()
    }

    private fun after(time: Duration) {
        compose.waitForIdle()
        (app as Trying).now = time
        ShadowLooper.idleMainLooper(1_100, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    @Test
    fun behindAnotherAppItEndsAndOpensNothing() {
        openTv().pause().stop()
        after(15.seconds)
        assertEquals(touch, kept)
        await("the process ends") { ShadowProcess.wasKilled(Process.myPid()) }
        assertNull("nothing opens over the other app", asked())
    }

    /** The task was swept away: the question has no screen any more. */
    @Test
    fun withoutAnyScreenItEndsAsWell() {
        openTv().pause().stop().destroy()
        after(15.seconds)
        assertEquals(touch, kept)
        await("the process ends") { ShadowProcess.wasKilled(Process.myPid()) }
        assertNull(asked())
    }

    @Test
    fun killedDuringTheQuestionTheNextStartHasTheFormerInterface() {
        openTv()
        assertTrue(kept.isTried)
        assertEquals(AppInterface.TOUCH, InterfacePrefs(app).startRecognised().opened)
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port", application = TryingTheTouch::class)
    fun onAPhoneNothingRunsBehindTheQuestionAskedOverTheSettings() {
        openTouch()
        val graph = checkNotNull(app.mobileGraph)
        assertFalse("no provider is asked", graph.inFront.value)
        await("the page it was chosen in") { compose.onAllNodes(hasText("Apparence")).fetchSemanticsNodes().isNotEmpty() }

        touchButton("Garder")

        assertEquals(InterfaceState(detected = AppInterface.TV, choice = AppInterface.TOUCH), kept)
        assertTrue(graph.inFront.value)
        assertNull(asked())
        assertNull(app.tvGraph)
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port", application = TryingTheTouch::class)
    fun aFingerGoesBackToTheTv() {
        val screen = openTouch().get()
        assertNotNull(screen as InterfaceScreen)
        touchButton("Revenir à l’interface TV")
        assertEquals(InterfaceState(detected = AppInterface.TV), kept)
        await("the app is opened anew") { asked()?.component?.className == RestartActivity::class.java.name }
    }

    /** The entry opened over the screen of a finger, then gone, in either order the system tells of them. */
    private fun ActivityController<TouchActivity>.underTheEntry(goesFirst: Boolean) {
        pause()
        val entry = Robolectric.buildActivity(MainActivity::class.java).create()
        assertTrue(entry.get().isFinishing)
        assertEquals(TouchActivity::class.java.name, asked()?.component?.className)
        if (goesFirst) entry.destroy()
        resume()
        if (!goesFirst) entry.destroy()
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port", application = TryingTheTouch::class)
    fun aFingerGoesBackToTheTvOnceTheEntryCameOverItsScreen() {
        openTouch().underTheEntry(goesFirst = true)
        touchButton("Revenir à l’interface TV")
        assertEquals(InterfaceState(detected = AppInterface.TV), kept)
        await("the app is opened anew") { asked()?.component?.className == RestartActivity::class.java.name }
        assertFalse("not ended without a word", ShadowProcess.wasKilled(Process.myPid()))
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port", application = TryingTheTouch::class)
    fun theInterfaceIsKeptThenChangedOnceTheEntryCameOverTheScreenOfAFinger() {
        openTouch().underTheEntry(goesFirst = false)
        touchButton("Garder")
        // Answered while it is still read whether to ask who watches: the app is in front once that is known.
        await("the app goes on") { checkNotNull(app.mobileGraph).inFront.value }
        await("the page it was chosen in") { compose.onAllNodes(hasText("Interface") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        touchButton("Interface")
        await("the interfaces") { compose.onAllNodes(hasText("Pour la télécommande, à distance.") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        touchButton("Pour la télécommande, à distance.")
        await("the app is opened anew") { asked()?.component?.className == RestartActivity::class.java.name }
        assertEquals(AppInterface.TV, kept.trial?.tried)
    }

    /** The interface of a finger was tried on a TV, whose remote is all there is to answer. */
    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-land-notouch-dpad", application = TryingTheTouch::class)
    fun theRemoteAnswersOnTheInterfaceOfAFinger() {
        openTouch()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(InterfaceState(detected = AppInterface.TV), kept)
    }
}
