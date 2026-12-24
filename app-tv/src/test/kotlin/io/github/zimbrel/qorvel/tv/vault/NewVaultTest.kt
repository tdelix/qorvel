package io.github.zimbrel.qorvel.tv.vault

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import android.os.Parcel
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The making of a vault with the keys of the remote alone. Its words open nothing. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class NewVaultTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private var isShown by mutableStateOf(true)
    private var prepared = 0
    private var made = 0
    private var left = 0

    private fun open(words: ShownWords?) {
        controller.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { if (isShown) VaultScreen(VaultState.NONE, { prepared++; words }, FakeRestores(), onMade = { made++ }, onTop = { left++ }) }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun ok(times: Int = 1) = press(Key.DirectionCenter, times)

    private fun shows(text: String) = compose.onNodeWithText(text, substring = true).assertIsDisplayed()

    private fun showsNot(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    private fun focusIsOn(text: String) = compose.onNode(isFocused()).assert(hasText(text))

    /** On the letters, nine in a row, from A where the remote is for each word. */
    private fun type(letters: String) {
        var at = 0
        for (letter in letters) {
            val to = letter - 'a'
            press(if (to % 9 > at % 9) Key.DirectionRight else Key.DirectionLeft, kotlin.math.abs(to % 9 - at % 9))
            press(if (to / 9 > at / 9) Key.DirectionDown else Key.DirectionUp, kotlin.math.abs(to / 9 - at / 9))
            focusIsOn(letter.uppercase())
            ok()
            at = to
        }
    }

    private fun toTheCheck() {
        ok()
        ok(24)
    }

    @Test
    fun nothingIsPreparedBeforeItIsAskedForAndTheLossIsSaidFirst() {
        val words = FakeWords()
        open(words)
        showsNot("ne valent plus rien")
        shows("Si vous perdez tous vos appareils et ces 24 mots")
        assertEquals(0, prepared)
        focusIsOn("Montrer les 24 mots")
        FakeWords.WORDS.forEach(::showsNot)
        ok()
        assertEquals(1, prepared)
    }

    @Test
    fun theWordsComeOneByOneThenThreeAreTypedBack() {
        val words = FakeWords()
        open(words)
        ok()
        FakeWords.WORDS.forEachIndexed { index, word ->
            shows("Mot ${index + 1} sur 24")
            compose.onNode(hasText(word)).assertIsDisplayed()
            focusIsOn(if (index < 23) "Mot suivant" else "J’ai tout noté")
            ok()
        }
        shows("Tapez le mot 3")
        // Four letters leave one word, under the remote at once.
        type("wind")
        focusIsOn("window")
        ok()
        shows("Tapez le mot 11")
        type("gard")
        focusIsOn("garden")
        ok()
        shows("Tapez le mot 24")
        assertEquals(0, made)
        // A word that is the start of others comes first.
        type("act")
        press(Key.DirectionDown)
        press(Key.DirectionLeft)
        focusIsOn("act")
        ok()
        assertEquals(1, made)
        assertTrue(words.isClosed)
        shows("Votre coffre est sur cet appareil")
        assertEquals(0, left)
    }

    @Test
    fun aWrongWordAsksForOthersAndMakesNothing() {
        val words = FakeWords(WordsCheck.MADE, listOf(3, 11, 24), listOf(1, 2, 5))
        open(words)
        toTheCheck()
        repeat(3) {
            type("zoo")
            ok()
        }
        shows("Un mot au moins est faux")
        shows("Tapez le mot 1")
        assertEquals(0, made)
        assertFalse(words.isClosed)
        type("z")
        showsNot("Un mot au moins est faux")
    }

    @Test
    fun whatCannotBeMadeIsSaid() {
        val words = FakeWords(WordsCheck.REFUSED, listOf(5, 5, 5))
        open(words)
        toTheCheck()
        repeat(3) {
            type("zoo")
            ok()
        }
        shows("Aucun coffre n’a été créé")
        assertTrue(words.isClosed)
        assertEquals(0, made)
        ok()
        assertEquals(1, left)
    }

    @Test
    fun noWordsIsSaidToo() {
        open(null)
        ok()
        shows("Aucun coffre n’a été créé")
    }

    @Test
    fun aLetterThatLeadsNowhereIsNotTaken() {
        open(FakeWords())
        toTheCheck()
        type("zx")
        compose.onNode(hasText("z")).assertIsDisplayed()
        focusIsOn("X")
    }

    /** What had it is gone by then. */
    @Test
    fun theRemoteIsAlwaysOnSomething() {
        open(FakeWords())
        ok(2)
        press(Key.DirectionRight)
        focusIsOn("Mot précédent")
        ok()
        shows("Mot 1 sur 24")
        focusIsOn("Mot suivant")
        ok(24)
        type("wind")
        focusIsOn("window")
        back()
        focusIsOn("A")
    }

    @Test
    fun othersAreAskedForOnceTheWordsWereLookedAtAgain() {
        open(FakeWords(WordsCheck.MADE, listOf(3, 11, 24), listOf(1, 2, 5)))
        toTheCheck()
        shows("Tapez le mot 3")
        back()
        ok()
        shows("Tapez le mot 1")
    }

    @Test
    fun aFailureIsSaidToo() {
        val words = FakeWords(WordsCheck.MADE, listOf(5, 5, 5)).apply { isBroken = true }
        open(words)
        toTheCheck()
        repeat(3) {
            type("zoo")
            ok()
        }
        shows("Aucun coffre n’a été créé")
        assertTrue(words.isClosed)
    }

    /** By Back and by Left alike, one level each. */
    @Test
    fun backGoesOneStepBack() {
        val words = FakeWords()
        open(words)
        toTheCheck()
        type("a")
        press(Key.DirectionLeft)
        compose.onNode(hasText("…")).assertIsDisplayed()
        back()
        shows("Mot 24 sur 24")
        press(Key.DirectionLeft)
        shows("Mot 23 sur 24")
        repeat(22) { back() }
        shows("Mot 1 sur 24")
        assertFalse(words.isClosed)
        assertEquals(0, left)
    }

    /** What is on the paper is worth something as long as nobody said otherwise. */
    @Test
    fun backFromTheFirstWordAsksBeforeTheWordsAreLost() {
        val words = FakeWords()
        open(words)
        ok()
        for (leave in listOf({ back() }, { press(Key.DirectionLeft) })) {
            leave()
            shows("Arrêter la création du coffre")
            showsNot("orange")
            assertFalse(words.isClosed)
            focusIsOn("Continuer")
            ok()
            compose.onNode(hasText("orange")).assertIsDisplayed()
            focusIsOn("Mot suivant")
        }
        // Once too many goes on as well.
        back()
        back()
        compose.onNode(hasText("orange")).assertIsDisplayed()
        assertEquals(1, prepared)
        assertEquals(0, left)

        back()
        press(Key.DirectionRight)
        focusIsOn("Arrêter")
        ok()
        assertTrue(words.isClosed)
        shows("ne valent plus rien")
        focusIsOn("Montrer les 24 mots")
        back()
        assertEquals(1, left)
    }

    @Test
    fun theWordsAreGoneOnceTheAppIsLeftDuringTheQuestion() {
        val words = FakeWords()
        open(words)
        ok()
        back()
        controller.pause().stop()
        assertTrue(words.isClosed)
        controller.start().resume()
        compose.waitForIdle()
        shows("ne valent plus rien")
        focusIsOn("Montrer les 24 mots")
    }

    /** Android keeps it on the storage, in clear. */
    @Test
    fun nothingOfTheWordsIsInTheStateThatAndroidSaves() {
        open(FakeWords())
        ok()
        assertNotInTheSavedState("orange")
        ok(24)
        type("wind")
        ok()
        assertNotInTheSavedState("window")
    }

    private fun assertNotInTheSavedState(word: String) {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().also { state -> compose.runOnUiThread { controller.saveInstanceState(state) } })
            val bytes = parcel.marshall()
            for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE)) assertFalse(bytes.toString(Charsets.ISO_8859_1).contains(word.toByteArray(charset).toString(Charsets.ISO_8859_1)))
        } finally {
            parcel.recycle()
        }
    }

    /** Before the first of them: nothing says one unasked. */
    @Test
    fun whoeverHasTheScreenReadIsToldThatTheWordsAreSaidOutLoud() {
        open(FakeWords())
        showsNot("lecteur d’écran")
        isShown = false
        compose.waitForIdle()
        val services = shadowOf(controller.get().getSystemService(AccessibilityManager::class.java))
        services.setEnabled(true)
        services.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo().apply { feedbackType = AccessibilityServiceInfo.FEEDBACK_SPOKEN }))
        isShown = true
        compose.waitForIdle()
        compose.onNodeWithText("lecteur d’écran", substring = true).assertExists()
        focusIsOn("Montrer les 24 mots")
    }

    private fun back() {
        compose.runOnUiThread { controller.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun theWordsAreGoneOnceTheAppOrTheScreenIsLeft() {
        var words = FakeWords()
        open(words)
        ok(5)
        controller.pause().stop()
        assertTrue(words.isClosed)
        controller.start().resume()
        compose.waitForIdle()
        shows("Montrer les 24 mots")
        showsNot("Mot 5")
        shows("ne valent plus rien")

        words = FakeWords()
        open(words)
        ok()
        isShown = false
        compose.waitForIdle()
        assertTrue(words.isClosed)
    }

    /** Only what is made for whoever cannot see is given them; the remote reaches them, and nothing says them unasked. */
    @Test
    fun theWordsAreKeptFromTheOtherServices() {
        open(FakeWords())
        ok()
        val sensitive = SemanticsMatcher.expectValue(SemanticsProperties.IsSensitiveData, true)
        compose.onNode(hasText("orange") and sensitive).assertIsDisplayed()
        compose.onNode(hasText("orange") and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertDoesNotExist()
        press(Key.DirectionUp)
        compose.onNode(hasText("orange")).assertIsFocused()
        press(Key.DirectionDown)
        ok(24)
        type("wind")
        compose.onNode(hasText("window")).assert(sensitive)
        // The text on the button is a node of its own for the services.
        compose.onAllNodes(hasText("window"), useUnmergedTree = true).assertAll(sensitive)
        compose.onNode(hasText("wind")).assert(sensitive)
    }
}
