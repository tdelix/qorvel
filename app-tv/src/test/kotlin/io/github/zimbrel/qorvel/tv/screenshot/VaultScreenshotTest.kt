package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.VaultScreen
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The making of a vault, whose words open nothing. No render level changes it: nothing moves. */
class VaultScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Vault(language: String = "fr", words: FakeWords = FakeWords()) = InterfaceLanguage(language) {
        AppScreen { VaultScreen(VaultState.NONE, { words }, onMade = {}, onTop = {}) }
    }

    private fun press(text: String, times: Int = 1) = repeat(times) {
        compose.onNode(hasText(text)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun toTheCheck(language: String = "fr") {
        press(SHOW.getValue(language))
        press(NEXT.getValue(language), times = 23)
        press(WRITTEN.getValue(language))
    }

    @Test
    fun whatIsSaidFirstInEachLanguage() = LANGUAGES.forEach { screenshot("vault-new-$it") { Vault(it) } }

    @Test
    fun aWordInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-word-$language", then = {
            press(SHOW.getValue(language))
            press(NEXT.getValue(language), times = 6)
        }) { Vault(language) }
    }

    /** With the longest of what it says. */
    @Test
    fun aWrongWordInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-wrong-$language", then = {
            toTheCheck(language)
            repeat(3) { listOf("Z", "O", "zoo").forEach { press(it) } }
        }) { Vault(language) }
    }

    @Test
    fun aWordBeingTyped() = screenshot("vault-typed", then = {
        toTheCheck()
        "WIND".forEach { press("$it") }
        press("window")
        "CAR".forEach { press("$it") }
    }) { Vault() }

    @Test
    fun theLastWord() = screenshot("vault-word-last", then = {
        press(SHOW.getValue("fr"))
        press(NEXT.getValue("fr"), times = 23)
    }) { Vault() }

    @Test
    fun aWrongWordInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-wrong-large", then = {
            toTheCheck()
            repeat(3) { listOf("Z", "O", "zoo").forEach { press(it) } }
        }) { Vault() }
    }

    @Test
    fun whatIsSaidFirstInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-new-large") { Vault() }
    }

    private companion object {
        val SHOW = mapOf("en" to "Show the 24 words", "fr" to "Montrer les 24 mots", "nl" to "De 24 woorden tonen", "de" to "Die 24 Wörter zeigen", "es" to "Mostrar las 24 palabras")
        val NEXT = mapOf("en" to "Next word", "fr" to "Mot suivant", "nl" to "Volgend woord", "de" to "Nächstes Wort", "es" to "Palabra siguiente")
        val WRITTEN = mapOf(
            "en" to "I wrote everything down", "fr" to "J’ai tout noté", "nl" to "Ik heb alles genoteerd", "de" to "Ich habe alles notiert", "es" to "Lo he anotado todo",
        )
        val LANGUAGES = SHOW.keys
    }
}
