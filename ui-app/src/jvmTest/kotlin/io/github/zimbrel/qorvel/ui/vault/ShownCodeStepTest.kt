package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_code_differs
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_shown_address_about
import io.github.zimbrel.qorvel.resources.vault_shown_again
import io.github.zimbrel.qorvel.resources.vault_shown_answered
import io.github.zimbrel.qorvel.resources.vault_shown_expired
import io.github.zimbrel.qorvel.resources.vault_shown_forgotten
import io.github.zimbrel.qorvel.resources.vault_shown_join_about
import io.github.zimbrel.qorvel.resources.vault_shown_other
import io.github.zimbrel.qorvel.resources.vault_shown_said
import io.github.zimbrel.qorvel.resources.vault_shown_same
import io.github.zimbrel.qorvel.resources.vault_shown_same_help_here
import io.github.zimbrel.qorvel.resources.vault_shown_type
import io.github.zimbrel.qorvel.resources.vault_shown_wait
import io.github.zimbrel.qorvel.resources.vault_storage_address_wrong
import io.github.zimbrel.qorvel.resources.vault_storage_by_words
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_join_about
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.tv.vault.CodeOutcome
import io.github.zimbrel.qorvel.tv.vault.CodeShowing
import io.github.zimbrel.qorvel.tv.vault.FakeQrToRead
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import org.junit.Rule
import org.junit.rules.TestRule

/** The QR code that a computer shows to join a vault, read by a phone. It opens nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class ShownCodeStepTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val storages = FakeStorages()
    private val code = FakeQrToRead()
    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val scope = CoroutineScope(loop)
    private var changed = 0
    private var held by mutableStateOf(HeldVault(VaultState.NONE, null, isOfAComputer = true))
    private var showsCode = true
    private val flow by lazy { StorageFlow(scope, storages, showsCode = showsCode) { changed++ } }
    private val making = NewVaultFlow(scope, { null }) {}
    private val scene by lazy {
        ImageComposeScene(1000, 1400, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps) { VaultPane(held, SyncState.STOPPED, flow, making, onClose = {}) }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun Hands.toTheCode(vararg next: CodeShowing) {
        storages.toShow += CodeShowing.Shown(code)
        storages.toShow += next
        until(Res.string.vault_storage_join)
        touch(Res.string.vault_storage_join)
        until(Res.string.vault_shown_said)
    }

    private fun meet(asksUser: Boolean = true) = CodeOutcome.Met(storages.Other("https://coffre.example.org", asksUser))

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun aComputerJoinsByTheCodeThatItShows() = hands.run {
        until(Res.string.vault_shown_join_about)
        toTheCode()
        assertEquals(listOf(false), storages.showings.toList())
        assertTrue(shows(Res.string.vault_shown_wait))
        assertFalse(shows(code.text), "what it holds is not written beside it")
        code.isAnswered.value = true
        until(Res.string.vault_shown_answered)
        assertFalse(shows(Res.string.vault_shown_other), "nothing else is to be done with it")
        code.heard.complete(meet())
        until(Res.string.vault_shown_same)
        assertTrue(shows("042 917") && shows(Res.string.vault_shown_same_help_here))
        assertNull(storages.answer)
        assertEquals(0, changed)
        touch(Res.string.vault_code_yes)
        assertEquals("yes", storages.answer)
        assertEquals(1, changed)
    }

    @Test
    fun aNoLeavesTheOtherDeviceAlone() = hands.run {
        toTheCode()
        code.heard.complete(meet())
        until(Res.string.vault_shown_same)
        touch(Res.string.vault_code_no)
        until(Res.string.vault_code_differs)
        assertEquals("no", storages.answer)
        assertEquals(0, changed)
    }

    /** The network carries nothing between them. */
    @Test
    fun theAddressThatTheOtherDeviceShowsIsTyped() = hands.run {
        code.byAddress = { meet() }
        toTheCode()
        touch(Res.string.vault_shown_type)
        until(Res.string.vault_shown_address_about)
        fill("not an address")
        touch(Res.string.vault_storage_next)
        until(Res.string.vault_storage_address_wrong)
        assertEquals(emptyList(), code.typed.toList())
        fill("coffre.example.org")
        touch(Res.string.vault_storage_next)
        until(Res.string.vault_shown_same)
        assertEquals(listOf("https://coffre.example.org"), code.typed.toList())
    }

    @Test
    fun aCodeWhoseTimeIsOverMakesWayForAnotherOneOnceItIsAskedFor() = hands.run {
        val next = FakeQrToRead("QORVEL:NEXT")
        toTheCode(CodeShowing.Shown(next))
        code.heard.complete(CodeOutcome.Expired)
        until(Res.string.vault_shown_expired)
        assertFalse(shows(Res.string.vault_shown_said))
        assertTrue(code.isGivenUp)
        touch(Res.string.vault_shown_again)
        until(Res.string.vault_shown_said)
        assertEquals(listOf(false, false), storages.showings.toList())
        assertFalse(next.isGivenUp)
    }

    @Test
    fun anotherWayGivesTheCodeUp() = hands.run {
        toTheCode()
        touch(Res.string.vault_shown_other)
        until(Res.string.vault_storage_by_words)
        assertTrue(code.isGivenUp)
    }

    @Test
    fun theCodeIsGivenUpAsItIsLeft() = hands.run {
        toTheCode()
        back()
        assertTrue(code.isGivenUp)
        assertFalse(shows(Res.string.vault_shown_said))
    }

    /** Whoever comes back may be somebody else, and nobody was there to compare anything. */
    @Test
    fun theCodeIsGivenUpAsTheAppIsLeft() = hands.run {
        toTheCode()
        flow.forget()
        until(Res.string.vault_shown_forgotten)
        assertTrue(code.isGivenUp)
        assertFalse(shows(Res.string.vault_shown_said))
    }

    @Test
    fun aDeviceThatLosesItsOwnVaultIsToldBeforeTheYes() = hands.run {
        held = HeldVault(VaultState.UNREADABLE, null, isOfAComputer = true)
        toTheCode()
        assertEquals(listOf(true), storages.showings.toList())
        assertTrue(shows(Res.string.vault_restore_in_place))
        code.heard.complete(meet())
        until(Res.string.vault_shown_same)
        assertTrue(shows(Res.string.vault_restore_in_place))
    }

    /** It is not held up to another device: it reads the code of that one instead. */
    @Test
    fun aPhoneShowsNone() = hands.run {
        showsCode = false
        until(Res.string.vault_storage_join_about)
        touch(Res.string.vault_storage_join)
        until(Res.string.vault_storage_by_words)
        assertEquals(emptyList(), storages.showings.toList())
    }
}
