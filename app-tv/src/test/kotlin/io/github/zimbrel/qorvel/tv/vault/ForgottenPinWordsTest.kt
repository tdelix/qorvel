package io.github.zimbrel.qorvel.tv.vault

import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.core.vault.WordsForPinState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The 24 words in place of a forgotten PIN, with the keys of the remote alone. They open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ForgottenPinWordsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val typed = mutableListOf<String>()
    private var end: WordsForPinAttempt = WordsForPinAttempt.Wrong(Duration.ZERO)
    private var left = Duration.ZERO
    private var given = 0
    private var isThere by mutableStateOf(true)

    private fun open() {
        remote.open { if (isThere) ForgottenPinWordsDialog({ typed += it; end }, { left }, onRight = { given++ }, onClose = { isThere = false }) }
        remote.shows("Les 24 mots de votre coffre")
        remote.shows("Tapez le mot 1")
    }

    private fun typeAll() = FakeWords.WORDS.forEach(remote::word)

    /** Of the dialog, which has a window of its own. */
    private fun back() {
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun noPictureIsTakenOfThem() {
        open()
        assertNotEquals(0, checkNotNull(ShadowDialog.getLatestDialog().window).attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test
    fun wrongOnesSayNothingOfWhichAndAreCorrected() {
        open()
        typeAll()
        assertEquals(listOf(FakeWords.WORDS.joinToString(" ")), typed)
        remote.shows("Ces mots ne donnent pas de nouveau code.")
        remote.focusIsOn("1. orange")
        remote.ok()
        remote.shows("Tapez le mot 1")
        remote.word("zoo")
        assertEquals("each time costs a try", 1, typed.size)
        remote.ok()
        assertEquals("zoo", typed.last().substringBefore(" "))
        assertEquals(0, given)
    }

    @Test
    fun theWaitIsTold() {
        left = 4.minutes
        open()
        remote.shows("Trop d’erreurs. Nouvel essai dans 4 min.")
    }

    @Test
    fun aDeviceThatLostItsPlaceMeanwhileSaysSo() {
        end = WordsForPinAttempt.NotAsked(WordsForPinState.REMOVED)
        open()
        typeAll()
        remote.shows("Cet appareil n’a plus sa place dans le coffre")
        remote.showsNot("orange")
    }

    /** Left, on the letters, is not to lose them. */
    @Test
    fun backUndoesOneWordThenLeaves() {
        open()
        remote.word("orange")
        remote.shows("Tapez le mot 2")
        remote.press(Key.DirectionLeft)
        assertTrue(isThere)
        back()
        remote.shows("Tapez le mot 1")
        back()
        assertFalse(isThere)
    }

    /** Whoever comes back may be the child. */
    @Test
    fun theyGoWithTheApp() {
        open()
        remote.word("orange")
        remote.controller.pause().stop()
        assertFalse(isThere)
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        compose.onNode(hasText("Tapez le mot", substring = true)).assertDoesNotExist()
    }
}
