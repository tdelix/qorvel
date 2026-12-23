package io.github.zimbrel.qorvel.ui.profiles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

/** A change of the device, made with the pass of the child's profile in use, and told how it ended: done, or failed. */
private class Change(val write: (PinPass?) -> Deferred<SettingEnd>, val onEnd: (SettingEnd) -> Unit)

/**
 * Makes the changes that hold for every profile. From a child's, [pin] asks for its PIN, then the change is made with it; one given up, or
 * left with the app, is not made and says nothing.
 */
@Composable
internal fun rememberPinnedChanges(pin: PinSource?): (write: (PinPass?) -> Deferred<SettingEnd>, onEnd: (SettingEnd) -> Unit) -> Unit {
    var locked by remember { mutableStateOf<Change?>(null) }
    val asks by rememberUpdatedState(pin)
    val scope = rememberCoroutineScope()
    val make = remember {
        { change: Change, pass: PinPass? ->
            // Asked for here: a screen left at once would never start it.
            val end = change.write(pass)
            scope.launch { end.await().let { if (it == SettingEnd.LOCKED && asks != null) locked = change else change.onEnd(it) } }
            Unit
        }
    }
    locked?.let { change ->
        key(change) {
            asks?.let { PinSheet(it, onRight = { pass -> if (locked === change) { locked = null; make(change, pass) } }, onCancel = { if (locked === change) locked = null }) }
        }
    }
    return remember { { write, onEnd -> make(Change(write, onEnd), null) } }
}
