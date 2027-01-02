package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.profile.PinPass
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
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.resources.vault_host_asked
import io.github.zimbrel.qorvel.resources.vault_issue_earlier
import io.github.zimbrel.qorvel.resources.vault_issue_left_out
import io.github.zimbrel.qorvel.resources.vault_issue_left_out_words
import io.github.zimbrel.qorvel.resources.vault_issue_returned
import io.github.zimbrel.qorvel.resources.vault_issue_returned_help
import io.github.zimbrel.qorvel.resources.vault_issue_returned_yes
import io.github.zimbrel.qorvel.resources.vault_issue_unreadable
import io.github.zimbrel.qorvel.resources.vault_issue_words_needed
import io.github.zimbrel.qorvel.resources.vault_storage_answer_about
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_storage_returning
import io.github.zimbrel.qorvel.resources.vault_take_back_about
import io.github.zimbrel.qorvel.resources.vault_take_back_added_since
import io.github.zimbrel.qorvel.resources.vault_take_back_others_out
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.DevicesFlow
import io.github.zimbrel.qorvel.tv.vault.DevicesPage
import io.github.zimbrel.qorvel.tv.vault.PIN_RIGHT
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.TakeBackFlow
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.tv.vault.isSettled
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.settings.ROUND
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The [devices] of the vault, over the page of the vault while it [isOpen]: who is there and who leaves, and what is to be settled when the vault went on without this one. What comes of it goes to [untold]. */
@Stable
internal class ListedDevices(scope: CoroutineScope, val devices: HouseholdDevices, untold: Untold) {
    val flow = DevicesFlow(scope, devices, untold)
    var isOpen by mutableStateOf(false)
        private set

    fun open() {
        isOpen = true
    }

    /** At once on whether [device] leaves. */
    fun look(device: VaultMember) {
        open()
        flow.look(device, hasStorage = true)
    }

    fun back() {
        if (!flow.back()) isOpen = false
    }

    /** Back to the page of the vault, from the list or from what it says to do there. */
    fun leave() {
        flow.back()
        isOpen = false
    }

    fun close() = flow.close()
}

/**
 * Lets a device that was taken out back into the vault from [listed]: it brings its own adults, so that one of this vault gives a PIN first, where one is to be given still.
 *
 * @param asked whose PIN is to be given still; null when nobody's is.
 */
@Stable
internal class DevicesBackIn(private val scope: CoroutineScope, private val listed: ListedDevices?, private val untold: Untold, private val asked: suspend () -> AskedPin?) {
    /** The one that is asked for. */
    var pin: AskedPin? by mutableStateOf(null)
        private set

    fun letIn(issue: KeyringIssue) {
        scope.launch { asked().let { if (it != null) pin = it else listed?.flow?.letBackIn(issue) } }
    }

    fun forget() {
        pin = null
    }

    /** The user is on the same question again: what was agreed to may have changed meanwhile. */
    fun pinWasRight() {
        pin = null
        untold.said = listOf(PIN_RIGHT)
    }
}

/** Asks for the PIN of [devices], and has it given. */
@Composable
internal fun DevicesBackInPin(devices: DevicesBackIn, onGiven: (PinPass) -> Unit) {
    val pin = devices.pin ?: return
    PinSheet(
        pin.source,
        onRight = {
            onGiven(it)
            devices.pinWasRight()
        },
        onCancel = devices::forget,
        whose = profileDisplayName(pin.profile.name),
    )
}

/**
 * The page of [listed]. What is not done there is left to that of the vault: [onAdd] adds a device, and [onStorage] is the way to a storage.
 *
 * @param onReturn a device that was taken out is let back in, once whoever is there gave what is asked for first.
 */
@Composable
internal fun ListedDevicesPage(listed: ListedDevices, onAdd: () -> Unit, onStorage: (StorageGoal) -> Unit, onReturn: (KeyringIssue) -> Unit) {
    BackStep(isOpen = true, listed::back)
    val flow = listed.flow
    val shown = listed.devices.shown.collectAsState(null).value
    LaunchedEffect(flow, shown) { shown?.let(flow::note) }
    val page = flow.page
    // Each step starts at its top.
    key(page, flow.takeBack.seen, flow.takeBack.places.toConfirm?.id, flow.takeBack.words.isComplete) {
        SettingsPage(stringResource(Res.string.vault_devices_title), onClose = listed::back) {
            Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
                if (shown == null) Busy() else when (page) {
                    // Another device is added by the page over this one.
                    DevicesPage.List, DevicesPage.Adding -> Members(flow, shown, onAdd, onStorage, onReturn)
                    DevicesPage.Own -> {
                        Question(shown.members.firstOrNull { it.isThisOne }?.name.orEmpty())
                        Told(stringResource(Res.string.vault_devices_not_this))
                    }
                    is DevicesPage.NoStorage -> {
                        Told(stringResource(if (page.isToAdd) Res.string.vault_add_no_storage else Res.string.vault_devices_no_storage))
                        GuideButton(stringResource(Res.string.vault_storage_connect), isMain = true) { onStorage(StorageGoal.CONNECT) }
                    }
                    is DevicesPage.Removing -> Removing(page.device, shown, listed::back) { flow.remove(page.device) }
                    DevicesPage.TakingBack -> TakingBack(flow.takeBack, shown.hosts)
                }
            }
        }
    }
}

@Composable
private fun Question(what: String) = BasicText(what, Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))

/** What is to be settled comes first, then who is there. */
@Composable
private fun Members(flow: DevicesFlow, shown: DevicesShown, onAdd: () -> Unit, onStorage: (StorageGoal) -> Unit, onReturn: (KeyringIssue) -> Unit) {
    if (flow.work.isBusy) Busy()
    WhatIsSaid(flow.work.said + flow.untold.said)
    if (shown.members.isEmpty()) return Told(stringResource(Res.string.vault_backup_no_vault))
    val issue = shown.issue
    val isSettled = shown.isSettled
    val hasStorage = shown.origin != null
    flow.removed.forEach { Told(stringResource(Res.string.vault_devices_removed, it.name)) }
    if (isSettled) {
        shown.hosts.firstOrNull()?.let { host -> HostInQuestion(host, { flow.keepHost(host) }) { flow.remove(host) } }
        Guests(flow, shown)
    }
    if (shown.isRefused) {
        Fault(stringResource(Res.string.vault_storage_refused))
        GuideButton(stringResource(Res.string.vault_storage_join), isMain = true) { onStorage(StorageGoal.RETURN) }
    } else if (issue != null) {
        Issue(issue, flow, shown.members) { onReturn(issue) }
    }
    if (isSettled) GuideButton(stringResource(Res.string.vault_add_start), isMain = shown.hosts.isEmpty()) { if (hasStorage) onAdd() else flow.startAdding(hasStorage = false) }
    val listed = shown.members.sortedBy { if (it.isThisOne) 0 else if (it.isActive) 1 else 2 }
    for (device in listed) key(device.id) {
        val canLook = isSettled && device.isActive && device.id !in shown.leaving
        Member(device, shown, if (canLook) ({ flow.look(device, hasStorage) }) else null)
    }
    if (listed.none { it.isActive && !it.isThisOne }) Help(stringResource(Res.string.vault_devices_alone))
}

/** Those that came in by a device that was taken out from here, asked about until the user answers: whoever took one in may have done it for somebody else. */
@Composable
private fun Guests(flow: DevicesFlow, shown: DevicesShown) {
    val said = HashSet<String>()
    for ((from, all) in shown.guests) {
        val guests = all.filter { said.add(it.id) }
        if (guests.isEmpty()) continue
        Told(stringResource(Res.string.vault_devices_let_in, from.name))
        guests.forEach { Member(it, shown) { flow.look(it, hasStorage = shown.origin != null) } }
        GuideButton(stringResource(Res.string.vault_backup_former_keep), isMain = false) { flow.keep(guests) }
    }
}

/** A line of the list, which leads on where there is something to do of it. */
@Composable
private fun Member(device: VaultMember, shown: DevicesShown, onLook: (() -> Unit)?) {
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
    val face = if (onLook == null) Modifier.semantics(mergeDescendants = true) {} else Modifier.clip(ROUND).border(1.dp, CadranColors.HairlineStrong, ROUND).clickable(role = Role.Button, onClick = onLook)
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(face).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.Center) {
        BasicText(name, style = text(15, if (device.isActive) CadranColors.Text else CadranColors.TextSecondary, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        lines.forEach { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
    }
}

/** What stopped the exchange, and the way out of it. */
@Composable
private fun Issue(issue: KeyringIssue, flow: DevicesFlow, members: List<VaultMember>, onLetBackIn: () -> Unit) {
    val names = members.filter { it.id in issue.devices }.joinToString { it.name }
    val isAsked = issue.kind == KeyringIssue.Kind.RETURNED && flow.isRefused != issue
    Told(
        when (issue.kind) {
            KeyringIssue.Kind.LEFT_OUT -> if (names.isEmpty()) stringResource(Res.string.vault_issue_left_out_words) else stringResource(Res.string.vault_issue_left_out, names)
            KeyringIssue.Kind.WORDS_NEEDED -> stringResource(Res.string.vault_issue_words_needed)
            KeyringIssue.Kind.RETURNED -> stringResource(Res.string.vault_issue_returned, names)
            KeyringIssue.Kind.EARLIER -> stringResource(Res.string.vault_issue_earlier)
            KeyringIssue.Kind.UNREADABLE -> stringResource(Res.string.vault_issue_unreadable)
        },
    )
    if (issue.kind == KeyringIssue.Kind.RETURNED) Help(stringResource(Res.string.vault_issue_returned_help))
    if (!isAsked) return GuideButton(stringResource(Res.string.vault_unreadable_start), isMain = true, flow::startTakingBack)
    Choices {
        GuideButton(stringResource(Res.string.vault_code_no), isMain = true) { flow.refuseBack(issue) }
        GuideButton(stringResource(Res.string.vault_issue_returned_yes), isMain = false, onLetBackIn)
    }
}

/** To keep it is what stands out: a device is not to be taken out by a touch too many. */
@Composable
private fun Removing(device: VaultMember, shown: DevicesShown, onKeep: () -> Unit, onRemove: () -> Unit) {
    Question(stringResource(Res.string.vault_devices_remove_ask, device.name))
    if (shown.members.any { it.id != device.id && it.isActive && it.name.isLike(device.name) }) Told(stringResource(Res.string.vault_device_same_name))
    Told(stringResource(Res.string.vault_devices_remove_what))
    Choices {
        GuideButton(stringResource(Res.string.vault_devices_keep), isMain = true, onKeep)
        GuideButton(stringResource(Res.string.vault_devices_remove), isMain = false, onRemove)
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
            seen.takenOut?.let { Told(it.text(flow.places)) }
            val asked = hosts.filter { host -> seen.devices.any { it.id == host.id } }
            if (asked.isNotEmpty()) Told(stringResource(Res.string.vault_host_asked, asked.joinToString { it.name }))
            val returning = seen.devices.filter { it.id in seen.returning }
            if (returning.isNotEmpty()) Told(stringResource(Res.string.vault_storage_returning, returning.joinToString { it.name }))
            if (seen.addedSince.isNotEmpty()) Told(stringResource(Res.string.vault_take_back_added_since, seen.addedSince.joinToString { it.name }))
            if (seen.mayLeaveOthersOut) Told(stringResource(Res.string.vault_take_back_others_out))
            Help(stringResource(if (seen.from == DevicesFrom.SPOILED_STORAGE) Res.string.vault_storage_answer_about else Res.string.vault_take_back_about))
        }
        !flow.words.isComplete -> WordsTyping(flow.words, flow.work, flow::choose, flow::paste)
        else -> WordsReview(flow.words, flow.work, flow::look, flow::paste)
    }
}
