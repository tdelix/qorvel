package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_devices_keep
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_host_ask
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_shown_join_about
import io.github.zimbrel.qorvel.resources.vault_storage_about
import io.github.zimbrel.qorvel.resources.vault_storage_about_fresh
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_address_from
import io.github.zimbrel.qorvel.resources.vault_storage_answer_about
import io.github.zimbrel.qorvel.resources.vault_storage_at
import io.github.zimbrel.qorvel.resources.vault_storage_behind
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_by_words
import io.github.zimbrel.qorvel.resources.vault_storage_clock
import io.github.zimbrel.qorvel.resources.vault_storage_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_connect_about
import io.github.zimbrel.qorvel.resources.vault_storage_devices_about
import io.github.zimbrel.qorvel.resources.vault_storage_exchanging
import io.github.zimbrel.qorvel.resources.vault_storage_from
import io.github.zimbrel.qorvel.resources.vault_storage_go
import io.github.zimbrel.qorvel.resources.vault_storage_in_place
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.resources.vault_storage_own_device
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_storage_return
import io.github.zimbrel.qorvel.resources.vault_storage_returning
import io.github.zimbrel.qorvel.resources.vault_storage_spoiled_about
import io.github.zimbrel.qorvel.resources.vault_storage_stopped
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_added_by
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_added_with_words
import io.github.zimbrel.qorvel.resources.vault_storage_title
import io.github.zimbrel.qorvel.resources.vault_storage_unlike_held
import io.github.zimbrel.qorvel.resources.vault_storage_up_to_date
import io.github.zimbrel.qorvel.resources.vault_storage_waiting
import io.github.zimbrel.qorvel.resources.vault_storage_yielding
import io.github.zimbrel.qorvel.resources.vault_storage_was_at
import io.github.zimbrel.qorvel.resources.vault_words_again
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The storage at [origin], which this device has a token of, and how the exchange with it goes. */
internal data class UsedStorage(val origin: String, val exchange: SyncState)

/**
 * The storage by which the devices of the household exchange. The screen of the vault alone opens it, and only once that one is offered ([IS_VAULT_OFFERED]).
 *
 * A device that has a vault puts it there; one that has none, or that lost the keys of its own, joins the one that is there. The 24 words are asked for in both
 * cases, and forgotten as the app is left; for a vault that was just made, what is [kept] of it stands for them.
 *
 * @param state null until it is known.
 * @param used null when this device exchanges through none.
 * @param onChanged this device has a vault or a storage from now on: [state] and [used] are to be read again,
 * and the exchange that runs is to make way for another, with the token there is now: a refused one waits without end.
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 * @param onThereAlready the vault that was to go to the storage is there, and this device is about to join it in place.
 * @param onAddDevice leads to the way another device joins, once there is a storage; null where nothing does.
 */
@Composable
internal fun StorageScreen(state: VaultState?, used: UsedStorage?, storages: Storages, onChanged: () -> Unit, onTop: () -> Unit, modifier: Modifier = Modifier, onAddDevice: (() -> Unit)? = null, kept: KeptKeys? = null, onThereAlready: () -> Unit = {}) {
    val currentOnChanged by rememberUpdatedState(onChanged)
    val currentOnThereAlready by rememberUpdatedState(onThereAlready)
    val scope = rememberCoroutineScope()
    val flow = remember(storages, kept) { StorageFlow(scope, storages, kept, showsCode = true) { currentOnChanged() } }
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.forget() }
    val isThereAlready = flow.isEntering && flow.goal == StorageGoal.CONNECT
    LaunchedEffect(flow, isThereAlready) { if (isThereAlready) currentOnThereAlready() }
    VaultFrame({ if (!flow.back()) onTop() }, modifier) {
        val origin = used?.origin ?: flow.connected
        when {
            flow.step != StorageStep.START -> StoragePane(flow)
            origin != null -> Used(origin, used?.exchange, flow, onAddDevice, onTop) { flow.start(it, origin) }
            else -> Start(state, flow.isFresh, flow::start)
        }
    }
}

/** The step [flow] is at, past the first one. The remote is on what goes on from there; Back and Left are the screen's. */
@Composable
private fun StoragePane(flow: StorageFlow) {
    val found = flow.found
    val seen = flow.seen
    when {
        flow.step == StorageStep.CODE -> ShortCodePane(flow)
        flow.step == StorageStep.SHOWN || flow.step == StorageStep.SHOWN_ADDRESS -> ShownCodePane(flow)
        flow.work.isBusy -> Busy()
        found != null -> VaultDevices(found.devices, flow.places, flow.work, flow::answer, Res.string.vault_storage_go, flow::join) {
            when (flow.goal) {
                StorageGoal.CONNECT -> Told(Res.string.vault_storage_in_place)
                StorageGoal.JOIN_IN_PLACE -> Told(Res.string.vault_restore_in_place)
                StorageGoal.RETURN -> Told(Res.string.vault_storage_return)
                StorageGoal.JOIN -> Unit
            }
            if (found.isEndUnreadable) Told(Res.string.vault_storage_spoiled_about)
            if (found.isUnlikeHeld) Told(Res.string.vault_storage_unlike_held)
            found.takenOut?.let { Text(it.text(flow.places), color = CadranColors.Text, style = cadranText(15.sp)) }
            val returning = found.devices.filter { it.id in found.returning }
            if (returning.isNotEmpty()) Text(stringResource(Res.string.vault_storage_returning, returning.joinToString { it.name }), color = CadranColors.Text, style = cadranText(15.sp))
            Help(stringResource(if (found.from == DevicesFrom.SPOILED_STORAGE) Res.string.vault_storage_answer_about else Res.string.vault_storage_devices_about))
        }
        // Other devices than those that were agreed to: the remote does not stay on the button that agrees.
        seen != null -> key(seen) {
            VaultDevices(seen.others, flow.places, flow.work, flow::answer, Res.string.vault_storage_connect, flow::putThere) {
                Text(stringResource(Res.string.vault_storage_own_device, "${seen.own.name} · ${seen.own.platform}"), color = CadranColors.Text, style = cadranText(15.sp))
                Help(stringResource(Res.string.vault_storage_connect_about))
            }
        }
        flow.step == StorageStep.ADDRESS -> Address(flow)
        !flow.words.isComplete -> WordsTyping(flow.words, flow::choose)
        else -> WordsReview(flow.words, flow.isCorrected, flow::attempt)
    }
}

/** Why some lose their place unasked and how to keep them, then who had let in the one that this comes from. */
@Composable
internal fun TakenOut.text(places: DevicePlaces): String {
    val added = when (val adder = addedBy) {
        AddedBy.Words -> stringResource(Res.string.vault_storage_taken_out_added_with_words, by)
        is AddedBy.Device -> stringResource(Res.string.vault_storage_taken_out_added_by, by, adder.name)
        null -> null
    }
    return listOfNotNull(stringResource(places.words(this), by), added).joinToString(" ")
}

@Composable
private fun Start(state: VaultState?, isFresh: Boolean, onStart: (StorageGoal) -> Unit) = Page {
    val goal = when (state) {
        VaultState.OPEN -> StorageGoal.CONNECT
        VaultState.NONE -> StorageGoal.JOIN
        VaultState.UNREADABLE -> StorageGoal.JOIN_IN_PLACE
        VaultState.KEYS_NOT_KEPT, null -> null
    }
    val isToConnect = goal == StorageGoal.CONNECT
    val text = if (goal == null) Res.string.vault_keys_not_kept else if (isToConnect && isFresh) Res.string.vault_storage_about_fresh else if (isToConnect) Res.string.vault_storage_about else Res.string.vault_shown_join_about
    // Something has the remote even with nothing to choose, for Back to be heard.
    if (state != null) Text(stringResource(text), if (goal == null) Modifier.focusedFirst().focusable() else Modifier, color = CadranColors.TextSecondary, style = cadranText(15.sp))
    if (goal != null) {
        Button({ onStart(goal) }, Modifier.focusedFirst(), colors = cadranButtonColors()) {
            Text(stringResource(if (isToConnect) Res.string.vault_storage_connect else Res.string.vault_storage_join))
        }
    }
}

/** [exchange] is null until it is read again. */
@Composable
private fun Used(origin: String, exchange: SyncState?, flow: StorageFlow, onAddDevice: (() -> Unit)?, onClose: () -> Unit, onStart: (StorageGoal) -> Unit) = Page {
    val isRefused = exchange == SyncState.REFUSED
    // What the devices disagree about is settled first.
    val host = flow.hosts.collectAsStateWithLifecycle(emptyList()).value.firstOrNull().takeUnless { isRefused || exchange == SyncState.KEYRING_BEHIND }
    Text(stringResource(if (isRefused) Res.string.vault_storage_was_at else Res.string.vault_storage_at, origin.removePrefix("https://")), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    WhatIsSaid(flow.work, flow.work.said + flow.toAddAgain)
    if (host != null) key(host.id) { HostInQuestion(host, { flow.settleHost(host, isToLeave = false) }) { flow.settleHost(host, isToLeave = true) } }
    when (exchange) {
        null -> Unit
        SyncState.STOPPED -> Going(Res.string.vault_storage_stopped)
        SyncState.EXCHANGING -> Going(Res.string.vault_storage_exchanging)
        SyncState.YIELDING -> Going(Res.string.vault_storage_yielding)
        SyncState.UP_TO_DATE -> Going(Res.string.vault_storage_up_to_date)
        SyncState.WAITING -> Going(Res.string.vault_storage_waiting)
        SyncState.WRONG_CLOCK -> Fault(stringResource(Res.string.vault_storage_clock))
        SyncState.KEYRING_BEHIND -> Fault(stringResource(Res.string.vault_storage_behind))
        SyncState.REFUSED -> {
            Fault(stringResource(Res.string.vault_storage_refused))
            Buttons {
                Button({ onStart(StorageGoal.RETURN) }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_join)) }
                // It may have lost the vault itself, which nobody can then join.
                Button({ onStart(StorageGoal.CONNECT) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_connect)) }
            }
        }
    }
    if (!isRefused) Buttons {
        // What is asked of a host has the remote first.
        val first = if (host == null) Modifier.focusedFirst() else Modifier
        if (onAddDevice != null) Button(onAddDevice, first, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_add_start)) }
        Button(onClose, if (onAddDevice == null) first else Modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
    }
}

/** [host] let this device in though it had been asked to leave: whether it still is. The remote is on what changes nothing. */
@Composable
internal fun ColumnScope.HostInQuestion(host: VaultMember, onKeep: () -> Unit, onRemove: () -> Unit) {
    Text(stringResource(Res.string.vault_host_ask, host.name), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    Buttons {
        Button(onKeep, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_devices_keep)) }
        Button(onRemove, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_devices_remove)) }
    }
}

@Composable
private fun Address(flow: StorageFlow) = Page {
    val focus = LocalFocusManager.current
    val hasCode = flow.goal == StorageGoal.CONNECT
    val down = { focus.moveFocus(FocusDirection.Next) }
    WhatIsSaid(flow.work)
    if (flow.asksAgain) Text(stringResource(Res.string.vault_words_again), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    // Both would push the button to the edge of the screen in larger texts.
    if (!flow.asksAgain) Help(if (hasCode) stringResource(Res.string.vault_storage_from) else stringResource(Res.string.vault_storage_address_from, stringResource(Res.string.settings_vault)))
    RemoteTextField(
        flow.address, stringResource(Res.string.vault_storage_address), onUp = { true }, onDown = down, onAction = { down() },
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        modifier = Modifier.focusedFirst(),
    )
    if (hasCode) {
        RemoteTextField(
            flow.code, stringResource(Res.string.vault_storage_code), onUp = { focus.moveFocus(FocusDirection.Previous) }, onDown = down, onAction = flow::next,
            // The keyboard neither suggests nor learns what a password field holds, here a readable one.
            keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.PasswordVisible, imeAction = ImeAction.Go),
            hidesOnceLeft = true,
        )
    }
    if (hasCode) {
        Button(flow::next, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_next)) }
    } else {
        Buttons {
            // Ten characters rather than 24 words, for whoever has another device at hand.
            Button(flow::useCode, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_by_code)) }
            Button(flow::next, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_by_words)) }
        }
    }
}

@Composable
internal fun Page(title: String = stringResource(Res.string.vault_storage_title), content: @Composable ColumnScope.() -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 90.dp).widthIn(max = 520.dp)) {
    Text(title, color = CadranColors.Text, style = cadranTitle(30.sp))
    content()
}

@Composable
internal fun Told(text: StringResource) = Text(stringResource(text), color = CadranColors.Text, style = cadranText(15.sp))

@Composable
private fun Going(text: StringResource) = Text(stringResource(text), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
