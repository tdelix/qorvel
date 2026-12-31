package io.github.zimbrel.qorvel.mobile

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.WindowManager
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.ui.AndroidClipboard
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock

/**
 * A vault made on a phone whose password manager and whose mail are other apps: the activity is stopped and started again each time, as the system does. No word is
 * typed. Its words open nothing, and its storage is nowhere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w400dp-h1600dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class VaultTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers
    private val manager get() = application.getSystemService(ClipboardManager::class.java)
    private fun held() = manager.primaryClip?.getItemAt(0)?.text?.toString()

    override fun beforeTheProcess() {
        application.offersVault = true
    }

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().run { runCatching { performScrollTo() }; performClick() }
        compose.waitForIdle()
    }

    private fun shows(text: String) = words().any { text in it }

    private fun see(text: String) = waitFor(text) { shows(text) }

    private fun toTheVault() {
        waitFor("the menu") { compose.onAllNodes(hasText("Settings") and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
        goTo("Settings")
        press("Profiles and sources")
        // With several profiles a line comes above it once they are read: a touch that it moves away from is none.
        val areSeveral = runBlocking { viewers.all.first().size > 1 }
        waitFor("the lines above it") { shows("Ask who is watching") == areSeveral }
        press("Vault")
    }

    private fun toTheWords() {
        press("Make a vault")
        press("Show the 24 words")
        see("24. ")
    }

    private fun allWords() = (1..24).map { place -> words().first { it.startsWith("$place. ") }.substringAfter(". ") }

    private fun awayFor(minutes: Long, meanwhile: () -> Unit = {}) {
        controller.pause().stop()
        moment()
        ShadowSystemClock.advanceBy(minutes, TimeUnit.MINUTES)
        meanwhile()
        controller.restart().resume()
        moment()
    }

    private fun fill(field: String, text: String) {
        compose.onNode(hasContentDescription(field) and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
    }

    private val isSecret get() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun aVaultIsMadeAndSentToItsStorageWithoutAWordTyped() {
        open()
        toTheVault()
        toTheWords()
        val all = allWords()
        assertTrue(isSecret)
        press("Copy the 24 words")
        see("Copied.")
        assertEquals(all.joinToString(" "), held())
        assertTrue(manager.primaryClipDescription!!.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))

        // To the password manager and back.
        awayFor(minutes = 1)
        assertEquals(all, allWords())
        assertTrue(isSecret)
        press("They are saved, make the vault")
        see("not asked for again")
        assertTrue(all.none { word -> words().any { it == word } })

        // For the creation code, in the mail.
        awayFor(minutes = 3) { manager.setPrimaryClip(ClipData.newPlainText("", "fictive-code")) }
        press("Connect a storage")
        fill("Address of the storage", "storage.invalid")
        awayFor(minutes = 1)
        fill("Creation code", checkNotNull(held()))
        press("Continue")
        see("did not answer")
        // Neither the words, nor what was typed, are asked for again.
        assertFalse(shows("24 words are needed"))
        assertFalse(shows("Paste the 24 words"))
        assertEquals("what the user copied is theirs", "fictive-code", held())
        awayFor(minutes = 10)
        see("your 24 words are needed")
    }

    /** The system may end the activity behind another app: the process alone has the words. */
    @Test
    fun theWordsAreThereForAnActivityMadeAnew() {
        open()
        toTheVault()
        toTheWords()
        val all = allWords()
        controller.pause().stop().destroy()
        moment()
        ShadowSystemClock.advanceBy(2, TimeUnit.MINUTES)
        open()
        toTheVault()
        see("24. ")
        assertEquals(all, allWords())
    }

    @Test
    fun theWordsAreGoneAfterTenMinutesAndThatIsSaid() {
        open()
        toTheVault()
        toTheWords()
        val first = "1. ${allWords()[0]}"
        press("Copy the 24 words")
        see("Copied.")
        awayFor(minutes = 10)
        see("worth nothing any more")
        assertFalse(shows(first))
        waitFor("the copy is taken out") { held().isNullOrEmpty() }
    }

    /** One touch too many on the menu is not to make what was kept worth nothing. */
    @Test
    fun theMenuAsksBeforeTheWordsAreLost() {
        open()
        toTheVault()
        toTheWords()
        val first = "1. ${allWords()[0]}"
        goTo("Settings")
        see(first)
        goTo("Guide")
        see("Stop making the vault?")
        press("Go on")
        see(first)
        goTo("Guide")
        press("Stop")
        assertFalse(shows("Stop making the vault?"))
        toTheVault()
        see("worth nothing any more")
    }

    /** Its channel is watched once the words are given up, and not under the question. */
    @Test
    fun aReminderAsksBeforeTheWordsAreLost() {
        watch()
        toTheVault()
        toTheWords()
        remind()
        waitFor("the reminder is told") { shows("Night Film") }
        compose.mainClock.advanceTimeBy(1_000)
        press("Watch")
        see("Stop making the vault?")
        moment()
        assertFalse("nothing is left yet", playsTheSecond())
        press("Stop")
        waitFor("its channel plays") { playsTheSecond() }
        assertFalse(shows("24. "))
    }

    /** Of a programme of the second channel, which is on. */
    private fun remind() = runBlocking {
        val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
        val channel = list.channels.entries.single { it.value.name == "Channel 2" }.key
        val start = Clock.System.now() - 1.minutes
        graph.data.remind(channel, ListedProgramme(start, start + 2.hours, "Night Film")).await()
    }

    private fun playsTheSecond() = application.engines.any { it.item?.url == "http://stream.invalid/2" }

    @Test
    fun theWordsAreGoneWithTheProcessAndThatIsSaid() {
        open()
        toTheVault()
        toTheWords()
        killed()
        open()
        toTheVault()
        see("worth nothing any more")
    }

    /** Asked who watches: nothing of the vault shows before, and it is there for the one who began alone. */
    @Test
    fun whoeverIsAskedWhoWatchesSeesNoWordBefore() {
        runBlocking {
            assertTrue(viewers.source.create("Kim", null, null).await())
            viewers.all.first { it.size == 2 }
            DeviceSettingStore(graph.data.database.await(), Clock.System).put("ask_who_watches", "on")
        }
        open()
        press("Main profile")
        toTheVault()
        toTheWords()
        val first = "1. ${allWords()[0]}"
        awayFor(minutes = 6)
        see("Who is watching?")
        assertFalse(shows(first))
        press("Main profile")
        toTheVault()
        see(first)
        awayFor(minutes = 6)
        press("Kim")
        toTheVault()
        see("Make a vault")
        assertFalse(shows(first))
        val again = graph.data.viewers.current.value!!.profile.name
        assertEquals("Kim", again)
    }

    @Test
    fun aChildGivesItsPinBeforeTheWordsShowAgain() {
        runBlocking {
            assertTrue(viewers.source.create("Tim", Pin.of("1379")!!, null).await())
            assertTrue(viewers.use(viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id).await())
        }
        open()
        toTheVault()
        waitFor("it is asked for first") { isAsked("The PIN of this profile") }
        assertFalse(isAsked("Make a vault"))
        typePin("1379")
        toTheWords()
        val first = "1. ${allWords()[0]}"
        awayFor(minutes = 1)
        assertFalse(shows(first))
        press("Vault")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        assertFalse(shows(first))
        typePin("1379")
        see(first)
    }

    /** Copied from a password manager: what is there goes with the app each time. */
    @Test
    fun aChildsForgottenPinIsReplacedByTheWordsAlone() {
        open()
        toTheVault()
        toTheWords()
        val all = allWords().joinToString(" ")
        press("They are saved, make the vault")
        see("not asked for again")
        runBlocking {
            assertTrue(viewers.source.create("Tim", Pin.of("1379")!!, null).await())
            assertTrue(viewers.use(viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id).await())
        }
        fun askedForTheWords() {
            waitFor("the PIN is asked for") { isAsked("The PIN of this profile") }
            press("Forgotten?")
            waitFor("they are offered") { isAsked("Use the 24 words") }
            assertFalse(compose.onAllNodes(hasText("erase the data", substring = true)).fetchSemanticsNodes().isNotEmpty())
            press("Use the 24 words")
            waitFor("they are asked for") { isAsked("Type word 1") }
        }
        toTheVault()
        askedForTheWords()
        assertTrue(isSecret)
        assertTrue(checkNotNull(ShadowDialog.getLatestDialog().window).attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        awayFor(minutes = 1) { manager.setPrimaryClip(ClipData.newPlainText("", all)) }
        assertFalse(isAsked("Type word 1") || isAsked("The PIN of this profile"))

        press("Vault")
        askedForTheWords()
        press("Paste the 24 words")
        waitFor("the new one is asked for") { isAsked("New PIN of this profile") }
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("8642")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("8642")
        press("Save")
        waitFor("it is kept") { isAsked("The new PIN is saved.") }
        press("Close")
        waitFor("it opened nothing") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("the former one is wrong") { isAsked("That is not the PIN.") }
        typePin("8642")
        waitFor("the vault") { !isAsked("The PIN of this profile") }
    }

    /** Its text is not read to know whether it is ours. */
    @Test
    fun aCopyIsKnownByItsMarkAlone() = runBlocking {
        val clipboard = AndroidClipboard(application)
        assertNull(clipboard.isOurs())
        assertTrue(clipboard.put("fictive"))
        assertEquals(true, clipboard.isOurs())
        assertEquals("fictive", clipboard.read())
        manager.setPrimaryClip(ClipData.newPlainText("", "fictive"))
        assertEquals(false, clipboard.isOurs())
        clipboard.put("fictive")
        clipboard.clear()
        assertNull(held())
    }

    @Test
    @Config(sdk = [26])
    fun aCopyIsMarkedAndTakenOutBeforeAndroid9AsWell() = runBlocking {
        val clipboard = AndroidClipboard(application)
        assertTrue(clipboard.put("fictive"))
        assertTrue(manager.primaryClipDescription!!.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        clipboard.clear()
        assertEquals("", held())
    }
}
