package io.github.zimbrel.qorvel.tv

import android.view.WindowManager
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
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

    private companion object {
        const val SECTION = "Comptes et coffre"
        const val ENTRY = "Coffre"
        const val ABOUT = "24 mots pour les retrouver"
        const val SHOW = "Montrer les 24 mots"
    }
}
