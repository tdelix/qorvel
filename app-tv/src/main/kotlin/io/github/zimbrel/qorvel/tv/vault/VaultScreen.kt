package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_backup_auto_failed
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_help
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.resources.vault_missing
import io.github.zimbrel.qorvel.resources.vault_new_joined
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_open_next
import io.github.zimbrel.qorvel.resources.vault_state_nearly_too_large
import io.github.zimbrel.qorvel.resources.vault_state_too_large
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_full
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_title
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.resources.vault_unreadable
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.tv.remote.AsksBeforeLongBack
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The vault of the household. The settings alone open it, and only once it is offered ([IS_VAULT_OFFERED]).
 *
 * It is hidden from screenshots, from the recordings of the screen and from the list of the recent apps as long as it shows: the words of the
 * recovery code come up in it.
 *
 * Where there is none, it makes one, step by step, or takes one back with its 24 words; they are forgotten as the app is left. One that the device lost the
 * keys of is taken back in the same way.
 *
 * @param state null until it is known.
 * @param prepare the words of a new vault, for [VaultState.NONE] alone; null when none can be made after all.
 * @param restores where the backups of a vault are, for [VaultState.NONE] and [VaultState.UNREADABLE]; [NoRestores] offers to take none back.
 * @param onMade there is a vault from now on: [state] is to be read again.
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 * @param onStorage leads to the storage by which the devices of the household exchange; null where nothing does.
 * @param onBackups leads to the backups that are kept of the vault; null where nothing does.
 * @param isBackupStopped the last one could not be written.
 * @param onDevices leads to the devices of the vault; null where nothing does.
 * @param cameFrom the way on that the remote was left on, null as the screen opens.
 * @param onAddDevice leads to the way another device joins; null until one can.
 * @param onGuide leads to how the devices are linked; null where nothing does.
 * @param address that of the storage, for the user to copy it onto another device.
 * @param isOnNoStorage the vault is on this device alone: what comes next is said, for [VaultState.OPEN].
 * @param kept as [NewVaultFlow] has it.
 * @param choice as [BackupScreen] has it.
 * @param warnings what is wrong with what the storage gives, for [VaultState.OPEN].
 */
@Composable
internal fun VaultScreen(
    state: VaultState?,
    prepare: suspend () -> ShownWords?,
    restores: Restores,
    onMade: () -> Unit,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
    warnings: Set<JournalWarning> = emptySet(),
    onStorage: (() -> Unit)? = null,
    onBackups: (() -> Unit)? = null,
    isBackupStopped: Boolean = false,
    onDevices: (() -> Unit)? = null,
    cameFrom: VaultDoor? = null,
    isOnNoStorage: Boolean = false,
    kept: KeptKeys? = null,
    onAddDevice: (() -> Unit)? = null,
    onGuide: (() -> Unit)? = null,
    address: String? = null,
    choice: FolderChoice = remember { FolderChoice() },
) {
    val currentPrepare by rememberUpdatedState(prepare)
    val currentOnMade by rememberUpdatedState(onMade)
    val currentOnTop by rememberUpdatedState(onTop)
    val scope = rememberCoroutineScope()
    val flow = remember(kept) { NewVaultFlow(scope, { currentPrepare() }, kept) { currentOnMade() } }
    val restore = remember(restores) { RestoreFlow(scope, restores) { currentOnMade() } }
    val pick = rememberFolderPicker(choice, restore.folder::choose)
    DisposableEffect(flow) { onDispose(flow::close) }
    DisposableEffect(restore) { onDispose(restore::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        flow.restart()
        restore.forget()
    }
    // Joined by another way than this screen: the words would stay behind what is shown then.
    LaunchedEffect(state, flow.step) { if (state != VaultState.NONE) flow.giveWay() }
    LaunchedEffect(state, restore, restore.isShown, restore.isRestoring, restore.toKeep) { restore.giveWay(state) }
    val canRestore = restores != NoRestores
    val startRestore = {
        // New words may be on their way: they would come up behind.
        flow.close()
        restore.show()
    }
    val isMade = flow.step == NewVaultStep.Made && state == VaultState.NONE || restore.isRestored && (state == VaultState.NONE || state == VaultState.UNREADABLE)
    val shown = if (isMade) VaultState.OPEN else state
    val toKeep = restore.toKeep
    // What is asked has to be in sight.
    AsksBeforeLongBack {
        when (shown) {
            VaultState.NONE -> restore.askToLeave() || flow.askToLeave()
            VaultState.UNREADABLE -> restore.askToLeave()
            else -> false
        }
    }
    val back = {
        val isBack = if (toKeep != null) restore.back() else when (shown) {
            VaultState.NONE -> restore.back() || flow.back()
            VaultState.UNREADABLE -> restore.back()
            else -> false
        }
        if (!isBack) currentOnTop()
    }
    VaultFrame(back, modifier) {
        if (toKeep != null) return@VaultFrame FolderToKeepPane(toKeep, restore.work, restore::keepFolder, restore::leaveFolder)
        val text = when (shown) {
            null -> null
            VaultState.NONE -> return@VaultFrame if (restore.isShown) RestorePane(restore, pick) else NewVaultPane(flow, startRestore.takeIf { canRestore }, onStorage, onTop, onGuide)
            VaultState.KEYS_NOT_KEPT -> Res.string.vault_keys_not_kept
            VaultState.UNREADABLE -> return@VaultFrame if (restore.isShown) RestorePane(restore, pick) else Unreadable({ restore.show(isInPlace = true) }.takeIf { canRestore }, onStorage, onTop)
            VaultState.OPEN -> Res.string.vault_open
        }
        val focus = remember { FocusRequester() }
        // Something to do comes before something to read, which is said by itself then.
        val leadsOn = shown == VaultState.OPEN && (onStorage != null || onBackups != null || onDevices != null)
        LaunchedEffect(focus, leadsOn) { focus.requestFocus() }
        val faults = if (shown == VaultState.OPEN) listOfNotNull(
            Res.string.vault_new_joined.takeIf { flow.areShownInVain && !restore.isRestored },
            Res.string.vault_missing.takeIf { warnings.any { it in SOMETHING_MISSING } },
            Res.string.vault_storage_full.takeIf { JournalWarning.STORAGE_FULL in warnings },
            Res.string.vault_state_too_large.takeIf { JournalWarning.STATE_TOO_LARGE in warnings },
            Res.string.vault_state_nearly_too_large.takeIf { JournalWarning.STATE_NEARLY_TOO_LARGE in warnings },
            Res.string.vault_backup_auto_failed.takeIf { isBackupStopped },
        ) else emptyList()
        // What is wrong may be long: it neither pushes the buttons away nor runs under the line of help.
        Column(
            Modifier.padding(start = 235.dp, top = if (faults.size > 1) 60.dp else if (onGuide != null) 90.dp else 150.dp, bottom = 26.dp).widthIn(max = if (onGuide != null) 640.dp else 480.dp).verticalScroll(rememberScrollState()).padding(bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Read in one go as the remote comes to it.
            Column((if (leadsOn) Modifier.said() else Modifier.focusRequester(focus)).semantics(mergeDescendants = true) {}.focusable(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
                if (text != null) Text(stringResource(text), color = CadranColors.TextSecondary, style = cadranText(15.sp))
                if (shown == VaultState.OPEN && isOnNoStorage && onStorage != null) Text(stringResource(Res.string.vault_open_next), color = CadranColors.Text, style = cadranText(15.sp))
                if (shown == VaultState.OPEN && onAddDevice != null && address != null) Text(stringResource(Res.string.vault_linked_address, address), color = CadranColors.Text, style = cadranText(15.sp))
                for (fault in faults) Fault(stringResource(fault))
            }
            val doors = listOf(VaultDoor.ADD to onAddDevice, VaultDoor.STORAGE to onStorage, VaultDoor.BACKUPS to onBackups, VaultDoor.DEVICES to onDevices, VaultDoor.GUIDE to onGuide).mapNotNull { (door, open) -> open?.let { door to it } }
            val first = doors.find { (door) -> door == cameFrom } ?: doors.firstOrNull()
            // The way to add a device goes whenever the storage turns this one out: the remote would be nowhere.
            var on by remember { mutableStateOf<VaultDoor?>(null) }
            val isGone = on != null && doors.none { (door) -> door == on }
            LaunchedEffect(isGone) { if (isGone) focus.requestFocus() }
            if (leadsOn) Buttons {
                // Each is its own as another one comes or goes: the remote would otherwise be on the next one, or on none past the last.
                for ((door, open) in doors) key(door) {
                    Button(open, (if (door == first?.first) Modifier.focusRequester(focus) else Modifier).onFocusChanged { if (it.isFocused) on = door }, colors = cadranButtonColors()) {
                        // What comes next is named after what is done there.
                        Text(stringResource(if (door == VaultDoor.STORAGE && isOnNoStorage) Res.string.vault_storage_connect else door.title))
                    }
                }
            }
        }
        Text(
            helpWithArrows(Res.string.vault_help), Modifier.align(Alignment.BottomStart).padding(start = 235.dp, end = 20.dp, bottom = 6.dp),
            color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** What the screen of the vault leads to, by a button that has the [title] of what is behind it. */
internal enum class VaultDoor(val title: StringResource) {
    ADD(Res.string.vault_add_start),
    STORAGE(Res.string.vault_storage_title),
    BACKUPS(Res.string.vault_backup_title),
    DEVICES(Res.string.vault_devices_title),
    GUIDE(Res.string.vault_guide_title),
}

/** Something that another device wrote is not here, and may never come. */
private val SOMETHING_MISSING = setOf(JournalWarning.MISSING_ENTRY, JournalWarning.REFUSED_SNAPSHOT, JournalWarning.LATER_KEY)

/** The keys are gone for good: the way back is that of a new device, from a backup, [onRestore], or by the storage, [onStorage]; null where there is none. */
@Composable
private fun Unreadable(onRestore: (() -> Unit)?, onStorage: (() -> Unit)?, onClose: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 480.dp)) {
    Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Text(stringResource(Res.string.vault_unreadable), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
    Buttons {
        if (onRestore != null) Button(onRestore, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_unreadable_start)) }
        if (onStorage != null) Button(onStorage, if (onRestore == null) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_join)) }
        if (onRestore == null && onStorage == null) Button(onClose, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
    }
}
