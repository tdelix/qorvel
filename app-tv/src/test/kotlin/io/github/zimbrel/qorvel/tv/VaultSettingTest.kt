package io.github.zimbrel.qorvel.tv

import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.vault.VAULT_TAG
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The way from the settings to the vault, over the whole app. The making of one is that of `NewVaultTest`. */
class VaultSettingTest : ProfilesAppTest() {

    private val isAskedOfTheVault = AtomicBoolean()

    private fun watchTheVault() {
        app.beforeQuery = { if (isOfTheVault()) isAskedOfTheVault.set(true) }
    }

    /** Of the query that is being made: whether it is its own. */
    private fun isOfTheVault() = Throwable().stackTrace.any { it.className.startsWith(HouseholdVault::class.java.name) }

    private fun toTheAccounts() {
        openSettings(SECTION)
        press(Remote.RIGHT)
        awaitFocus("Profils")
    }

    private fun isThere(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun isHidden() = window().attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun awaitGone(text: String) = compose.waitUntil(TIMEOUT_MS) { !isThere(text) }

    /** As the app is built today. */
    @Test
    fun nothingShowsTheVaultAsLongAsItIsNotOffered() {
        watchTheVault()
        graph = app.start()
        showPortal()
        toTheAccounts()

        assertFalse(isThere(ABOUT))
        press(Remote.DOWN)
        awaitFocus("Sources et guides")
        assertNull(graph.householdVault)
        assertFalse("read", isAskedOfTheVault.get())
    }

    @Test
    fun itOpensFromTheSettingsAndGivesThemBack() {
        watchTheVault()
        graph = app.start(offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ABOUT)
        assertFalse("nothing of it before it is asked for", isAskedOfTheVault.get())
        assertFalse(isHidden())

        press(Remote.OK)
        awaitFocus(SHOW)
        assertTrue(isHidden())
        back()
        awaitGone(SHOW)
        awaitFocus(ENTRY)
        assertFalse("the settings can be copied", isHidden())

        press(Remote.OK)
        awaitFocus(SHOW)
        press(Remote.LEFT)
        awaitGone(SHOW)
        awaitFocus(ENTRY)
        assertTrue(isAskedOfTheVault.get())
        assertNull("nothing was made", runBlocking { graph.database.await().vaultQueries.selectOne().executeAsOneOrNull() })
    }

    @Test
    fun aKeystoreThatKeepsNothingMakesNoVault() {
        graph = app.start(key = null, offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ABOUT)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere("stockage sécurisé") }
        assertFalse(isThere(SHOW))
    }

    @Test
    fun aVaultThatCannotBeReadIsSaidAndTheSettingsStay() {
        graph = app.start(offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ABOUT)
        app.beforeQuery = { if (isOfTheVault()) error("fictive") }
        press(Remote.OK)
        await("Rien n’a été enregistré. Réessayez.")
        awaitFocus(ENTRY)
        assertFalse(isHidden())

        app.beforeQuery = {}
        press(Remote.OK)
        awaitFocus(SHOW)
    }

    @Test
    fun aChildGivesItsPinFirst() {
        graph = app.start(offersVault = true)
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ABOUT)
        press(Remote.OK)
        awaitPin()
        assertFalse(isThere(SHOW))
        back()
        awaitNoDialog()
        awaitFocus(ENTRY)

        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        awaitFocus(SHOW)
    }

    /** Whoever picks the remote up again may be the child, who was never given the PIN. */
    @Test
    fun aChildWhoComesBackToTheAppGivesItsPinAgain() {
        graph = app.start(offersVault = true)
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ABOUT)
        for (isWithWords in listOf(false, true)) {
            press(Remote.OK)
            awaitPin()
            pin(CODE)
            awaitNoDialog()
            awaitFocus(SHOW)
            if (isWithWords) showTheWords()

            leaveAndComeBack()
            compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
            awaitFocus(ENTRY)
            assertFalse(isHidden())
        }
        press(Remote.OK)
        awaitPin()
        assertFalse(has(VAULT_TAG))
    }

    /** Whatever the screens show: who may is looked at as the words are made, and again as they are typed back. */
    @Test
    fun aChildMakesNoneWithoutItsPin() {
        graph = app.start(offersVault = true)
        showPortal()
        val child = child()
        val vault = checkNotNull(graph.householdVault)
        val ofTheAdult = checkNotNull(runBlocking { vault.prepare(null) })
        use("Léa")
        runBlocking {
            assertNull(vault.prepare(null))
            assertEquals(WordsCheck.REFUSED, ofTheAdult.confirm(ofTheAdult.asked.map { ofTheAdult.words[it - 1] }))
            ofTheAdult.close()
            assertEquals(VaultState.NONE, vault.state())

            val pass = (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass
            val withThePin = checkNotNull(vault.prepare(pass))
            assertEquals(WordsCheck.MADE, withThePin.confirm(withThePin.asked.map { withThePin.words[it - 1] }))
            withThePin.close()
            assertEquals(VaultState.OPEN, vault.state())
        }
    }

    /** Of the profile of an adult nothing is asked: the vault stays, without its words. */
    @Test
    fun anAdultWhoComesBackToTheAppFindsTheVaultWithoutItsWords() {
        graph = app.start(offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ABOUT)
        press(Remote.OK)
        awaitFocus(SHOW)
        showTheWords()
        leaveAndComeBack()
        awaitFocus(SHOW)
        assertFalse(isThere(FIRST_WORD))
        assertTrue(isHidden())
    }

    /** The long one leaves every other screen at once. */
    @Test
    fun aLongBackAsksBeforeTheWordsAreLost() {
        graph = app.start(offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ABOUT)
        press(Remote.OK)
        awaitFocus(SHOW)
        showTheWords()

        // On the question too: it is not an answer.
        repeat(2) {
            holdBack()
            compose.waitUntil(TIMEOUT_MS) { isThere(QUESTION) }
            awaitFocus("Continuer")
            awaitNoDialog()
            assertTrue(isHidden())
        }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere(FIRST_WORD) }

        holdBack()
        awaitFocus("Continuer")
        press(Remote.RIGHT)
        awaitFocus("Arrêter")
        press(Remote.OK)
        awaitFocus(SHOW)
        assertTrue(isThere("ne valent plus rien"))
        assertFalse(isFinishing())
    }

    private fun showTheWords() {
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere(FIRST_WORD) }
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val FIRST_WORD = "Mot 1 sur 24"
        const val QUESTION = "Arrêter la création du coffre"
        const val SECTION = "Comptes et coffre"
        const val ENTRY = "Coffre"
        const val ABOUT = "chiffrés pour vos seuls appareils"
        const val SHOW = "Montrer les 24 mots"
    }
}
