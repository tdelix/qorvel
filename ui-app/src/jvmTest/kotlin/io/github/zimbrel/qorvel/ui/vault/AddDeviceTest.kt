package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_add_again
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_by_qr
import io.github.zimbrel.qorvel.resources.vault_add_code_help
import io.github.zimbrel.qorvel.resources.vault_add_differs
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_doubt
import io.github.zimbrel.qorvel.resources.vault_add_forgotten
import io.github.zimbrel.qorvel.resources.vault_add_list_elsewhere
import io.github.zimbrel.qorvel.resources.vault_add_over
import io.github.zimbrel.qorvel.resources.vault_add_pin_needed
import io.github.zimbrel.qorvel.resources.vault_add_qr_said
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_say_yes
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** A device added to the vault from a phone or a PC, with a finger. Its codes open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class AddDeviceTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val devices = FakeHouseholdDevices()
    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private val untold = Untold()
    private var exchange by mutableStateOf(SyncState.UP_TO_DATE)
    private var isShown by mutableStateOf(true)
    private val scope = CoroutineScope(loop)
    private val making = NewVaultFlow(scope, { null }) {}
    private val adding = DeviceAdding(scope, devices, untold)
    private val held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
    private val scene by lazy {
        ImageComposeScene(400, 1400, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) { if (isShown) VaultPane(held, exchange, flow = null, making, onClose = {}, adding = adding) }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun showCode(isTyped: Boolean = true) {
        hands.until(Res.string.vault_add_start)
        assertTrue(hands.shows(Res.string.vault_linked_address, "coffre.example.org"))
        hands.touch(Res.string.vault_add_start)
        hands.until(Res.string.vault_add_ask)
        hands.touch(if (isTyped) Res.string.vault_add_by_code else Res.string.vault_add_by_qr)
    }

    private fun come(guest: FakeHouseholdDevices.Guest = devices.Guest()): FakeHouseholdDevices.Guest {
        devices.coming.complete(InvitationReading.Met(guest))
        hands.until(Res.string.vault_add_same, "Chambre")
        return guest
    }

    private fun leaveTheApp() {
        departures.value++
        hands.frames()
    }

    @Test
    fun aDeviceIsAddedByAShortCodeOnceTheUserSaidYes() {
        showCode()
        hands.until(Res.string.vault_add_code_help, "coffre.example.org")
        assertTrue(hands.shows("K7MP2 QX4Z9"))
        val guest = come()
        assertTrue(hands.shows("042 917"))
        assertEquals(0, guest.asked, "a yes alone adds it")
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_done, "Chambre")
        assertEquals(1, guest.asked)
        assertTrue(hands.shows(Res.string.vault_add_say_yes))
        assertTrue(hands.shows(Res.string.vault_add_list_elsewhere), "that list is not on this device")
        hands.touch(Res.string.guide_close)
        hands.until(Res.string.vault_add_start)
        assertFalse(hands.shows(Res.string.vault_add_done, "Chambre"))
        assertEquals(listOf(true), devices.invitations)
    }

    /** The way here asks for it: beginning again from this page would not. */
    @Test
    fun aPinThatAnAdultGotMeanwhileIsSaidToBeNeeded() {
        showCode()
        val guest = come(devices.Guest(outcomes = arrayOf(LetInOutcome.PIN_NEEDED)))
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_pin_needed)
        assertEquals(1, guest.asked)
        assertFalse(hands.shows(Res.string.vault_add_again))
        hands.touch(Res.string.guide_close)

        devices.isPinNeeded = true
        showCode(isTyped = false)
        hands.until(Res.string.vault_add_pin_needed)
        assertFalse(hands.shows(Res.string.vault_add_again))
        assertEquals(1, devices.invitations.size)
    }

    @Test
    fun theSiteIsAddedByAQrCode() {
        showCode(isTyped = false)
        hands.until(Res.string.vault_add_qr_said)
        assertEquals(listOf(false), devices.invitations)
        assertFalse(hands.shows(FakeHouseholdDevices.QR))
        come()
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_done, "Chambre")
        assertFalse(hands.shows(Res.string.vault_add_say_yes))
    }

    /** They are for the eyes of the user, or for whoever asks for them. */
    @Test
    fun noCodeIsReadAloudUnasked() {
        fun isSaidOnlyOnceAsked(text: String) = hands.nodes().single { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }.config.run {
            assertTrue(getOrNull(SemanticsProperties.IsSensitiveData) == true && getOrNull(SemanticsProperties.LiveRegion) == null, text)
        }
        showCode()
        isSaidOnlyOnceAsked("K7MP2 QX4Z9")
        come()
        isSaidOnlyOnceAsked("042 917")
    }

    /** What the devices disagree about comes first, and a storage that refuses this one lets nobody in by it. */
    @Test
    fun nothingLeadsThereUntilAllIsSettled() {
        val settled = devices.shown.value
        val unsettled = mapOf<String, DevicesShown.() -> DevicesShown>(
            "a host in question" to { copy(hosts = listOf(FakeHouseholdDevices.PHONE)) },
            "refused by the storage" to { copy(isRefused = true) },
            "an issue" to { copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, emptySet())) },
            "no storage" to { copy(origin = null) },
            "no vault" to { copy(members = emptyList()) },
        )
        for ((what, change) in unsettled) {
            devices.shown.value = settled.change()
            hands.frames()
            assertFalse(hands.shows(Res.string.vault_add_start), what)
            devices.shown.value = settled
            hands.until(Res.string.vault_add_start)
        }
        for (state in listOf(SyncState.REFUSED, SyncState.KEYRING_BEHIND)) {
            exchange = state
            hands.frames()
            assertFalse(hands.shows(Res.string.vault_add_start), "$state")
        }
    }

    @Test
    fun aNoAddsNothing() {
        showCode()
        val guest = come()
        hands.touch(Res.string.vault_code_no)
        hands.until(Res.string.vault_add_differs)
        assertTrue(guest.isRefused)
        assertEquals(0, guest.asked)
        devices.coming = CompletableDeferred()
        hands.touch(Res.string.vault_add_again)
        hands.until("K7MP2 QX4Z9")
        assertEquals(listOf(true, true), devices.invitations, "the same way as before")
    }

    @Test
    fun aCodeThatIsOverSaysSo() {
        showCode()
        devices.coming.complete(InvitationReading.Over)
        hands.until(Res.string.vault_add_over)
        assertFalse(hands.shows("K7MP2 QX4Z9"))
        devices.isUnreachable = true
        hands.touch(Res.string.vault_add_again)
        hands.until(Res.string.vault_storage_no_answer)
    }

    /** By Back, by leaving the page, or by looking at another app for a moment. */
    @Test
    fun aCodeIsWorthNothingOnceItIsLeft() {
        showCode()
        assertEquals(1, devices.open)
        assertTrue(steps.back())
        hands.until(Res.string.vault_add_ask)
        assertEquals(0, devices.open)

        hands.touch(Res.string.vault_add_by_code)
        assertEquals(1, devices.open)
        leaveTheApp()
        assertEquals(0, devices.open)
        hands.until(Res.string.vault_add_forgotten)
        assertFalse(hands.shows("K7MP2 QX4Z9"))

        showCode()
        assertEquals(1, devices.open)
        isShown = false
        hands.frames()
        assertEquals(0, devices.open)
    }

    @Test
    fun theQuestionIsForgottenAsTheAppIsLeft() {
        showCode()
        val guest = come()
        leaveTheApp()
        assertTrue(guest.isRefused)
        hands.until(Res.string.vault_add_forgotten)
        assertFalse(hands.shows("042 917"))
    }

    /** It is all or nothing, and whoever comes back is told, on this page or on the next one. */
    @Test
    fun aYesThatWasGivenGoesToItsEndEvenAsTheAppIsLeft() {
        showCode()
        val guest = come()
        val gate = CompletableDeferred<Unit>().also { devices.gate = it }
        hands.touch(Res.string.vault_code_yes)
        leaveTheApp()
        isShown = false
        hands.frames()
        gate.complete(Unit)
        hands.frames()
        assertEquals(1, guest.asked)
        assertFalse(guest.isRefused)
        isShown = true
        untold.open()
        hands.until(Res.string.vault_add_done, "Chambre")
        // It was told: not for ever.
        untold.open()
        hands.frames()
        assertFalse(hands.shows(Res.string.vault_add_done, "Chambre"))
    }

    @Test
    fun aYesThatWasNotAnsweredLeavesADoubt() {
        showCode()
        val guest = come(devices.Guest(outcomes = arrayOf(LetInOutcome.UNANSWERED)))
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_storage_no_answer)
        leaveTheApp()
        hands.until(Res.string.vault_add_doubt, "Chambre")
        assertTrue(hands.shows(Res.string.vault_add_list_elsewhere))
        assertTrue(guest.isRefused)
    }
}
