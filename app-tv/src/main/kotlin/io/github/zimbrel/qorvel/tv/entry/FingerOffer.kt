package io.github.zimbrel.qorvel.tv.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.interface_finger_about
import io.github.zimbrel.qorvel.resources.interface_finger_title
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.remote.LocalFinger
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.ui.goBackTo
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * [content], where a finger is offered the way back to its own interface: the user has that of the TV on a phone or a tablet, and none of its
 * screens hears a touch. A TV, or a device nothing tells from one, has nothing of it.
 */
@Composable
internal fun OfferedToAFinger(graph: AppGraph, content: @Composable () -> Unit) {
    val setting = graph.interfaces?.setting?.collectAsState()?.value
    if (setting?.chosen != AppInterface.TV || setting.automatic != AppInterface.TOUCH) return content()
    var isOffered by remember { mutableStateOf(false) }
    // Whoever comes back to the app may be another one.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isOffered = false }
    CompositionLocalProvider(LocalFinger provides remember { { isOffered = true } }, content)
    // What is offered is pressed with a finger: a touch beside it asks for nothing more.
    if (isOffered) CompositionLocalProvider(LocalFinger provides null) { Offer(graph) { isOffered = false } }
}

@Composable
private fun Offer(graph: AppGraph, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var locked by remember { mutableStateOf<String?>(null) }
    var hasFailed by remember { mutableStateOf(false) }
    fun change(pass: PinPass?) {
        val profile = graph.profile.value ?: return
        // While it is asked who watches, whoever touches the screen may not be the one in use.
        val isAsked = profile.isChild || profile.hasPin && graph.who.isAsked.value != false
        if (isAsked && pass?.profileId != profile.id) {
            locked = profile.id
            return
        }
        locked = null
        // The app is opened anew once it is written.
        val end = graph.chooseInterface(AppInterface.TOUCH, pass)
        scope.launch { if (end.await() == SettingEnd.DONE) onClose() else hasFailed = true }
    }
    locked?.let { id -> return PinDialog(remember(id) { graph.pin(id) }, onRight = { if (locked == id) change(it) }, onCancel = onClose) }
    FingerOffer(hasFailed, onAccept = { change(null) }, onClose)
}

@Composable
internal fun FingerOffer(hasFailed: Boolean, onAccept: () -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.interface_finger_title)
    val about = stringResource(Res.string.interface_finger_about)
    CadranDialog(onClose, Modifier.asking(title, about), closesOnLeft = false) {
        val cancel = remember { FocusRequester() }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(about, style = MaterialTheme.typography.bodyLarge)
        if (hasFailed) Text(stringResource(Res.string.profiles_failed), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onAccept, Modifier.touched(onAccept), colors = cadranButtonColors()) { Text(goBackTo(AppInterface.TOUCH)) }
            Button(onClose, Modifier.focusRequester(cancel).touched(onClose), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        }
        // A press of the remote that was on its way changes nothing.
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}
