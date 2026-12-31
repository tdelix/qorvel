package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WrongQr
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_differs
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_forgotten
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_say_yes
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_wait
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_scan_address
import io.github.zimbrel.qorvel.resources.vault_scan_address_now
import io.github.zimbrel.qorvel.resources.vault_scan_again
import io.github.zimbrel.qorvel.resources.vault_scan_agree
import io.github.zimbrel.qorvel.resources.vault_scan_agree_help
import io.github.zimbrel.qorvel.resources.vault_scan_agree_yes
import io.github.zimbrel.qorvel.resources.vault_scan_allow
import io.github.zimbrel.qorvel.resources.vault_scan_blocked
import io.github.zimbrel.qorvel.resources.vault_scan_camera
import io.github.zimbrel.qorvel.resources.vault_scan_failed
import io.github.zimbrel.qorvel.resources.vault_scan_foreign
import io.github.zimbrel.qorvel.resources.vault_scan_join
import io.github.zimbrel.qorvel.resources.vault_scan_lamp_off
import io.github.zimbrel.qorvel.resources.vault_scan_lamp_on
import io.github.zimbrel.qorvel.resources.vault_scan_newer
import io.github.zimbrel.qorvel.resources.vault_scan_of_a_member
import io.github.zimbrel.qorvel.resources.vault_scan_of_a_new_one
import io.github.zimbrel.qorvel.resources.vault_scan_over
import io.github.zimbrel.qorvel.resources.vault_scan_refused
import io.github.zimbrel.qorvel.resources.vault_scan_settings
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_scan_used
import io.github.zimbrel.qorvel.resources.vault_scan_waiting
import io.github.zimbrel.qorvel.resources.vault_scan_warning
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_help
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_in
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_only_help
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_out
import io.github.zimbrel.qorvel.resources.vault_shown_forgotten
import io.github.zimbrel.qorvel.resources.vault_shown_type
import io.github.zimbrel.qorvel.resources.vault_storage_at
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.CameraPermission
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/** The QR code of another device, read by the camera of this one. The codes open nothing. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ScanTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private var reader: FakeQrReader? = FakeQrReader()
    private val camera get() = checkNotNull(reader)
    private val devices = FakeHouseholdDevices()
    private val storages = FakeStorages()
    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private val scope = CoroutineScope(loop)
    private var changed = 0
    private var held by mutableStateOf(HeldVault(VaultState.OPEN, "https://coffre.example.org"))
    private val flow = StorageFlow(scope, storages) { changed++ }
    private val making = NewVaultFlow(scope, { null }) {}
    private val adding = DeviceAdding(scope, devices, Untold())
    private val scene by lazy {
        ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures, LocalQrReader provides reader) {
                    VaultPane(held, SyncState.UP_TO_DATE, flow, making, onClose = {}, adding = adding)
                }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun toTheWays() {
        hands.until(Res.string.vault_add_start)
        hands.touch(Res.string.vault_add_start)
        hands.until(Res.string.vault_add_ask)
    }

    private fun toTheCamera() {
        toTheWays()
        hands.touch(Res.string.vault_scan_start)
        hands.until(Res.string.vault_scan_warning)
    }

    private fun see(text: String) {
        camera.see(text)
        hands.frames()
    }

    private fun leaveTheApp() {
        departures.value++
        hands.frames()
    }

    private fun come() = devices.Guest().also {
        devices.coming.complete(InvitationReading.Met(it))
        hands.until(Res.string.vault_add_same, "Chambre")
    }

    @Test
    fun aTelevisionIsAddedByTheCodeThatItShows() {
        toTheCamera()
        see(CODE)
        assertEquals(listOf(CODE), devices.scanned, "once, however many pictures of it there are")
        hands.until(Res.string.vault_scan_waiting)
        assertFalse(camera.isHeld)
        val guest = come()
        assertTrue(hands.shows("042 917"))
        assertEquals(0, guest.asked)
        hands.touch(Res.string.vault_code_yes)
        hands.until(Res.string.vault_add_done, "Chambre")
        assertTrue(hands.shows(Res.string.vault_add_say_yes), "that one asks its user too")
        assertEquals(emptyList(), devices.invitations.toList(), "no code was shown here")
    }

    /** The network carries nothing between them, or the user does not wait for it. */
    @Test
    fun theAddressIsShownOnceItIsToBeTyped() {
        toTheCamera()
        see(CODE)
        hands.until(Res.string.vault_scan_waiting)
        assertFalse(hands.shows("coffre.example.org"))
        hands.touch(Res.string.vault_scan_address_now)
        hands.until(Res.string.vault_scan_address, hands.said(Res.string.vault_shown_type))
        val address = hands.nodes().single { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "coffre.example.org" } }
        assertNull(address.config.getOrNull(SemanticsProperties.LiveRegion))
        come()
        hands.touch(Res.string.vault_code_no)
        hands.until(Res.string.vault_add_differs)
        devices.coming = CompletableDeferred()
        hands.touch(Res.string.vault_scan_again)
        hands.until(Res.string.vault_scan_camera)
        assertTrue(camera.isHeld)
    }

    /** The camera goes on: the right one may come next. */
    @Test
    fun aCodeThatIsNotTheOneSaysWhatItIs() {
        devices.wrongCodes = listOf(WrongQr.FOREIGN, WrongQr.OTHER_SIDE, WrongQr.NEWER)
        toTheCamera()
        see("https://example.org/menu")
        hands.until(Res.string.vault_scan_foreign)
        see("a code of a vault")
        hands.until(Res.string.vault_scan_of_a_member, hands.said(Res.string.vault_storage_join))
        assertFalse(hands.shows(Res.string.vault_scan_foreign))
        see("a later one")
        hands.until(Res.string.vault_scan_newer)
        assertFalse(hands.shows("example.org/menu"))
        assertEquals(1, camera.opened, "it was never let go")
        see(CODE)
        hands.until(Res.string.vault_scan_waiting)
    }

    /** It is under the camera still: nobody has to look elsewhere for it to be read again. */
    @Test
    fun aCodeThatCameAsAnotherOneWasLookedAtIsReadOnceThatIsOver() {
        devices.wrongCodes = listOf(WrongQr.FOREIGN)
        devices.gate = CompletableDeferred()
        toTheCamera()
        see("https://example.org/menu")
        see(CODE)
        devices.gate?.complete(Unit)
        hands.until(Res.string.vault_scan_foreign)
        see(CODE)
        hands.until(Res.string.vault_scan_waiting)
        assertEquals(listOf("https://example.org/menu", CODE), devices.scanned)
    }

    @Test
    fun aCodeThatWasUsedAsksForAnotherOne() {
        toTheCamera()
        see(CODE)
        devices.coming.complete(InvitationReading.CodeUsed)
        hands.until(Res.string.vault_scan_used)
        hands.touch(Res.string.vault_scan_again)
        hands.until(Res.string.vault_scan_camera)
        devices.coming = CompletableDeferred()
        see(CODE)
        assertEquals(2, devices.scanned.size)
    }

    /** Asked for as the user goes to read a code, never before. */
    @Test
    fun aRefusalSaysWhyAndLeavesTheShortCode() {
        reader = FakeQrReader(CameraPermission.UNASKED)
        toTheWays()
        assertEquals(0, camera.asked)
        hands.touch(Res.string.vault_scan_start)
        assertEquals(1, camera.asked)
        assertEquals(0, camera.opened)
        camera.permission = CameraPermission.REFUSED
        hands.until(Res.string.vault_scan_refused)
        hands.touch(Res.string.vault_scan_allow)
        assertEquals(2, camera.asked)
        camera.permission = CameraPermission.BLOCKED
        hands.until(Res.string.vault_scan_blocked)
        assertFalse(hands.shows(Res.string.vault_scan_allow))
        hands.touch(Res.string.vault_scan_settings)
        assertEquals(3, camera.asked)
        hands.touch(Res.string.vault_add_by_code)
        hands.until("K7MP2 QX4Z9")
        assertEquals(listOf(true), devices.invitations)
    }

    @Test
    fun theCameraIsThereOnceItIsAllowed() {
        reader = FakeQrReader(CameraPermission.UNASKED)
        toTheCamera()
        camera.permission = CameraPermission.GIVEN
        hands.until(Res.string.vault_scan_camera)
        see(CODE)
        hands.until(Res.string.vault_scan_waiting)
    }

    @Test
    fun aCameraThatFailsLeavesTheShortCode() {
        toTheCamera()
        camera.control.failed()
        hands.until(Res.string.vault_scan_failed)
        assertFalse(camera.isHeld)
        assertTrue(hands.shows(Res.string.vault_add_by_code))
    }

    @Test
    fun aDeviceWithoutACameraHasTheWaysThereWere() {
        reader = null
        toTheWays()
        assertFalse(hands.shows(Res.string.vault_scan_start))
        hands.touch(Res.string.vault_add_by_code)
        hands.until("K7MP2 QX4Z9")
    }

    private fun send(type: PointerEventType, vararg fingers: Pair<Offset, Boolean>) {
        scene.sendPointerEvent(type, fingers.mapIndexed { at, (place, isDown) -> ComposeScenePointer(PointerId(at.toLong()), place, isDown, PointerType.Touch) })
        hands.frames(1)
    }

    private val picture get() = hands.nodes().single { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(hands.said(Res.string.vault_scan_camera)) }.boundsInRoot

    @Test
    fun theFingersZoomAndSayWhereToLook() {
        toTheCamera()
        assertTrue(hands.shows(Res.string.vault_scan_zoom_help))
        val middle = picture.center
        send(PointerEventType.Press, middle to true)
        send(PointerEventType.Release, middle to false)
        val first = assertNotNull(camera.control.focus)
        assertEquals(0.5f, first.x, 0.01f)
        assertEquals(0.5f, first.y, 0.01f)
        assertEquals(1f, camera.control.zoom)

        fun apart(by: Float) = arrayOf(middle - Offset(by, 0f) to true, middle + Offset(by, 0f) to true)
        send(PointerEventType.Press, *apart(30f))
        send(PointerEventType.Move, *apart(60f))
        assertEquals(2f, camera.control.zoom, 0.1f)
        send(PointerEventType.Move, *apart(140f))
        assertEquals(4f, camera.control.zoom, "no closer than the camera goes")
        send(PointerEventType.Release, *apart(140f).map { it.first to false }.toTypedArray())
        assertTrue(first === camera.control.focus, "two fingers are no touch")
    }

    /** For whoever has one hand, or cannot pinch. */
    @Test
    fun theButtonsZoomAndLightToo() {
        toTheCamera()
        hands.touch(Res.string.vault_scan_zoom_in)
        assertEquals(1.5f, camera.control.zoom, 0.01f)
        repeat(9) { hands.touch(Res.string.vault_scan_zoom_in) }
        assertEquals(4f, camera.control.zoom)
        repeat(9) { hands.touch(Res.string.vault_scan_zoom_out) }
        assertEquals(1f, camera.control.zoom)
        hands.touch(Res.string.vault_scan_lamp_on)
        assertTrue(camera.control.isLampOn)
        hands.touch(Res.string.vault_scan_lamp_off)
        assertFalse(camera.control.isLampOn)
    }

    @Test
    fun aCameraWithoutALampHasNoButtonForIt() {
        camera.hasLamp = false
        toTheCamera()
        assertFalse(hands.shows(Res.string.vault_scan_lamp_on))
    }

    @Test
    fun aCameraThatLooksForNothingIsNotSaidToBecomeSharp() {
        camera.canFocus = false
        toTheCamera()
        assertTrue(hands.shows(Res.string.vault_scan_zoom_only_help))
        assertFalse(hands.shows(Res.string.vault_scan_zoom_help))
    }

    /** Whoever comes back to the app may be somebody else. */
    @Test
    fun nothingIsReadAnyMoreOnceTheAppIsLeft() {
        toTheCamera()
        leaveTheApp()
        assertFalse(camera.isHeld)
        hands.until(Res.string.vault_add_start)
        toTheCamera()
        see(CODE)
        assertEquals(1, devices.open)
        leaveTheApp()
        assertEquals(0, devices.open)
        hands.until(Res.string.vault_add_forgotten)
        toTheCamera()
        assertTrue(steps.back())
        hands.until(Res.string.vault_add_ask)
        assertFalse(camera.isHeld)
    }

    private fun toTheCodeOfAVault() {
        held = HeldVault(VaultState.NONE, null)
        hands.until(Res.string.vault_storage_join)
        hands.touch(Res.string.vault_storage_join)
        hands.until(Res.string.vault_scan_join)
        hands.touch(Res.string.vault_scan_join)
        hands.until(Res.string.vault_scan_camera)
    }

    private fun goThere() {
        hands.until(Res.string.vault_scan_agree)
        hands.touch(Res.string.vault_scan_agree_yes)
    }

    /** Anybody may show such a code: this device goes nowhere before its user has seen where, and what that shares. */
    @Test
    fun theUserSeesWhereACodeLeadsBeforeAnythingIsAskedThere() {
        toTheCodeOfAVault()
        see(CODE)
        hands.until(Res.string.vault_scan_agree)
        assertTrue(hands.shows("coffre.example.org"))
        assertTrue(hands.shows(Res.string.vault_scan_agree_help))
        assertFalse(camera.isHeld)
        assertEquals(listOf(CODE), storages.seen)
        hands.touch(Res.string.vault_code_no)
        hands.until(Res.string.vault_storage_by_code)
        assertFalse(hands.shows(Res.string.vault_scan_agree))
        hands.touch(Res.string.vault_scan_join)
        see(CODE)
        hands.until(Res.string.vault_scan_agree)
        flow.forget()
        hands.frames()
        hands.until(Res.string.vault_shown_forgotten)
        assertFalse(hands.shows(Res.string.vault_scan_agree))
        hands.touch(Res.string.vault_scan_join)
        see(CODE)
        hands.until(Res.string.vault_scan_agree)
        assertTrue(steps.back())
        hands.until(Res.string.vault_storage_by_code)
        assertEquals(emptyList(), storages.scanned.toList(), "nobody said yes")
        assertNull(storages.answer)
        assertEquals(0, changed)
    }

    /** The camera is not there while the storage is asked, and a yes is given once. */
    @Test
    fun theAddressStaysInSightWhileTheStorageIsAsked() {
        toTheCodeOfAVault()
        see(CODE)
        hands.until(Res.string.vault_scan_agree)
        storages.gate = CompletableDeferred()
        hands.touch(Res.string.vault_scan_agree_yes)
        assertTrue(hands.shows("coffre.example.org"))
        assertFalse(hands.shows(Res.string.vault_scan_agree_yes))
        assertFalse(camera.isHeld)
        storages.gate?.complete(Unit)
        hands.until(Res.string.vault_storage_at, ORIGIN)
        assertEquals(listOf(CODE), storages.scanned)
        assertEquals(1, changed)
    }

    /** Once the user agreed to go there, neither an address nor a yes to the code is asked here. */
    @Test
    fun aPhoneWithoutAVaultJoinsByTheCodeOfADeviceThatIsInIt() {
        storages.otherSays = CompletableDeferred()
        toTheCodeOfAVault()
        see(CODE)
        goThere()
        hands.until("042 917")
        assertTrue(hands.shows(Res.string.vault_code_wait))
        assertFalse(hands.shows(Res.string.vault_code_yes))
        assertFalse(camera.isHeld)
        assertEquals(listOf(CODE), storages.scanned)
        assertEquals(0, changed)
        storages.otherSays.complete(null)
        hands.until(Res.string.vault_storage_at, ORIGIN)
        assertEquals(1, changed)
        assertEquals("https://coffre.example.org", flow.connected)
    }

    @Test
    fun aPhoneSaysWhichCodeItReadAndGoesOn() {
        storages.wrongCodes = mapOf("that of a TV that is alone" to Res.string.vault_scan_of_a_new_one)
        toTheCodeOfAVault()
        see("that of a TV that is alone")
        hands.until(Res.string.vault_scan_of_a_new_one)
        assertEquals(1, camera.opened)
        see(CODE)
        goThere()
        assertEquals(1, changed)
    }

    @Test
    fun aCodeOfAVaultThatLeadsNowhereSaysSoWhereTheOtherWaysAre() {
        fun assertSaid(why: StringResource) {
            hands.until(why)
            assertTrue(hands.shows(Res.string.vault_storage_by_code))
            assertFalse(camera.isHeld)
        }
        storages.scans = listOf(Meeting.Refused(Res.string.vault_scan_over))
        toTheCodeOfAVault()
        see(CODE)
        goThere()
        assertSaid(Res.string.vault_scan_over)
        storages.otherSays = CompletableDeferred<StringResource?>().also { it.complete(Res.string.vault_scan_over) }
        hands.touch(Res.string.vault_scan_join)
        see(CODE)
        goThere()
        assertSaid(Res.string.vault_scan_over)
        assertEquals(0, changed)
    }

    @Test
    fun aCutOfTheNetworkIsTriedAgainWithTheSameDevice() {
        storages.isCut = true
        toTheCodeOfAVault()
        see(CODE)
        goThere()
        hands.until(Res.string.vault_words_try)
        assertTrue(hands.shows("042 917"))
        storages.isCut = false
        hands.touch(Res.string.vault_words_try)
        assertEquals(1, changed)
        assertEquals(1, storages.scanned.size)
    }

    @Test
    fun theOtherDeviceIsToldAsThisOneGivesUp() {
        storages.otherSays = CompletableDeferred()
        toTheCodeOfAVault()
        see(CODE)
        goThere()
        hands.until("042 917")
        assertTrue(steps.back())
        hands.frames()
        assertEquals("no", storages.answer)
        assertEquals(1, changed, "it may have been written all the same: what this device has is read again")
        assertTrue(steps.back())
        hands.until(Res.string.vault_storage_by_code)
        assertFalse(camera.isHeld)
    }

    private companion object {
        const val CODE = "QORVEL:FICTIVE"
        const val ORIGIN = "coffre.example.org"
    }
}
