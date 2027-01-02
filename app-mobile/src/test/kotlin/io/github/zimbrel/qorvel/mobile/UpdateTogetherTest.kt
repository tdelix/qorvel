package io.github.zimbrel.qorvel.mobile

import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.InstallOutcome
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import io.github.zimbrel.qorvel.tv.update.UpdateDownload
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.verified
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The in-app update over the screens of the phone: the version that is found, what is asked of the user and what the settings say of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class UpdateTogetherTest : OpenedAppTest() {
    private var files = FakeUpdateFiles(verified())
    private val installer = FakeInstaller(InstallOutcome.CANCELLED)
    private val permission = FakePermission()

    /** What the server answers, once it does. */
    private val answer = CompletableDeferred<UpdateCheck>()
    private var checks = 0

    override fun beforeTheProcess() {
        application.updates = UpdateParts(apiUrl = { null }) { scope, _, _ ->
            object : SelfUpdate {
                override val flow = UpdateFlow(scope, files, installer, permission, { ShadowSystemClock.currentTimeMillis().milliseconds }) {
                    checks++
                    answer.await()
                }

                override fun onInstallStatus(intent: Intent) = Unit
            }
        }
    }

    private val state get() = checkNotNull(graph.updates).flow.state.value

    private fun finds() {
        answer.complete(UpdateCheck.Offer(OFFER))
        waitFor("it is found") { state is UpdateState.Offered }
    }

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun leaveAndComeBack() {
        controller.pause().stop()
        compose.waitForIdle()
        controller.restart().start().resume()
        compose.waitForIdle()
    }

    private fun openApplication() {
        goTo("Settings")
        press("Application")
        waitFor("the page") { "Update" in words() }
    }

    /** The channel plays under the settings. */
    private fun askForIt() {
        watch()
        openApplication()
        answer.complete(UpdateCheck.Offer(OFFER))
        press("Update")
        waitFor("the offer") { isAsked(TITLE) }
    }

    @Test
    fun nothingComesOverTheChannelAndTheReturnOffersItBeforeTheNextOne() {
        watch()
        waitFor("it is looked for") { checks == 1 }
        finds()
        moment()
        assertFalse("over what plays", isAsked(TITLE))
        assertEquals(PlaybackState.Playing, engine.state.value)

        val engines = application.engines.size
        leaveAndComeBack()
        waitFor("the offer") { isAsked(TITLE) }
        moment()
        assertEquals("no channel is asked for under it", engines, application.engines.size)
        assertTrue(isAsked("QorveL 0.2.0 can be installed (42 MB)."))
        press("Later")
        assertFalse(isAsked(TITLE))
        waitFor("the channel") { application.engines.size == engines + 1 && engine.state.value == PlaybackState.Playing }
        assertEquals("nothing is downloaded unasked", 0, files.downloads)
    }

    @Test
    fun theSettingsSayThatAVersionWaitsAndLeadToIt() {
        watch()
        finds()
        goTo("Settings")
        waitFor("the line of the menu") { words().any { "Update available" in it } }
        press("Application")
        waitFor("which one") { "QorveL 0.2.0 can be installed (42 MB)." in words() }
        press("Update")
        waitFor("the offer") { isAsked(TITLE) }
    }

    @Test
    fun aVersionAskedForIsOfferedOverWhatPlaysDownloadedThenGivenToTheSystem() {
        installer.confirmation = Intent("confirm")
        val gate = CompletableDeferred<Unit>().also { installer.gate = it }
        askForIt()
        press("Install")
        waitFor("it is given") { installer.files.size == 1 }
        compose.waitForIdle()
        assertEquals("the screen of the system", "confirm", shadowOf(activity).nextStartedActivity?.action)
        assertTrue(isAsked("Updating QorveL"))
        gate.complete(Unit)
        waitFor("what came of it") { isAsked("Update not installed") }
        assertEquals(1, files.downloads)
        assertEquals(listOf("qorvel-20.apk"), installer.files.map { it.name })
        press("Close")
        assertFalse(isAsked("Update not installed"))
    }

    @Test
    fun aFileThatIsNotTheOneAnnouncedIsNeverGivenToTheSystem() {
        files = FakeUpdateFiles(UpdateDownload.Refused(DownloadRefusal.DIGEST_MISMATCH))
        // Made again with these files: the one of the start has the others.
        application.kill()
        askForIt()
        press("Install")
        waitFor("the refusal") { isAsked("The downloaded file was refused because it could not be verified.") }
        assertEquals(emptyList<String>(), installer.files.map { it.name })
        assertFalse("it would be the same file", isAsked("Try again"))
    }

    /** The app is behind the settings of the system meanwhile, for long: nothing is asked of who is back, and it goes on by itself. Once it is over, it is asked who watches. */
    @Test
    fun aRefusalOfTheSystemToInstallLeadsToItsSettingsThenGoesOn() {
        permission.allowed = false
        permission.settings = Intent("allow")
        val gate = CompletableDeferred<Unit>().also { installer.gate = it }
        runBlocking {
            assertTrue(graph.data.viewers.source.create("Kim", null, null).await().isMade)
            DeviceSettingStore(graph.data.database.await(), Clock.System).put("ask_who_watches", "on")
        }
        askForItOnceAnswered()
        press("Install")
        waitFor("the permission") { isAsked("Permission needed") }
        press("Open settings")
        assertEquals("allow", shadowOf(activity).nextStartedActivity?.action)
        assertEquals(0, files.downloads)

        controller.pause().stop()
        ShadowSystemClock.advanceBy(6, TimeUnit.MINUTES)
        permission.allowed = true
        controller.restart().start().resume()
        waitFor("it is downloaded and given") { installer.files.size == 1 }
        moment()
        assertFalse("who watches", isAsked(WHO))
        gate.complete(Unit)
        waitFor("who watches") { isAsked(WHO) }
        moment()
        assertFalse("one after the other", isAsked("Update not installed"))
        press("Main profile")
        waitFor("what came of it") { isAsked("Update not installed") }
    }

    /** Whether to keep the interface, then who watches, then the update: each one alone, and nothing plays under any. */
    @Test
    fun theQuestionsAndTheUpdateComeOneAfterTheOther() {
        askWhoWatches()
        application.interfaceQuestion = InterfaceQuestion(AppInterface.TV, { 0.milliseconds }, MainScope()) { if (it) activity.interfaceKept() }
        answer.complete(UpdateCheck.Offer(OFFER))
        open()
        waitFor("the interface") { isAsked(KEEP) }
        waitFor("whether to ask who watches is known") { graph.who.isAsked.value == true }
        assertAlone(KEEP, engines = 0)
        assertEquals("no version is looked for yet", 0, checks)

        press("Keep")
        waitFor("who watches") { isAsked(WHO) }
        assertAlone(WHO, engines = 0)
        assertEquals("no version is looked for yet", 0, checks)

        press("Main profile")
        waitFor("the offer") { isAsked(TITLE) }
        assertAlone(TITLE, engines = 0)
        press("Later")
        goTo("TV")
        waitFor("the channel") { application.engines.size == 1 && engine.state.value == PlaybackState.Playing }
        assertFalse(isAsked(TITLE))
    }

    @Test
    fun aVersionFoundMeanwhileIsOfferedAfterWhoWatchesOnceBackFromALongAbsence() {
        askWhoWatches()
        open()
        waitFor("who watches") { isAsked(WHO) }
        press("Main profile")
        waitFor("it plays") { application.engines.size == 1 && engine.state.value == PlaybackState.Playing }
        finds()

        controller.pause().stop()
        ShadowSystemClock.advanceBy(6, TimeUnit.MINUTES)
        controller.restart().start().resume()
        waitFor("who watches") { isAsked(WHO) }
        assertAlone(WHO, engines = 1)
        press("Main profile")
        waitFor("the offer") { isAsked(TITLE) }
        assertAlone(TITLE, engines = 1)
        press("Later")
        waitFor("the channel") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
    }

    /** From the next start on, for two profiles. */
    private fun askWhoWatches() {
        runBlocking {
            assertTrue(graph.data.viewers.source.create("Kim", null, null).await().isMade)
            DeviceSettingStore(graph.data.database.await(), Clock.System).put("ask_who_watches", "on")
        }
        application.kill()
    }

    private fun assertAlone(message: String, engines: Int) {
        moment()
        assertEquals(listOf(message), listOf(KEEP, WHO, TITLE).filter(::isAsked))
        assertEquals("a channel is asked for under it", engines, application.engines.size)
    }

    private fun askForItOnceAnswered() {
        application.kill()
        open()
        waitFor("the question") { isAsked("Who is watching?") }
        press("Main profile")
        openApplication()
        answer.complete(UpdateCheck.Offer(OFFER))
        press("Update")
        waitFor("the offer") { isAsked(TITLE) }
    }

    @Test
    fun aSearchSaysWhatItCameTo() {
        watch()
        openApplication()
        press("Update")
        waitFor("it is under way") { "Checking…" in words() }
        val installed = "Version installed: ${graph.data.appVersion}."
        assertTrue("${words()}", words().any { installed in it })
        answer.complete(UpdateCheck.UpToDate)
        waitFor("its end") { "QorveL is up to date. $installed" in words() }
        assertFalse(isAsked(TITLE))
    }

    /** As on the TV: the versions that may have more faults are for the device, whoever watches. */
    @Test
    fun aChildIsAskedForThePinBeforeTheTestVersionsAreReceived() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        fun kept() = runBlocking { DeviceSettingStore(graph.data.database.await(), Clock.System).get("update_channel") }
        watch()
        openApplication()
        press("Test versions")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        moment()
        assertEquals(null, kept())
        typePin("1379")
        waitFor("it is made") { kept() == "test" }
    }

    private companion object {
        const val TITLE = "Update available"
        const val KEEP = "Keep this interface?"
        const val WHO = "Who is watching?"
    }
}

/** The same screens in a build its store updates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class NoUpdateTogetherTest : OpenedAppTest() {
    override fun beforeTheProcess() {
        application.updates = UpdateParts(apiUrl = { null }) { _, _, _ -> null }
    }

    @Test
    fun theSettingsOfferNoUpdate() {
        watch()
        goTo("Settings")
        compose.onNode(hasText("Application") and hasClickAction()).performClick()
        waitFor("the page") { "Version" in words() }
        moment()
        assertFalse(words().any { it.contains("update", ignoreCase = true) || "Test versions" in it })
        assertTrue("the version all the same: ${words()}", graph.data.appVersion in words())
    }
}
