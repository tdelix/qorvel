package io.github.zimbrel.qorvel.mobile

import android.os.SystemClock
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** Who watches, asked as the phone or the tablet opens the app and as it comes back after a long absence. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class WhoWatchesTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers
    private val inUse get() = checkNotNull(viewers.current.value).profile
    private val asked get() = "Who is watching?" in words()

    private fun create(name: String, childPin: Pin? = null) = runBlocking {
        assertTrue(viewers.source.create(name, childPin, null).await().isMade)
        viewers.all.first().single { it.name == name }.id
    }

    private fun turnOn() = runBlocking { DeviceSettingStore(graph.data.database.await(), Clock.System).put("ask_who_watches", "on") }

    private fun isOn() = runBlocking { DeviceSettingStore(graph.data.database.await(), Clock.System).get("ask_who_watches") } == "on"

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun awaitPlaying(after: Int) = waitFor("it plays") { application.engines.size > after && engine.state.value == PlaybackState.Playing }

    private fun assertNothingOpened(engines: Int, requests: Int) {
        moment()
        assertEquals("engines", engines, application.engines.size)
        assertEquals("requests", requests, server.requestCount)
        assertFalse("a provider may be asked", graph.inFront.value)
    }

    /** The app is opened for two profiles, Kim being the other one, and the first one watches. */
    private fun watchAsOneOfTwo() {
        create("Kim")
        turnOn()
        open()
        waitFor("the question") { asked }
        press("Main profile")
        awaitPlaying(after = 0)
    }

    private fun awayFor(minutes: Long) {
        controller.pause().stop()
        ShadowSystemClock.advanceBy(minutes, TimeUnit.MINUTES)
        controller.restart().resume()
        compose.waitForIdle()
    }

    @Test
    fun nothingPlaysNorIsAskedOfAProviderUntilItIsAnswered() {
        create("Kim")
        turnOn()
        open()
        waitFor("the question") { asked }
        killed()
        val (engines, requests) = application.engines.size to server.requestCount
        assertEquals("before any answer", 0, engines)
        open()
        waitFor("the question") { asked }
        assertNothingOpened(engines, requests)
        press("Kim")
        waitFor("Kim watches") { inUse.name == "Kim" }
        awaitPlaying(engines)
        assertFalse(asked)
    }

    @Test
    fun nobodyIsAskedUnlessItIsChosenNorAboutASingleProfile() {
        watch()
        assertFalse(asked)
        turnOn()
        openOnceKilled()
        awaitPlaying(after = 1)
        assertFalse(asked)
    }

    @Test
    fun aTurnOfThePhoneAsksNothingAgain() {
        create("Kim")
        turnOn()
        open()
        waitFor("the question") { asked }
        controller.recreate()
        waitFor("the question, still") { asked }
        press("Main profile")
        awaitPlaying(after = 0)
        controller.recreate()
        moment()
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertFalse(asked)
    }

    @Test
    fun itIsAskedAgainAfterFiveMinutesAwayAndNotBefore() {
        watchAsOneOfTwo()
        var engines = application.engines.size
        awayFor(minutes = 4)
        awaitPlaying(engines)
        assertFalse(asked)
        engines = application.engines.size
        val requests = server.requestCount
        awayFor(minutes = 6)
        waitFor("the question") { asked }
        assertNothingOpened(engines, requests)
        press("Main profile")
        awaitPlaying(engines)
    }

    /** The picture is still there: nobody left. */
    @Test
    fun theSmallWindowIsNeitherCutNorAskedAboutItself() {
        watchAsOneOfTwo()
        waitFor("the window may open") { opensByItself }
        val before = engine
        goSmall()
        ShadowSystemClock.advanceBy(6, TimeUnit.MINUTES)
        moment()
        assertTrue("it plays on", engine === before && graph.live.session != null && !asked)
        comeBack()
        moment()
        assertTrue("it still does", engine === before && graph.live.session != null)
        assertFalse(asked)
    }

    /** The screen went dark over the small window, then was lit again: what played there goes on, and the app is opened again from it. */
    private fun backFromTheDarkAfter(minutes: Long) {
        watchAsOneOfTwo()
        waitFor("the window may open") { opensByItself }
        goSmall()
        val engines = application.engines.size
        controller.stop()
        ShadowSystemClock.advanceBy(minutes, TimeUnit.MINUTES)
        controller.restart()
        awaitPlaying(engines)
        assertFalse("nobody answers in the small window", asked)
        comeBack()
    }

    @Test
    fun theSmallWindowBackFromALongDarkAsksOnceItIsLarge() {
        backFromTheDarkAfter(minutes = 6)
        waitFor("the question") { asked }
        assertNothingOpened(application.engines.size, server.requestCount)
        val engines = application.engines.size
        press("Main profile")
        awaitPlaying(engines)
        goSmall()
        comeBack()
        moment()
        assertFalse("once", asked)
    }

    @Test
    fun theSmallWindowBackFromAShortDarkAsksNothing() {
        backFromTheDarkAfter(minutes = 4)
        moment()
        assertFalse(asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun anAdultWhoHasAPinGivesItToKeepWatchingByBackToo() {
        create("Kim")
        runBlocking { checkNotNull(viewers.createPin(PIN).await()) }
        turnOn()
        open()
        waitFor("the question") { asked && isAsked("PIN required") }
        listOf({ back() }, { press("Main profile") }).forEach { keep ->
            keep()
            waitFor("its PIN") { isAsked("The PIN of this profile") }
            press("Cancel")
            assertTrue(asked)
        }
        assertNothingOpened(engines = 0, requests = server.requestCount)
        back()
        waitFor("its PIN") { isAsked("The PIN of this profile") }
        typePin("2468")
        waitFor("a wrong one") { isAsked("That is not the PIN.") }
        assertTrue(application.engines.isEmpty())
        typePin("1379")
        awaitPlaying(after = 0)
        assertFalse(asked)
    }

    @Test
    fun aChildIsLeftWithAPinAndKeptWithoutOne() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        turnOn()
        open()
        waitFor("the question") { asked }
        press("Main profile")
        waitFor("its PIN") { isAsked("PIN of", substring = true) }
        press("Cancel")
        assertEquals(child, inUse.id)
        back()
        awaitPlaying(after = 0)
        assertEquals(child, inUse.id)
    }

    /** Whoever comes back to the app may be somebody else. */
    @Test
    fun aPinThatIsBeingTypedIsGoneOnceTheAppIsLeft() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        turnOn()
        open()
        waitFor("the question") { asked }
        press("Main profile")
        waitFor("its PIN") { isAsked("PIN of", substring = true) }
        compose.onNode(hasSetTextAction()).performTextInput("137")
        awayFor(minutes = 1)
        waitFor("the sheet goes") { !isAsked("PIN of", substring = true) }
        assertTrue(asked)
        assertTrue(compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        assertEquals(child, inUse.id)
    }

    /** As the merge of what another device says leaves the database. */
    private fun deletedElsewhere(child: String) = runBlocking {
        graph.data.database.await().let { database ->
            database.transaction {
                database.historyQueries.deleteByProfile(child)
                database.effectiveListQueries.deleteByProfile(child)
                database.deviceSettingQueries.replace("profile_in_use", "@choose", Clock.System.now().toEpochMilliseconds())
                database.profileQueries.deleteById(child)
            }
        }
    }

    private val askedForTheOneGone get() = isAsked("This profile was deleted", substring = true)

    @Test
    fun aChildWhoseProfileIsDeletedElsewhereIsStoppedAtOnceForTheQuestion() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        watch()
        deletedElsewhere(child)
        waitFor("the question") { askedForTheOneGone }
        waitFor("it stops") { graph.live.session == null }
        val engines = application.engines.size
        assertNothingOpened(engines, server.requestCount)
        press("Main profile")
        awaitPlaying(engines)
        assertFalse(askedForTheOneGone)
    }

    @Test
    fun theSmallWindowOfAChildWhoseProfileIsDeletedElsewhereCloses() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        watch()
        waitFor("the window may open") { opensByItself }
        goSmall()
        deletedElsewhere(child)
        waitFor("the window closes") { activity.isFinishing }
        assertEquals(null, graph.live.session)
    }

    @Test
    fun itIsChosenBesideTheProfilesAndNotByAChildAlone() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        watch()
        goTo("Settings")
        press("Profiles and sources")
        waitFor("the option") { isAsked("Ask who is watching") }
        compose.onNode(hasText("Ask who is watching") and hasClickAction()).performScrollTo()
        press("Ask who is watching")
        waitFor("its PIN") { isAsked("The PIN of this profile") }
        assertFalse(isOn())
        typePin("1379")
        waitFor("it is on") { isOn() }
    }

    private fun isAsked(text: String, substring: Boolean) = compose.onAllNodes(hasText(text, substring)).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
