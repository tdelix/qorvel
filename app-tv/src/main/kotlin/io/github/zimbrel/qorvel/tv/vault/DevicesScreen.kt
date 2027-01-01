package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_add_no_storage
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_backup_former_keep
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_device_cut
import io.github.zimbrel.qorvel.resources.vault_device_maybe_cut
import io.github.zimbrel.qorvel.resources.vault_device_same_name
import io.github.zimbrel.qorvel.resources.vault_devices_added_by
import io.github.zimbrel.qorvel.resources.vault_devices_added_by_words
import io.github.zimbrel.qorvel.resources.vault_devices_alone
import io.github.zimbrel.qorvel.resources.vault_devices_clock
import io.github.zimbrel.qorvel.resources.vault_devices_keep
import io.github.zimbrel.qorvel.resources.vault_devices_leaving
import io.github.zimbrel.qorvel.resources.vault_devices_let_in
import io.github.zimbrel.qorvel.resources.vault_devices_no_storage
import io.github.zimbrel.qorvel.resources.vault_devices_not_this
import io.github.zimbrel.qorvel.resources.vault_devices_out
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_devices_remove_ask
import io.github.zimbrel.qorvel.resources.vault_devices_remove_lost
import io.github.zimbrel.qorvel.resources.vault_devices_remove_set
import io.github.zimbrel.qorvel.resources.vault_devices_remove_what
import io.github.zimbrel.qorvel.resources.vault_devices_removed
import io.github.zimbrel.qorvel.resources.vault_devices_this
import io.github.zimbrel.qorvel.resources.vault_host_asked
import io.github.zimbrel.qorvel.resources.vault_issue_earlier
import io.github.zimbrel.qorvel.resources.vault_issue_left_out
import io.github.zimbrel.qorvel.resources.vault_issue_left_out_words
import io.github.zimbrel.qorvel.resources.vault_issue_returned
import io.github.zimbrel.qorvel.resources.vault_issue_returned_help
import io.github.zimbrel.qorvel.resources.vault_issue_returned_yes
import io.github.zimbrel.qorvel.resources.vault_issue_unreadable
import io.github.zimbrel.qorvel.resources.vault_issue_words_needed
import io.github.zimbrel.qorvel.resources.vault_restore_devices
import io.github.zimbrel.qorvel.resources.vault_storage_answer_about
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_storage_returning
import io.github.zimbrel.qorvel.resources.vault_take_back_about
import io.github.zimbrel.qorvel.resources.vault_take_back_added_since
import io.github.zimbrel.qorvel.resources.vault_take_back_others_out
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/**
 * The devices of the vault: who is there, who comes and who leaves, and what the user is to settle when it went on without this one. The screen of the vault alone opens it, and only once that one is
 * offered ([IS_VAULT_OFFERED]).
 *
 * @param onStorage there is no storage, or it does not know this device any more: [StorageScreen] settles it.
 * @param isToAdd whoever opens it adds a device, as soon as nothing else is to be settled first; [onAdding] once that is seen to.
 * @param onAdd gets what goes on to add a device, from the list, once whoever is there gave what is asked for first.
 * @param onReturn as [onAdd], for a device that was taken out to be let back in.
 * @param untold what came of what was asked from here, for whoever opens it next.
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 */
@Composable
internal fun DevicesScreen(devices: HouseholdDevices, onStorage: () -> Unit, onTop: () -> Unit, modifier: Modifier = Modifier, untold: Untold = remember { Untold() }, isToAdd: Boolean = false, onAdding: () -> Unit = {}, onAdd: (goOn: () -> Unit) -> Unit = { it() }, onReturn: (goOn: () -> Unit) -> Unit = { it() }) {
    val scope = rememberCoroutineScope()
    val flow = remember(devices, untold) { DevicesFlow(scope, devices, untold) }
    val shown by devices.shown.collectAsStateWithLifecycle(null)
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.forget() }
    LaunchedEffect(flow, shown) { shown?.let(flow::note) }
    val currentOnAdding by rememberUpdatedState(onAdding)
    LaunchedEffect(flow, isToAdd, shown) {
        // The storage may have come a moment ago.
        val known = shown?.takeIf { isToAdd && it.origin != null } ?: return@LaunchedEffect
        if (known.canAdd && flow.page == DevicesPage.List) flow.startAdding(hasStorage = true)
        currentOnAdding()
    }
    VaultFrame({ if (!flow.back()) onTop() }, modifier) {
        val known = shown ?: return@VaultFrame Page(stringResource(Res.string.vault_restore_devices)) { Text("", Modifier.focusedFirst().focusable()) }
        when (val page = flow.page) {
            DevicesPage.List -> DeviceList(flow, known, onStorage, onAdd, onReturn)
            DevicesPage.Own -> Page(known.members.firstOrNull { it.isThisOne }?.name.orEmpty()) {
                Text(stringResource(Res.string.vault_devices_not_this), Modifier.said().focusedFirst().focusable(), color = CadranColors.Text, style = cadranText(15.sp))
            }
            is DevicesPage.NoStorage -> Page(stringResource(Res.string.vault_restore_devices)) {
                Text(stringResource(if (page.isToAdd) Res.string.vault_add_no_storage else Res.string.vault_devices_no_storage), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
                Button(onStorage, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_connect)) }
            }
            is DevicesPage.Removing -> Removing(page.device, known, flow::back) { flow.remove(page.device) }
            DevicesPage.TakingBack -> TakingBack(flow.takeBack, known.hosts)
            DevicesPage.Adding -> AddDevicePane(flow.add, known.origin.orEmpty(), flow::leaveAdding) { added -> known.members.find { it.id == added }?.let { flow.look(it, hasStorage = true) } }
        }
    }
}

/** The remote is on what goes on from there: what is to be settled, or else the first thing to choose. */
@Composable
private fun DeviceList(flow: DevicesFlow, shown: DevicesShown, onStorage: () -> Unit, onAdd: (goOn: () -> Unit) -> Unit, onReturn: (goOn: () -> Unit) -> Unit) =
    Column(Modifier.padding(start = 235.dp, top = if (LocalDensity.current.fontScale > 1f) 22.dp else 60.dp).widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Apart from what scrolls, as the remote may go further down than the screen is high.
        Text(stringResource(Res.string.vault_restore_devices), color = CadranColors.Text, style = cadranTitle(30.sp))
        Lines(Modifier) {
            // Room for the first button, which grows under the remote.
            Spacer(Modifier)
            WhatIsSaid(flow.work, flow.work.said + flow.untold.said)
            if (shown.members.isEmpty()) {
                Text(stringResource(Res.string.vault_backup_no_vault), Modifier.said().focusedFirst().focusable(), color = CadranColors.Text, style = cadranText(15.sp))
                return@Lines
            }
            val issue = shown.issue
            val isSettled = shown.isSettled
            flow.removed.forEach { Text(stringResource(Res.string.vault_devices_removed, it.name), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp)) }
            val host = shown.hosts.firstOrNull().takeIf { isSettled }
            if (host != null) key(host.id) { HostInQuestion(host, { flow.keepHost(host) }) { flow.remove(host) } }
            if (isSettled) Guests(flow, shown)
            if (shown.isRefused) {
                Fault(stringResource(Res.string.vault_storage_refused))
                Button(onStorage, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_join)) }
            } else if (issue != null) {
                key(issue) { Issue(issue, flow, shown.members) { onReturn { flow.letBackIn(issue) } } }
            }
            val listed = shown.members.sortedBy { if (it.isThisOne) 0 else if (it.isActive) 1 else 2 }
            val first = listed.firstOrNull { it.id == flow.last }
            if (isSettled) {
                Button({ if (shown.origin == null) flow.startAdding(hasStorage = false) else onAdd { flow.startAdding(hasStorage = true) } }, if (first == null && host == null) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) {
                    Text(stringResource(Res.string.vault_add_start))
                }
            }
            for (device in listed) key(device.id) {
                val focused = if (isSettled && host == null && device == first) Modifier.focusedFirst() else Modifier
                val canLook = isSettled && device.isActive && device.id !in shown.leaving
                Member(device, shown, focused, if (canLook) ({ flow.look(device, hasStorage = shown.origin != null) }) else null)
            }
            if (listed.none { it.isActive && !it.isThisOne }) Help(stringResource(Res.string.vault_devices_alone))
        }
    }

/** Those that came in by a device that was taken out from here, asked about until the user answers: whoever took one in may have done it for somebody else. */
@Composable
private fun ColumnScope.Guests(flow: DevicesFlow, shown: DevicesShown) {
    val said = HashSet<String>()
    for ((from, all) in shown.guests) {
        val guests = all.filter { said.add(it.id) }
        if (guests.isEmpty()) continue
        Text(stringResource(Res.string.vault_devices_let_in, from.name), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
        guests.forEach { Member(it, shown, Modifier) { flow.look(it, hasStorage = shown.origin != null) } }
        Button({ flow.keep(guests) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_former_keep)) }
    }
}

/** A line of the list, in reach of the remote even with nothing to do of it: whatever is under it has to come up. */
@Composable
private fun Member(device: VaultMember, shown: DevicesShown, modifier: Modifier, onLook: (() -> Unit)?) {
    val adder = shown.members.find { it.id == device.addedBy }
    val lines = listOfNotNull(
        when {
            device.addedBy == null -> stringResource(Res.string.vault_devices_added_by_words)
            adder != null -> stringResource(Res.string.vault_devices_added_by, adder.name)
            else -> null
        },
        if (!device.isActive) stringResource(Res.string.vault_devices_out) else null,
        if (device.id in shown.leaving) stringResource(Res.string.vault_devices_leaving) else null,
        when (device.id) {
            in shown.cut -> stringResource(Res.string.vault_device_cut)
            in shown.mayBeCut -> stringResource(Res.string.vault_device_maybe_cut)
            else -> null
        },
        if (device.isThisOne && shown.isClockAhead) stringResource(Res.string.vault_devices_clock) else null,
    )
    val name = listOfNotNull(device.name, device.platform, if (device.isThisOne) stringResource(Res.string.vault_devices_this) else null).joinToString(" · ")
    if (onLook == null) {
        var isFocused by remember { mutableStateOf(false) }
        val edge = Modifier.border(1.dp, if (isFocused) CadranColors.TextSecondary else Color.Transparent, LINE)
        Column(modifier.onFocusChanged { isFocused = it.isFocused }.focusable().semantics(mergeDescendants = true) {}.then(edge).widthIn(min = 420.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (device.isActive) CadranColors.Text else CadranColors.TextSecondary, style = cadranText(15.sp))
            lines.forEach { Text(it, color = CadranColors.TextSecondary, style = cadranText(12.sp)) }
        }
        return
    }
    Button(onLook, modifier.widthIn(min = 420.dp), shape = ButtonDefaults.shape(LINE), colors = cadranButtonColors()) {
        Column {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = cadranText(15.sp))
            lines.forEach { Text(it, style = cadranText(12.sp)) }
        }
    }
}

/** What stopped the exchange, and the way out of it. */
@Composable
private fun ColumnScope.Issue(issue: KeyringIssue, flow: DevicesFlow, members: List<VaultMember>, onLetBackIn: () -> Unit) {
    val names = members.filter { it.id in issue.devices }.joinToString { it.name }
    val isAsked = issue.kind == KeyringIssue.Kind.RETURNED && flow.isRefused != issue
    Text(
        when (issue.kind) {
            KeyringIssue.Kind.LEFT_OUT -> if (names.isEmpty()) stringResource(Res.string.vault_issue_left_out_words) else stringResource(Res.string.vault_issue_left_out, names)
            KeyringIssue.Kind.WORDS_NEEDED -> stringResource(Res.string.vault_issue_words_needed)
            KeyringIssue.Kind.RETURNED -> stringResource(Res.string.vault_issue_returned, names)
            KeyringIssue.Kind.EARLIER -> stringResource(Res.string.vault_issue_earlier)
            KeyringIssue.Kind.UNREADABLE -> stringResource(Res.string.vault_issue_unreadable)
        },
        Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp),
    )
    if (issue.kind == KeyringIssue.Kind.RETURNED) Help(stringResource(Res.string.vault_issue_returned_help))
    if (isAsked) {
        Buttons {
            Button({ flow.refuseBack(issue) }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_code_no)) }
            Button(onLetBackIn, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_issue_returned_yes)) }
        }
    } else {
        Button(flow::startTakingBack, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_unreadable_start)) }
    }
}

/** The remote is on what changes nothing: a device is not to be taken out by an OK too many. */
@Composable
private fun Removing(device: VaultMember, shown: DevicesShown, onKeep: () -> Unit, onRemove: () -> Unit) = Page(stringResource(Res.string.vault_devices_remove_ask, device.name)) {
    if (shown.members.any { it.id != device.id && it.isActive && it.name.isLike(device.name) }) Told(Res.string.vault_device_same_name)
    Text(stringResource(Res.string.vault_devices_remove_what), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    Buttons {
        Button({ onKeep() }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_devices_keep)) }
        Button(onRemove, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_devices_remove)) }
    }
    Help(stringResource(Res.string.vault_devices_remove_set))
    Help(stringResource(Res.string.vault_devices_remove_lost))
}

@Composable
private fun TakingBack(flow: TakeBackFlow, hosts: List<VaultMember>) {
    val seen = flow.seen
    when {
        flow.work.isBusy -> Busy()
        seen != null -> VaultDevices(seen.devices, flow.places, flow.work, flow::answer, Res.string.vault_unreadable_start, flow::takeBack) {
            seen.takenOut?.let { Text(it.text(flow.places), color = CadranColors.Text, style = cadranText(15.sp)) }
            val asked = hosts.filter { host -> seen.devices.any { it.id == host.id } }
            if (asked.isNotEmpty()) Text(stringResource(Res.string.vault_host_asked, asked.joinToString { it.name }), color = CadranColors.Text, style = cadranText(15.sp))
            val returning = seen.devices.filter { it.id in seen.returning }
            if (returning.isNotEmpty()) Text(stringResource(Res.string.vault_storage_returning, returning.joinToString { it.name }), color = CadranColors.Text, style = cadranText(15.sp))
            if (seen.addedSince.isNotEmpty()) Text(stringResource(Res.string.vault_take_back_added_since, seen.addedSince.joinToString { it.name }), color = CadranColors.Text, style = cadranText(15.sp))
            if (seen.mayLeaveOthersOut) Told(Res.string.vault_take_back_others_out)
            Help(stringResource(if (seen.from == DevicesFrom.SPOILED_STORAGE) Res.string.vault_storage_answer_about else Res.string.vault_take_back_about))
        }
        !flow.words.isComplete -> WordsTyping(flow.words, flow::choose)
        else -> WordsReview(flow.words, flow.isCorrected, flow::look)
    }
}

/** That of a line of up to four texts, which the ends of a round button would cut. */
private val LINE = RoundedCornerShape(16.dp)
