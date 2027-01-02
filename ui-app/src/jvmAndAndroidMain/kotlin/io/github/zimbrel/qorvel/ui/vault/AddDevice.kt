package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.vault.AnsweredCode
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.WrongQr
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_again
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_by_qr
import io.github.zimbrel.qorvel.resources.vault_add_code_help
import io.github.zimbrel.qorvel.resources.vault_add_doubt
import io.github.zimbrel.qorvel.resources.vault_add_once
import io.github.zimbrel.qorvel.resources.vault_add_qr_help
import io.github.zimbrel.qorvel.resources.vault_add_qr_only
import io.github.zimbrel.qorvel.resources.vault_add_qr_only_camera
import io.github.zimbrel.qorvel.resources.vault_add_qr_said
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_same_what
import io.github.zimbrel.qorvel.resources.vault_add_say_yes
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_add_wait
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_same_help
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.resources.vault_scan_address
import io.github.zimbrel.qorvel.resources.vault_scan_address_now
import io.github.zimbrel.qorvel.resources.vault_scan_again
import io.github.zimbrel.qorvel.resources.vault_scan_foreign
import io.github.zimbrel.qorvel.resources.vault_scan_new_help
import io.github.zimbrel.qorvel.resources.vault_scan_newer
import io.github.zimbrel.qorvel.resources.vault_scan_of_a_member
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_scan_waiting
import io.github.zimbrel.qorvel.resources.vault_shown_type
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.AddDeviceFlow
import io.github.zimbrel.qorvel.tv.vault.AddStep
import io.github.zimbrel.qorvel.tv.vault.QrCode
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.tv.vault.canAdd
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource

/** The way another device comes in the vault from the page of the vault, which has it over it once it [isOpen]. What comes of it once the app was left goes to [untold], and to that page. */
@Stable
internal class DeviceAdding(scope: CoroutineScope, val devices: HouseholdDevices, private val untold: Untold) {
    var isOpen by mutableStateOf(false)
        private set
    val flow = AddDeviceFlow(scope, devices) { said ->
        untold.said = said
        isOpen = false
    }
    val said: List<Said> get() = untold.said

    fun start() {
        untold.said = emptyList()
        flow.restart()
        isOpen = true
    }

    fun leave() {
        flow.restart()
        isOpen = false
    }

    fun back() {
        if (!flow.back()) leave()
    }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        if (isOpen) flow.forget()
    }

    fun close() = flow.close()
}

/** That of the [household], for whoever [isAllowed] tells may add a device, at each step, with the PINs that [given] tells were given. */
@Composable
internal fun rememberDeviceAdding(household: DeviceHousehold, isAllowed: () -> Boolean, given: () -> List<PinPass>): DeviceAdding {
    val scope = rememberCoroutineScope()
    val mayAdd by rememberUpdatedState(isAllowed)
    val passes by rememberUpdatedState(given)
    return remember(household) {
        household.untold.open()
        DeviceAdding(scope, household.devices({ passes() }) { mayAdd() }, household.untold)
    }
}

/** The page of [adding] while it is open: whether it is. A code is worth nothing once this is left, or the app. What came of it may lead to the devices that are [listed], null where they are not. */
@Composable
internal fun AddDevicePage(adding: DeviceAdding, listed: ListedDevices? = null): Boolean {
    DisposableEffect(adding) { onDispose(adding::close) }
    OnDeparture(adding::forget)
    BackStep(adding.isOpen, adding::back)
    if (!adding.isOpen) return false
    val shown = adding.devices.shown.collectAsState(null).value
    val origin = shown?.origin.orEmpty()
    val step = adding.flow.step
    key(step) {
        SettingsPage(stringResource(Res.string.vault_add_start), onClose = adding::back) {
            Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
                when (step) {
                    AddStep.Ask -> Ask(adding.flow)
                    AddStep.Busy -> Busy()
                    is AddStep.Showing -> Shown(step.invitation, origin.removePrefix("https://"))
                    is AddStep.Scanning -> Scan(step, adding.flow)
                    is AddStep.Answering -> Answered(step.code)
                    is AddStep.Comparing -> Compare(step, adding.flow)
                    is AddStep.Over -> Over(step, adding, listed) { shown?.members?.find { it.id == step.added } }
                }
            }
        }
    }
    return true
}

/** What leads there, once nothing is to be settled first, with the address of the storage, [origin], which the other device asks for. */
@Composable
internal fun AddDeviceDoor(adding: DeviceAdding, origin: String) {
    if (adding.devices.shown.collectAsState(null).value?.canAdd != true) return
    Told(stringResource(Res.string.vault_linked_address, origin.removePrefix("https://")))
    GuideButton(stringResource(Res.string.vault_add_start), isMain = true, adding::start)
}

/** The QR code of a TV first, where this device has a camera: nothing is typed then. The short code otherwise, which every app takes; the QR code of this one is for the site and for another phone. */
@Composable
private fun Ask(flow: AddDeviceFlow) {
    val hasCamera = LocalQrReader.current != null
    BasicText(stringResource(Res.string.vault_add_ask), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Choices {
        if (hasCamera) GuideButton(stringResource(Res.string.vault_scan_start), isMain = true, flow::scan)
        GuideButton(stringResource(Res.string.vault_add_by_code), isMain = !hasCamera) { flow.show(isTyped = true) }
        GuideButton(stringResource(Res.string.vault_add_by_qr), isMain = false) { flow.show(isTyped = false) }
    }
    // A TV is read by the camera, then.
    Help(stringResource(if (hasCamera) Res.string.vault_add_qr_only_camera else Res.string.vault_add_qr_only))
}

@Composable
private fun Scan(step: AddStep.Scanning, flow: AddDeviceFlow) {
    val reader = LocalQrReader.current ?: return
    val join = stringResource(Res.string.vault_storage_join)
    val wrong = when (step.wrong) {
        null -> null
        WrongQr.FOREIGN -> stringResource(Res.string.vault_scan_foreign)
        WrongQr.OTHER_SIDE -> stringResource(Res.string.vault_scan_of_a_member, join)
        WrongQr.NEWER -> stringResource(Res.string.vault_scan_newer)
    }
    ScanPage(reader, stringResource(Res.string.vault_scan_new_help, stringResource(Res.string.settings_vault), join), wrong, flow::read, stringResource(Res.string.vault_add_by_code)) { flow.show(isTyped = true) }
}

/** The other device answers by itself over the network of the home, or else once the address of the storage is typed there. */
@Composable
private fun Answered(code: AnsweredCode) = Column(Modifier.keepScreenOn(), Arrangement.spacedBy(12.dp)) {
    val address = code.address.collectAsState().value
    if (address == null) {
        Going(Res.string.vault_scan_waiting)
        GuideButton(stringResource(Res.string.vault_scan_address_now), isMain = false, code::showAddress)
    } else {
        Told(stringResource(Res.string.vault_scan_address, stringResource(Res.string.vault_shown_type)))
        InSight(address.removePrefix("https://"), size = 28)
        Going(Res.string.vault_add_wait)
    }
}

/** The screen stays on: the user has the other device in hand, and a code is given up with the screen. */
@Composable
private fun Shown(invitation: DeviceInvitation, address: String) = Column(Modifier.keepScreenOn(), Arrangement.spacedBy(12.dp)) {
    val qrCode = invitation.qrCode
    if (qrCode == null) {
        Told(stringResource(Res.string.vault_add_code_help, address))
        InSight(invitation.shortCode.orEmpty(), size = 40)
    } else {
        Told(stringResource(Res.string.vault_add_qr_help))
        QrCode(qrCode, stringResource(Res.string.vault_add_qr_said), QR_SIDE)
    }
    Help(stringResource(Res.string.vault_add_once))
    Going(Res.string.vault_add_wait)
}

/** The no is what stands out: a yes is not to be given by a touch too many. */
@Composable
private fun Compare(step: AddStep.Comparing, flow: AddDeviceFlow) = Column(Modifier.keepScreenOn(), Arrangement.spacedBy(12.dp)) {
    step.why?.let { Fault(stringResource(it)) }
    BasicText(stringResource(Res.string.vault_add_same, step.device.name), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Code(step.device.code)
    Told(stringResource(Res.string.vault_add_same_what))
    Help(stringResource(Res.string.vault_code_same_help))
    Choices {
        GuideButton(stringResource(Res.string.vault_code_no), isMain = true, flow::disagree)
        GuideButton(stringResource(Res.string.vault_code_yes), isMain = false, flow::agree)
    }
}

/** One that is to go is taken out from here, as on the list; the others that something is to be done of are looked at there. [added] gives the device that came in. */
@Composable
private fun Over(step: AddStep.Over, adding: DeviceAdding, listed: ListedDevices?, added: () -> VaultMember?) {
    WhatIsSaid(step.said)
    Choices {
        if (step.canBeginAgain) GuideButton(stringResource(if (adding.flow.isScanned) Res.string.vault_scan_again else Res.string.vault_add_again), isMain = true) { adding.flow.again() }
        if (listed != null && step.isHalf) GuideButton(stringResource(Res.string.vault_devices_remove), isMain = false) {
            val device = added()
            adding.leave()
            if (device != null) listed.look(device) else listed.open()
        } else if (listed != null && step.said.any { it.text in OF_THE_LIST }) GuideButton(stringResource(Res.string.vault_devices_title), isMain = false) {
            adding.leave()
            listed.open()
        }
        GuideButton(stringResource(Res.string.guide_close), isMain = !step.canBeginAgain, adding::leave)
    }
}

/** What asks to look at the list of the devices. */
private val OF_THE_LIST = setOf(Res.string.vault_add_say_yes, Res.string.vault_add_doubt)
private val QR_SIDE = 290.dp
