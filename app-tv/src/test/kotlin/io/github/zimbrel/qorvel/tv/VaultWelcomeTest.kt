package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.VAULT_TAG
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

/** The way to the vault for a device that has no source yet, over the whole app. */
class VaultWelcomeTest : ProfilesAppTest() {

    private fun startWithTheVault() = app.start(
        offersVault = true,
        vaultOf = { real ->
            object : VaultAccess by real {
                override suspend fun prepare(pass: PinPass?) = FakeWords()
            }
        },
    )

    private fun isThere(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun isAtTheVault() = compose.onAllNodes(hasTestTag(VAULT_TAG)).fetchSemanticsNodes().isNotEmpty()

    private fun toTheEntry() {
        await("Ajouter une source")
        downTo("Charger")
        press(Remote.RIGHT)
        awaitFocus(ENTRY)
    }

    /** What a joining or a backup brings, with its list as the exchange leaves it. */
    private fun aSourceComes() = runBlocking {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\nhttp://stream.invalid/1\n")
        val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
        graph.sources.await().add("Liste", entry.addresses.single(), entry.secrets).also {
            graph.importer.await().import(it)
            graph.sourceFlow.arrived(it)
        }
    }

    @Test
    fun nothingShowsItAsLongAsItIsNotOffered() {
        graph = app.start(offersVault = false)
        show()
        await("Ajouter une source")
        assertNull(graph.householdVault)
        assertFalse(isThere(ENTRY))
        downTo("Charger")
        press(Remote.RIGHT)
        compose.onNode(isFocused()).assertExists()
        assertFalse(isAtTheVault())
    }

    @Test
    fun itLeadsToTheWaysToAVaultAndGivesTheFormBack() {
        graph = startWithTheVault()
        show()
        toTheEntry()
        press(Remote.OK)
        awaitFocus(SHOW)
        assertTrue(isThere("Reprendre une sauvegarde"))
        assertTrue(isThere("Rejoindre mon coffre"))
        back()
        await("Ajouter une source")
        assertFalse(isAtTheVault())
        toTheEntry()
        app.awaitIdle()
        assertEquals("nothing is asked of anybody", emptyList<String>(), app.routes())
    }

    /** An empty field does not take Right for its cursor. */
    @Test
    fun aRightTooManyInAFieldStaysThere() {
        graph = startWithTheVault()
        show()
        await("Ajouter une source")
        press(Remote.DOWN)
        val field = compose.onNode(isFocused()).fetchSemanticsNode().id
        press(Remote.RIGHT)
        assertEquals(field, compose.onNode(isFocused()).fetchSemanticsNode().id)
    }

    /** They wait for whoever is at the vault, who may have a question to answer still. */
    @Test
    fun theSourcesThatCameOpenOnceTheVaultIsLeft() {
        graph = startWithTheVault()
        show()
        toTheEntry()
        press(Remote.OK)
        awaitFocus(SHOW)
        aSourceComes()
        compose.waitForIdle()
        assertTrue(isAtTheVault())
        back()
        awaitCursor("Alpha")
    }

    /** The exchange may take longer than the user stays there. */
    @Test
    fun theSourcesThatComeOnceTheVaultWasLeftOpenToo() {
        graph = startWithTheVault()
        show()
        toTheEntry()
        press(Remote.OK)
        awaitFocus(SHOW)
        back()
        await("Ajouter une source")
        app.awaitIdle()
        aSourceComes()
        awaitCursor("Alpha")
    }

    /** Whoever has the remote where there is a child gives the PIN, and gives it again once the app was left. */
    @Test
    fun whoeverHasAPinWhereThereIsAChildGivesItFirst() {
        graph = startWithTheVault()
        val adult = inUse()
        assertTrue(runBlocking { graph.setPin(adult, checkNotNull(Pin.of(CODE))).await() })
        child()
        show()
        toTheEntry()
        press(Remote.OK)
        awaitPin()
        assertFalse(isAtTheVault())
        pin(CODE)
        awaitNoDialog()
        awaitFocus(SHOW)
        leaveAndComeBack()
        compose.waitUntil(TIMEOUT_MS) { !isAtTheVault() }
        toTheEntry()
        press(Remote.OK)
        awaitPin()
        assertFalse(isAtTheVault())
    }

    /** A child's profile, whose form asked for the PIN too: both stay for the choice of a folder, and go together. */
    @Test
    fun theVaultOverTheFormStaysOpenWhileAFolderIsChosen() {
        graph = startWithTheVault()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        show()
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        toTheEntry()
        press(Remote.OK)
        awaitFocus(SHOW)
        press(Remote.RIGHT)
        press(Remote.RIGHT)
        awaitFocus("Reprendre une sauvegarde")
        press(Remote.OK)
        awaitFocus("Choisir un dossier")
        chooseAFolder()
        awaitFocus("Choisir un dossier")
        chooseAFolder(hasAnswer = false)
        compose.waitUntil(TIMEOUT_MS) { !isAtTheVault() }
        awaitPin()
    }

    private companion object {
        const val ENTRY = "J’ai déjà un coffre"
        const val SHOW = "Créer un coffre"
    }
}
