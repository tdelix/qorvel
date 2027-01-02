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
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.PinNeededToInviteException
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.vault_add_again
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_forgotten
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_code_over
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_devices_remove_ask
import io.github.zimbrel.qorvel.resources.vault_devices_removed
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TestRule

/** The page of a phone lets a TV in its vault, over the real storage. The TV joins by what it shares with the other apps. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class AddDeviceOnServerTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val storage = HouseholdOnServer()
    private val loop = SceneLoop()
    private val departures = MutableStateFlow(0)
    private var isAllowed by mutableStateOf(true)

    /** That of the adult of the phone, once there is one. */
    private var right: PinPass? = null
    private val elsewhere = CoroutineScope(Dispatchers.Default)
    private val phone = storage.app("Phone", "android")
    private val isTvInFront = MutableStateFlow(true)
    private val tv = storage.app("Bedroom", "android-tv", isTvInFront)
    private val household = checkNotNull(phone.data.household)
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        elsewhere.cancel()
        storage.close()
    }

    private fun open() {
        runBlocking(Dispatchers.Default) { with(storage) { phone.makeVault() } }
        phone.data.firstScreenShown()
        tv.data.firstScreenShown()
        scene = ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides BackSteps(), LocalDepartures provides departures) { VaultPage(household, { isAllowed }, isChild = false, onClose = {}, profile = null, adult = ::askedAfter) } }
        }
        hands.until(Res.string.vault_add_start)
        until { household.exchangeState.value == SyncState.UP_TO_DATE }
    }

    private suspend fun askedAfter(given: List<PinPass>): AskedPin? =
        right?.takeIf { it !in given }?.let { AskedPin(ViewerProfile(it.profileId, "Granny", null, hasPin = true), PinSource({ _ -> PinAttempt.Right(it) }, { Duration.ZERO })) }

    private fun until(isSo: () -> Boolean) = assertTrue(comes({ hands.frames(1) }, isSo), "${storage.said()}")

    private fun <T> Deferred<T>.seen(): T {
        until { isCompleted }
        return runBlocking { await() }
    }

    private fun texts() = hands.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    /** What is on the screen of the phone, as the TV is given it. */
    private fun shownCode(): String {
        until { texts().any(CODE::matches) }
        return texts().first(CODE::matches).replace(" ", "")
    }

    private fun meets(code: String) = elsewhere.async { checkNotNull(tv.data.household).storages().meet(storage.origin, code, isInPlace = false) }

    @Test
    fun aPhoneLetsATvInByAShortCode() {
        open()
        hands.touch(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_by_code)
        val met = assertIs<Meeting.Met>(meets(shownCode()).seen()).device
        hands.until(Res.string.vault_add_same, "Bedroom")
        assertTrue(met.code.chunked(3).joinToString(" ") in texts(), "both show the same")
        val joined = elsewhere.async { met.join() }
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_done, "Bedroom")
        assertNull(joined.seen())
        val guest = checkNotNull(tv.data.household)
        runBlocking { assertEquals(VaultState.OPEN, guest.state()); assertEquals(storage.origin, guest.storage()) }
        until { guest.exchangeState.value == SyncState.UP_TO_DATE }
        val members = runBlocking { guest.vault.await().members() }
        // The bench names whoever makes the vault.
        assertEquals(listOf("Living room", "Bedroom"), members.filter { it.isActive }.map { it.name })

        // Taken out from the list, once that is confirmed: the storage does not know it any more, as it learns the next time that it asks.
        hands.touch(Res.string.vault_devices_title)
        hands.until("Bedroom · ")
        hands.touch(hands.nodes().map { hands.run { it.says() } }.first { it.startsWith("Bedroom · ") })
        hands.until(Res.string.vault_devices_remove_ask, "Bedroom")
        assertEquals(2, runBlocking { household.devices { true }.shown.first() }.members.count { it.isActive })
        hands.touch(Res.string.vault_devices_remove)
        hands.until(Res.string.vault_devices_removed, "Bedroom")
        until { runBlocking { household.devices { true }.shown.first() }.let { shown -> shown.leaving.isEmpty() && shown.members.count { it.isActive } == 1 } }
        isTvInFront.value = false
        until { guest.exchangeState.value == SyncState.STOPPED }
        isTvInFront.value = true
        until { guest.exchangeState.value == SyncState.REFUSED }
    }

    /** The profile of a child, whose PIN was not given since the app was left. */
    @Test
    fun whoeverIsNotAllowedAnyMoreTakesNobodyOut() {
        open()
        val other = runBlocking { household.devices { true }.shown.first() }.members.single().id
        runBlocking(Dispatchers.Default) { assertFailsWith<IllegalStateException> { household.devices { false }.remove(other) } }
    }

    /** The TV brings its own adults, whose PIN whoever has it may know. */
    @Test
    fun whereAnAdultHasAPinNoDeviceIsAddedWithoutIt() {
        open()
        right = runBlocking(Dispatchers.Default) {
            phone.data.viewers.current.first { it != null }
            checkNotNull(phone.data.viewers.createPin(Pin.of("2468")!!).await())
        }
        hands.touch(Res.string.vault_add_start)
        hands.until(Res.string.pin_ok)
        hands.touch(Res.string.ask_cancel)
        hands.until(Res.string.vault_add_start)
        assertTrue(texts().none { it == hands.said(Res.string.vault_add_ask) })
        hands.touch(Res.string.vault_add_start)
        hands.until(Res.string.pin_ok)
        hands.fill("2468")
        hands.touch(Res.string.pin_ok)
        hands.until(Res.string.vault_add_ask)
        hands.touch(Res.string.vault_add_by_code)
        assertIs<Meeting.Met>(meets(shownCode()).seen()).device.close()
        runBlocking(Dispatchers.Default) {
            for (isTyped in listOf(false, true)) assertFailsWith<PinNeededToInviteException> { household.devices { true }.invite(isTyped) }
            assertFailsWith<PinNeededToInviteException> { household.devices { true }.answer("https://example.org") }
        }
    }

    /** A look at another app is enough: the code opens nothing from then on, and the next one does at once. */
    @Test
    fun aCodeIsWorthNothingOnceTheAppWasLeft() {
        open()
        hands.touch(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_by_code)
        val left = shownCode()
        departures.value++
        hands.until(Res.string.vault_add_forgotten)
        // The storage is told, at once.
        runBlocking { delay(1_000) }
        assertEquals(Res.string.vault_code_over, assertIs<Meeting.Refused>(meets(left).seen()).why)
        hands.touch(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_by_code)
        assertIs<Meeting.Met>(meets(shownCode()).seen()).device.close()
    }

    /** The PIN of a child is given for as long as the app is there: neither a code nor a yes is for whoever comes after. */
    @Test
    fun whoeverIsNotAllowedAnyMoreAddsNothing() {
        open()
        isAllowed = false
        hands.touch(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_by_code)
        hands.until(Res.string.vault_add_again)
        assertTrue(texts().none(CODE::matches))
        runBlocking(Dispatchers.Default) {
            withTimeout(60_000) {
                assertFailsWith<IllegalStateException> { household.devices { false }.invite(isTyped = true) }
                var mayAdd = true
                val invitation = household.devices { mayAdd }.invite(isTyped = true)
                val code = checkNotNull(invitation.shortCode).replace(" ", "")
                val meeting = meets(code)
                val guest = assertIs<InvitationReading.Met>(invitation.meet()).device
                assertIs<Meeting.Met>(meeting.await())
                mayAdd = false
                assertEquals(LetInOutcome.OVER, guest.letIn())
                assertEquals(listOf(true), household.devices { true }.shown.first().members.map { it.isThisOne })
            }
        }
    }

    private companion object {
        val CODE = Regex("[0-9A-Z]{5} [0-9A-Z]{5}")
    }
}
