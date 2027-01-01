package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.desktop_key_out_of_reach
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.settings_vault_about
import io.github.zimbrel.qorvel.resources.vault_all_void
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_devices_keep
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_host_ask
import io.github.zimbrel.qorvel.resources.vault_key_in_file
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_missing
import io.github.zimbrel.qorvel.resources.vault_new_backup
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_new_title
import io.github.zimbrel.qorvel.resources.vault_none_next
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_open_next
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_scan_join
import io.github.zimbrel.qorvel.resources.vault_shown_join_about
import io.github.zimbrel.qorvel.resources.vault_state_nearly_too_large
import io.github.zimbrel.qorvel.resources.vault_state_too_large
import io.github.zimbrel.qorvel.resources.vault_storage_full
import io.github.zimbrel.qorvel.resources.vault_storage_about
import io.github.zimbrel.qorvel.resources.vault_storage_about_fresh
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_address_from
import io.github.zimbrel.qorvel.resources.vault_storage_at
import io.github.zimbrel.qorvel.resources.vault_storage_behind
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_by_words
import io.github.zimbrel.qorvel.resources.vault_storage_clock
import io.github.zimbrel.qorvel.resources.vault_storage_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_exchanging
import io.github.zimbrel.qorvel.resources.vault_storage_from
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_join_about
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_storage_stopped
import io.github.zimbrel.qorvel.resources.vault_storage_title
import io.github.zimbrel.qorvel.resources.vault_storage_up_to_date
import io.github.zimbrel.qorvel.resources.vault_storage_waiting
import io.github.zimbrel.qorvel.resources.vault_storage_was_at
import io.github.zimbrel.qorvel.resources.vault_storage_yielding
import io.github.zimbrel.qorvel.resources.vault_unreadable
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.resources.vault_words_again
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.StorageStep
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What this device has of the vault: [state], null when it could not be read, and [origin], that of the storage it exchanges through, null without one.
 *
 * @param isOfAComputer whether the keys of this device are for the keychain of a computer to keep, and not for Android.
 * @param isKeyInFile whether what protects them is in a file, for want of such a keychain.
 */
internal data class HeldVault(val state: VaultState?, val origin: String?, val isOfAComputer: Boolean = false, val isKeyInFile: Boolean = false)

/**
 * The vault of the [household] on a phone, a tablet or a PC. While it is there, the system takes no picture of the screen where it can be asked not to.
 *
 * @param isAllowed whether whoever is there now may make a vault: not a child whose PIN was not given since the app was left.
 * @param isChild whether that is a child, whose PIN was given.
 * @param profile the one in use, which finds again what it was at before it went to another app.
 * @param adult whose PIN is to be given still before a vault comes to this device, or another device to the one that is here, besides those that were; null when nobody's is. Each is forgotten as the app is left.
 */
@Composable
internal fun VaultPage(
    household: DeviceHousehold, isAllowed: () -> Boolean, isChild: Boolean, onClose: () -> Unit, profile: String?, adult: suspend (given: List<PinPass>) -> AskedPin? = { null },
) {
    val visit = remember(household, profile) { household.visitOf(profile) }
    var given by remember(visit) { mutableStateOf(emptyList<PinPass>()) }
    var gate by remember(visit) { mutableStateOf<Gate?>(null) }
    val allowed by rememberUpdatedState(isAllowed)
    // Before those of what the page shows: a picker may answer as it is there again.
    DisposableEffect(visit) {
        visit.isAllowed = { allowed() }
        visit.given = { given }
        household.isOnScreen.value = true
        onDispose {
            household.isOnScreen.value = false
            visit.isAllowed = { false }
            visit.given = { emptyList() }
            // Left on purpose, unlike when the app was: whoever comes back may be asked for something first, or find another activity.
            if (visit.isAway) Unit else if (household.inFront.value) household.end(visit) else visit.left()
        }
    }
    val front by household.inFront.collectAsState()
    LaunchedEffect(visit, visit.isAway, front) {
        if (!visit.isAway || !front) return@LaunchedEffect
        // Another page would have taken the place of this one by then.
        repeat(2) { withFrameNanos { } }
        visit.back()
    }
    LaunchedEffect(visit) {
        visit.open({ household.storages { visit.given() } }, { household.restores({ visit.given() }) { visit.isAllowed() } }, { household.imports { visit.isAllowed() } })
        if (household.lostWords()) visit.making.tellLost()
    }
    val adding = rememberDeviceAdding(household, isAllowed) { given }
    // Another device brings its own adults, whose PIN whoever has it may know.
    val isByAnAdult = visit.isEntering || adding.isOpen
    // Looked at before it is needed, for the page not to go blank, then again as it is: another device may have given an adult a PIN.
    LaunchedEffect(visit, visit.isAway, isByAnAdult, given) { if (!visit.isAway) gate = Gate(adult(given)) }
    val isLossTold = !visit.isAway && (visit.making.step as? NewVaultStep.Before)?.wereShown == true
    LaunchedEffect(visit, isLossTold) { if (isLossTold) household.lossIsTold() }
    val changes = visit.changes
    val held by produceState<HeldVault?>(null, household, changes) { value = heldBy(household) }
    val scope = rememberCoroutineScope()
    val backups by produceState<DeviceBackups?>(null, household, changes) {
        value = try {
            household.backups()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val backup = remember(backups) { backups?.let { BackupFlow(scope, it) } }
    val whose by rememberUpdatedState(adult)
    val backIn = remember(visit) { DevicesBackIn(scope, visit.listed, household.untold) { whose(given) } }
    OnDeparture {
        given = emptyList()
        gate = null
        backIn.forget()
        visit.left()
    }
    val asked = gate?.asked?.takeIf { isByAnAdult && !visit.isAway }
    val isHidden = visit.isAway || backIn.pin != null || isByAnAdult && (gate == null || asked != null)
    CompositionLocalProvider(LocalSecretClipboard provides household.clipboard, LocalHidesWords provides household.isOnAComputer) {
        // Kept as it is, for a picker that answers as the app is back.
        Box(if (isHidden) Modifier.drawWithContent { }.clearAndSetSemantics { } else Modifier) {
            VaultPane(held, household.exchangeState.collectAsState().value, visit.flow, visit.making, onClose, backup, isChild, visit.restoring, adding, household.isConfirming.collectAsState().value, household.warnings.collectAsState().value, visit.listed, visit.importing, backIn::letIn)
        }
    }
    if (asked != null) PinSheet(
        asked.source,
        onRight = {
            gate = null
            given = given + it
        },
        onCancel = {
            visit.leaveEntering()
            if (adding.isOpen) adding.leave()
        },
        whose = profileDisplayName(asked.profile.name),
    )
    if (asked == null && !visit.isAway) DevicesBackInPin(backIn) { given = given + it }
}

/** What was found of the PIN that a vault asks for: [asked], null when none is. */
private class Gate(val asked: AskedPin?)

private suspend fun heldBy(household: DeviceHousehold): HeldVault = try {
    HeldVault(household.state(), household.storage(), household.isOnAComputer, household.isKeyInFile())
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    HeldVault(state = null, origin = null)
}

/**
 * The vault that is [held], null until it is read, and the storage by which the devices of the household exchange. A device that has a vault puts it there; one that
 * has none, or that lost the keys of its own, joins the one that is there.
 *
 * @param flow the way to a storage, null until one can be asked.
 * @param making that of a new vault.
 * @param backup that of its backups, null until they can be asked for, and where none is written.
 * @param isChild as [BackupSection] has it.
 * @param restoring the way back from a backup, null until it can be asked for, and where none is read.
 * @param adding the way another device comes in, null where nothing leads there.
 * @param isAwaited whether [held] is not read before the vault that is being made is there.
 * @param warnings those of the exchange, of which this page tells whether something is missing, whether the storage is full and how large the vault is.
 * @param listed the devices of the vault, null where nothing leads to them.
 * @param importing the way into the vault for what a backup of it has, null until it can be asked for, and where none is read.
 * @param onReturn as [ListedDevicesPage] has it.
 */
@Composable
internal fun VaultPane(held: HeldVault?, exchange: SyncState, flow: StorageFlow?, making: NewVaultFlow, onClose: () -> Unit, backup: BackupFlow? = null, isChild: Boolean = false, restoring: RestoreFlow? = null, adding: DeviceAdding? = null, isAwaited: Boolean = false, warnings: Set<JournalWarning> = emptySet(), listed: ListedDevices? = null, importing: RestoreFlow? = null, onReturn: (KeyringIssue) -> Unit = { listed?.flow?.letBackIn(it) }) {
    OnDeparture { backup?.keep() }
    val toKeep = restoring?.toKeep
    BackStep(restoring != null && (restoring.isShown || toKeep != null)) { restoring?.back() }
    if (restoring != null && toKeep != null) return FolderToKeepPage(toKeep, restoring)
    if (restoring != null && restoring.isShown) return RestorePage(restoring, isChild)
    BackStep(importing?.isShown == true) { importing?.back() }
    if (importing != null && importing.isShown) return RestorePage(importing, isChild)
    if (adding != null && AddDevicePage(adding, listed)) return
    if (listed != null && listed.isOpen) return ListedDevicesPage(
        listed, onAdd = { adding?.start() },
        onStorage = {
            listed.leave()
            flow?.start(it, held?.origin)
        },
        onReturn = onReturn,
    )
    BackStep(backup?.asked != null) { backup?.keep() }
    if (making.isOpen) return NewVaultPage(making)
    var isGuideOpen by remember { mutableStateOf(false) }
    BackStep(isGuideOpen) { isGuideOpen = false }
    if (isGuideOpen) return LinkGuidePage(held?.origin ?: flow?.connected) { isGuideOpen = false }
    val step = flow?.step ?: StorageStep.START
    BackStep(step != StorageStep.START) { flow?.back() }
    if (flow == null || step == StorageStep.START) return SettingsPage(stringResource(Res.string.settings_vault), onClose) {
        Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
            Help(stringResource(Res.string.settings_vault_about))
            // Until what was just made is read.
            val state = if (held?.state == VaultState.NONE && making.step == NewVaultStep.Made) VaultState.OPEN else held?.state
            val origin = held?.origin ?: flow?.connected
            if (held == null && isAwaited) Busy()
            if (state == VaultState.OPEN) Told(stringResource(Res.string.vault_open))
            if (state == VaultState.OPEN && origin == null) Told(stringResource(Res.string.vault_open_next))
            if (state == VaultState.OPEN && warnings.any { it in SOMETHING_MISSING }) Fault(stringResource(Res.string.vault_missing))
            if (state == VaultState.OPEN && JournalWarning.STORAGE_FULL in warnings) Fault(stringResource(Res.string.vault_storage_full))
            if (state == VaultState.OPEN && JournalWarning.STATE_TOO_LARGE in warnings) Fault(stringResource(Res.string.vault_state_too_large))
            if (state == VaultState.OPEN && JournalWarning.STATE_NEARLY_TOO_LARGE in warnings) Fault(stringResource(Res.string.vault_state_nearly_too_large))
            if (state == VaultState.UNREADABLE) Told(stringResource(Res.string.vault_unreadable))
            // Whichever way the vault comes.
            if (held?.isKeyInFile == true && (state == VaultState.NONE || state == VaultState.UNREADABLE)) Told(stringResource(Res.string.vault_key_in_file))
            if (state == VaultState.OPEN && adding != null) WhatIsSaid(adding.said)
            // What the devices disagree about is settled first.
            if (origin != null && exchange != SyncState.REFUSED && exchange != SyncState.KEYRING_BEHIND) {
                flow?.let { Hosts(it) }
                if (adding != null) AddDeviceDoor(adding, origin)
            }
            // That is where they settle it.
            if (state == VaultState.OPEN && listed != null) GuideButton(stringResource(Res.string.vault_devices_title), isMain = exchange == SyncState.KEYRING_BEHIND, listed::open)
            // What is done on the first device of all, before the way to what another one made.
            if (state == VaultState.NONE) {
                Heading(Res.string.vault_new_title)
                if ((making.step as? NewVaultStep.Before)?.wereShown == true) Fault(stringResource(Res.string.vault_all_void))
                Told(stringResource(Res.string.vault_none_next))
                GuideButton(stringResource(Res.string.vault_new_start), isMain = true) { making.open() }
            }
            Heading(Res.string.vault_storage_title)
            flow?.toAddAgain?.let { WhatIsSaid(it) }
            when {
                held == null -> Unit
                state == null -> Fault(stringResource(Res.string.vault_backup_failed))
                origin != null -> Used(origin, exchange) { flow?.start(it, origin) }
                else -> Start(state, held.isOfAComputer, flow?.showsCode == true, flow?.isFresh == true) { flow?.start(it) }
            }
            if (state != null && state != VaultState.KEYS_NOT_KEPT) GuideButton(stringResource(Res.string.vault_guide_title), isMain = false) { isGuideOpen = true }
            if (state == VaultState.OPEN && backup != null) {
                // Whatever ended may have written one, or changed the folder.
                LaunchedEffect(backup, backup.backups.automatic.collectAsState().value, backup.work.ended) { backup.look() }
                Heading(Res.string.vault_backup_title)
                BackupSection(backup, isChild, importing)
            }
            if (restoring != null && (state == VaultState.NONE || state == VaultState.UNREADABLE)) {
                val isInPlace = state == VaultState.UNREADABLE
                Heading(Res.string.vault_backup_title)
                Help(stringResource(Res.string.vault_new_backup))
                GuideButton(stringResource(if (isInPlace) Res.string.vault_unreadable_start else Res.string.vault_restore_go), isMain = false) { restoring.show(isInPlace) }
            }
        }
    }
    // Each step is a page of its own: it starts at its top.
    key(flow.pane) { SettingsPage(stringResource(Res.string.vault_storage_title), onClose = { flow.back() }) { StorageSteps(flow) } }
}

@Composable
internal fun Heading(what: StringResource) =
    BasicText(stringResource(what), Modifier.padding(top = 4.dp).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.Bold))

/** What tells a step from the next one. */
private val StorageFlow.pane: Any
    get() = listOf(step, found, seen, met, shown, places.toConfirm?.id, words.isComplete)

@Composable
private fun StorageSteps(flow: StorageFlow) = Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
    when {
        flow.step == StorageStep.CODE -> ShortCodeStep(flow)
        flow.step == StorageStep.SCAN -> ScanStep(flow)
        flow.step == StorageStep.SHOWN || flow.step == StorageStep.SHOWN_ADDRESS -> ShownCodeStep(flow)
        flow.work.isBusy -> Busy()
        flow.found != null || flow.seen != null -> DevicesStep(flow)
        flow.step == StorageStep.ADDRESS -> Address(flow)
        !flow.words.isComplete -> WordsTyping(flow.words, flow.work, flow::choose, flow::paste)
        else -> WordsReview(flow.words, flow.work, flow::attempt, flow::paste)
    }
}

@Composable
private fun Start(state: VaultState, isOfAComputer: Boolean, showsCode: Boolean, isFresh: Boolean, onStart: (StorageGoal) -> Unit) {
    val goal = when (state) {
        VaultState.OPEN -> StorageGoal.CONNECT
        VaultState.NONE -> StorageGoal.JOIN
        VaultState.UNREADABLE -> StorageGoal.JOIN_IN_PLACE
        VaultState.KEYS_NOT_KEPT -> null
    }
    val isToConnect = goal == StorageGoal.CONNECT
    if (goal == null) return Told(stringResource(if (isOfAComputer) Res.string.desktop_key_out_of_reach else Res.string.vault_keys_not_kept))
    Help(stringResource(if (isToConnect && isFresh) Res.string.vault_storage_about_fresh else if (isToConnect) Res.string.vault_storage_about else if (showsCode) Res.string.vault_shown_join_about else Res.string.vault_storage_join_about))
    GuideButton(stringResource(if (isToConnect) Res.string.vault_storage_connect else Res.string.vault_storage_join), isMain = state != VaultState.NONE) { onStart(goal) }
}

@Composable
private fun Used(origin: String, exchange: SyncState, onStart: (StorageGoal) -> Unit) {
    Told(stringResource(if (exchange == SyncState.REFUSED) Res.string.vault_storage_was_at else Res.string.vault_storage_at, origin.removePrefix("https://")))
    when (exchange) {
        SyncState.STOPPED -> Going(Res.string.vault_storage_stopped)
        SyncState.EXCHANGING -> Going(Res.string.vault_storage_exchanging)
        SyncState.YIELDING -> Going(Res.string.vault_storage_yielding)
        SyncState.UP_TO_DATE -> Going(Res.string.vault_storage_up_to_date)
        SyncState.WAITING -> Going(Res.string.vault_storage_waiting)
        SyncState.WRONG_CLOCK -> Fault(stringResource(Res.string.vault_storage_clock))
        SyncState.KEYRING_BEHIND -> Fault(stringResource(Res.string.vault_storage_behind))
        SyncState.REFUSED -> {
            Fault(stringResource(Res.string.vault_storage_refused))
            Choices {
                GuideButton(stringResource(Res.string.vault_storage_join), isMain = true) { onStart(StorageGoal.RETURN) }
                // It may have lost the vault itself, which nobody can then join.
                GuideButton(stringResource(Res.string.vault_storage_connect), isMain = false) { onStart(StorageGoal.CONNECT) }
            }
        }
    }
}

/** The one that let this device in was asked to leave: whether it still is. */
@Composable
private fun Hosts(flow: StorageFlow) {
    WhatIsSaid(flow.work)
    val host = flow.hosts.collectAsState(emptyList()).value.firstOrNull() ?: return
    HostInQuestion(host, { flow.settleHost(host, isToLeave = false) }) { flow.settleHost(host, isToLeave = true) }
}

/** To keep it is what stands out. */
@Composable
internal fun HostInQuestion(host: VaultMember, onKeep: () -> Unit, onRemove: () -> Unit) {
    Told(stringResource(Res.string.vault_host_ask, host.name))
    Choices {
        GuideButton(stringResource(Res.string.vault_devices_keep), isMain = true, onKeep)
        GuideButton(stringResource(Res.string.vault_devices_remove), isMain = false, onRemove)
    }
}

@Composable
private fun Address(flow: StorageFlow) {
    val hasCode = flow.goal == StorageGoal.CONNECT
    WhatIsSaid(flow.work)
    if (flow.asksAgain) Told(stringResource(Res.string.vault_words_again))
    Help(if (hasCode) stringResource(Res.string.vault_storage_from) else stringResource(Res.string.vault_storage_address_from, stringResource(Res.string.settings_vault)))
    StorageField(flow.address, stringResource(Res.string.vault_storage_address), isAddress = true, isLast = !hasCode)
    if (hasCode) {
        StorageField(flow.code, stringResource(Res.string.vault_storage_code), isAddress = false, isLast = true, onGo = KeyboardActionHandler { flow.next() })
        GuideButton(stringResource(Res.string.vault_storage_next), isMain = true, flow::next)
    } else {
        Choices {
            // Ten characters rather than 24 words, for whoever has another device at hand.
            GuideButton(stringResource(Res.string.vault_storage_by_code), isMain = true, flow::useCode)
            GuideButton(stringResource(Res.string.vault_storage_by_words), isMain = false, flow::next)
        }
        // That code says the address itself.
        if (LocalQrReader.current != null) GuideButton(stringResource(Res.string.vault_scan_join), isMain = false, flow::scan)
    }
}

/** What is as wide as this at most is read without losing the line. */
internal val LINE_WIDTH = 560.dp

/** Something that another device wrote is not here, and may never come. */
val SOMETHING_MISSING: Set<JournalWarning> = setOf(JournalWarning.MISSING_ENTRY, JournalWarning.REFUSED_SNAPSHOT, JournalWarning.LATER_KEY)
