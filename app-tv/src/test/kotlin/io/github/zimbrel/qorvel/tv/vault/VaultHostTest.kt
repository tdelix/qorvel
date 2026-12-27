package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the settings show of the vault, whose words open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class VaultHostTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote by lazy { RemoteRobot(compose) }
    private val words = FakeWords()
    private val vault = object : VaultAccess {
        /** Each state it is read in; it cannot be read once there is none left. */
        val states = ArrayDeque<VaultState>()
        var reads = 0
        var prepared = 0

        override suspend fun state(): VaultState {
            reads++
            return states.removeFirst()
        }

        override suspend fun prepare(pass: PinPass?): ShownWords {
            prepared++
            return words
        }
    }
    private var failed = 0
    private var left = 0

    private fun open(vararg states: VaultState) {
        vault.states += states
        remote.open { VaultHost(vault, pass = null, onFailed = { failed++ }, onTop = { left++ }) }
    }

    private fun make() {
        remote.ok()
        remote.ok(24)
        listOf("window", "garden", "act").forEach(remote::word)
    }

    @Test
    fun itIsReadAgainOnceOneIsMade() {
        open(VaultState.NONE, VaultState.OPEN)
        assertEquals("it opens on what there is", 1, vault.reads)
        assertEquals("nothing is made by itself", 0, vault.prepared)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        remote.showsNot("n’ouvrent pas ce coffre")
        assertEquals(2, vault.reads)
        assertTrue(words.isClosed)
        remote.back()
        assertEquals(1, left)
        assertEquals(0, failed)
    }

    /** It is written: nobody is to be told that nothing was. */
    @Test
    fun whatIsMadeIsSaidThoughItCannotBeReadAgain() {
        open(VaultState.NONE)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(2, vault.reads)
        assertEquals(0, failed)
    }

    @Test
    fun whatCannotBeReadIsToldOnce() {
        open()
        assertEquals(1, failed)
        assertEquals(0, vault.prepared)
    }
}
