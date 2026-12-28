package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_device_added_by
import io.github.zimbrel.qorvel.resources.vault_device_added_with_words
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back
import io.github.zimbrel.qorvel.resources.vault_device_put_back_about
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_let_in
import io.github.zimbrel.qorvel.resources.vault_device_put_back_no
import io.github.zimbrel.qorvel.resources.vault_device_put_back_suspect
import io.github.zimbrel.qorvel.resources.vault_device_put_back_yes
import io.github.zimbrel.qorvel.resources.vault_device_returning
import io.github.zimbrel.qorvel.resources.vault_device_same_name
import io.github.zimbrel.qorvel.resources.vault_device_unanswered
import io.github.zimbrel.qorvel.resources.vault_restore_devices
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_restore_kept
import io.github.zimbrel.qorvel.resources.vault_restore_removed
import io.github.zimbrel.qorvel.resources.vault_storage_answer_about
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_connect_about
import io.github.zimbrel.qorvel.resources.vault_storage_devices_about
import io.github.zimbrel.qorvel.resources.vault_storage_go
import io.github.zimbrel.qorvel.resources.vault_storage_in_place
import io.github.zimbrel.qorvel.resources.vault_storage_own_device
import io.github.zimbrel.qorvel.resources.vault_storage_return
import io.github.zimbrel.qorvel.resources.vault_storage_returning
import io.github.zimbrel.qorvel.resources.vault_storage_spoiled_about
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_added_by
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_added_with_words
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_by
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_let_in
import io.github.zimbrel.qorvel.resources.vault_storage_unlike_held
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.BackupWork
import io.github.zimbrel.qorvel.tv.vault.DevicePlaces
import io.github.zimbrel.qorvel.tv.vault.FoundVault
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.ROUND
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The devices that the vault is said to have, with their places in it: the user knows which ones are still there. One that was taken out already is given its place back once that is confirmed. */
@Composable
internal fun DevicesStep(flow: StorageFlow) {
    val found = flow.found
    val seen = flow.seen
    val devices = found?.devices ?: seen?.others ?: return
    val go = if (found != null) Res.string.vault_storage_go else Res.string.vault_storage_connect
    VaultDevices(devices, flow.places, flow.work, flow::answer, go, if (found != null) flow::join else flow::putThere) {
        if (found != null) AboutFound(found, flow.goal) else if (seen != null) AboutSeen(seen)
    }
}

/** The [devices] of a vault with their [places] in it, under what is at stake, [about]; [onGo] goes on with them. */
@Composable
internal fun VaultDevices(
    devices: List<VaultDevice>,
    places: DevicePlaces,
    work: BackupWork,
    onAnswer: (VaultDevice, isKept: Boolean) -> Unit,
    go: StringResource,
    onGo: () -> Unit,
    about: @Composable () -> Unit,
) {
    val toConfirm = places.toConfirm
    if (toConfirm != null) return PutBack(toConfirm, places, devices.any { it.id != toConfirm.id && it.name.isLike(toConfirm.name) }) { onAnswer(toConfirm, it) }
    BasicText(stringResource(Res.string.vault_restore_devices), Modifier.semantics { heading() }, style = text(18, CadranColors.Text, FontWeight.Bold))
    WhatIsSaid(work)
    about()
    devices.forEach { DevicePlace(it, places, onAnswer) }
    GuideButton(stringResource(go), isMain = true, onGo)
}

@Composable
private fun AboutFound(found: FoundVault, goal: StorageGoal) {
    when (goal) {
        StorageGoal.CONNECT -> Told(stringResource(Res.string.vault_storage_in_place))
        StorageGoal.JOIN_IN_PLACE -> Told(stringResource(Res.string.vault_restore_in_place))
        StorageGoal.RETURN -> Told(stringResource(Res.string.vault_storage_return))
        StorageGoal.JOIN -> Unit
    }
    if (found.isEndUnreadable) Told(stringResource(Res.string.vault_storage_spoiled_about))
    if (found.isUnlikeHeld) Told(stringResource(Res.string.vault_storage_unlike_held))
    found.takenOut?.let { Told(it.text()) }
    val returning = found.devices.filter { it.id in found.returning }
    if (returning.isNotEmpty()) Told(stringResource(Res.string.vault_storage_returning, returning.joinToString { it.name }))
    Help(stringResource(if (found.from == DevicesFrom.SPOILED_STORAGE) Res.string.vault_storage_answer_about else Res.string.vault_storage_devices_about))
}

@Composable
private fun AboutSeen(seen: SeenDevices) {
    Told(stringResource(Res.string.vault_storage_own_device, seen.own.shown()))
    Help(stringResource(Res.string.vault_storage_connect_about))
}

private fun VaultDevice.shown() = "$name · $platform"

/** Whether they would be taken for one another at a glance. */
private fun String.isLike(other: String) = trim().equals(other.trim(), ignoreCase = true)

/** Whether [device] keeps its place: one of the two answers shows as chosen, unless nothing that is proposed is worth agreeing to. */
@Composable
private fun DevicePlace(device: VaultDevice, places: DevicePlaces, onAnswer: (VaultDevice, isKept: Boolean) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
    val isAnswered = device.id !in places.unanswered
    Column {
        BasicText(device.shown(), style = text(16, CadranColors.Text, FontWeight.Bold))
        device.addedBy?.let { BasicText(it.text(), style = text(13, CadranColors.TextSecondary)) }
        if (device.id in places.returning) BasicText(stringResource(Res.string.vault_device_returning), style = text(13, CadranColors.TextSecondary))
        if (device.id in places.guests) BasicText(stringResource(Res.string.vault_device_guest), style = text(13, CadranColors.TextSecondary))
        if (!isAnswered) BasicText(stringResource(Res.string.vault_device_unanswered), style = text(13, CadranColors.TextSecondary))
    }
    Box(Modifier.selectableGroup()) {
        Choices {
            for (isKept in listOf(false, true)) {
                val isChosen = isAnswered && isKept == device.id !in places.without
                val answer = stringResource(if (isKept) Res.string.vault_restore_kept else Res.string.vault_restore_removed)
                // Whose answer it is, is heard too.
                val said = "${device.shown()}, $answer"
                Box(
                    Modifier.heightIn(min = 48.dp).clip(ROUND).background(CadranColors.Surface).border(if (isChosen) 2.dp else 1.dp, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                        .selectable(isChosen, role = Role.RadioButton) { onAnswer(device, isKept) }.semantics { contentDescription = said }.padding(horizontal = 14.dp),
                    Alignment.Center,
                ) { BasicText(if (isChosen) "$CHOSEN $answer" else answer, style = text(15, CadranColors.Text, if (isChosen) FontWeight.Bold else FontWeight.Normal)) }
            }
        }
    }
}

/** [isNamedTwice]: another device that is shown has the same name. The careful answer is the first one, and the one that stands out. */
@Composable
private fun PutBack(device: VaultDevice, places: DevicePlaces, isNamedTwice: Boolean, onAnswer: (isKept: Boolean) -> Unit) {
    val why = when (device.id) {
        in places.returning -> Res.string.vault_device_put_back_about
        in places.suspects -> Res.string.vault_device_put_back_suspect
        in places.letInBy - places.cameBy -> Res.string.vault_device_put_back_let_in
        else -> Res.string.vault_device_put_back_guest
    }
    BasicText(stringResource(Res.string.vault_device_put_back, device.name), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Told(listOfNotNull(device.platform, device.addedBy?.text()).joinToString(" · "))
    if (isNamedTwice) Told(stringResource(Res.string.vault_device_same_name))
    Going(why)
    Choices {
        GuideButton(stringResource(Res.string.vault_device_put_back_no), isMain = true) { onAnswer(false) }
        GuideButton(stringResource(Res.string.vault_device_put_back_yes), isMain = false) { onAnswer(true) }
    }
}

@Composable
private fun AddedBy.text() = when (this) {
    AddedBy.Words -> stringResource(Res.string.vault_device_added_with_words)
    is AddedBy.Device -> stringResource(Res.string.vault_device_added_by, name)
}

/** Why some lose their place unasked and how to keep them, then who had let in the one that this comes from. */
@Composable
private fun TakenOut.text(): String {
    val what = when {
        isByThere -> Res.string.vault_storage_taken_out
        suspects.isNotEmpty() -> Res.string.vault_storage_taken_out_let_in
        else -> Res.string.vault_storage_taken_out_by
    }
    val added = when (val adder = addedBy) {
        AddedBy.Words -> stringResource(Res.string.vault_storage_taken_out_added_with_words, by)
        is AddedBy.Device -> stringResource(Res.string.vault_storage_taken_out_added_by, by, adder.name)
        null -> null
    }
    return listOfNotNull(stringResource(what, by), added).joinToString(" ")
}

private const val CHOSEN = "✓"
